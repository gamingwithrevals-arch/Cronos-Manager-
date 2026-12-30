package com.cronosmanager.app.data

import com.cronosmanager.app.engine.NativeBridge
import com.cronosmanager.app.engine.NativeEventCallback
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class ArchiveFormat(val id: String, val label: String, val extension: String) {
    Zip("zip", "ZIP", ".zip"),
    SevenZ("7z", "7Z", ".7z"),
    Rar("rar", "RAR", ".rar"),
    Tar("tar", "TAR", ".tar"),
    TarGz("tgz", "TAR.GZ", ".tar.gz"),
    TarBz2("tbz2", "TAR.BZ2", ".tar.bz2"),
    TarXz("txz", "TAR.XZ", ".tar.xz"),
    TarZst("tzst", "TAR.ZST", ".tar.zst");

    val supportsPassword: Boolean
        get() = this == Zip || this == SevenZ || this == Rar

    val rawFormatId: String?
        get() = when (this) {
            TarGz -> "gz"
            TarBz2 -> "bz2"
            TarXz -> "xz"
            TarZst -> "zst"
            else -> null
        }

    val rawExtension: String?
        get() = rawFormatId?.let { ".$it" }
}

enum class ZipEncryptionMode(val id: String, val label: String) {
    Aes256("aes256", "AES-256"),
    Aes128("aes128", "AES-128"),
    ZipCrypto("zipcrypto", "ZipCrypto"),
}

enum class CompressionLevel(val level: Int, val label: String) {
    Store(0, "Store"),
    Fast(1, "Fast"),
    Normal(6, "Normal"),
    Maximum(9, "Max"),
    Extreme(10, "Extreme"),
}

data class CompressSummary(val entries: Int, val bytes: Long)

data class CompressProgress(
    val done: Long = 0L,
    val total: Long = 0L,
    val current: String? = null,
)

/** Builds ZIP, 7Z, RAR5, TAR, TAR.GZ, TAR.BZ2, TAR.XZ, and TAR.ZST archives with encryption, volume splitting, and shrink-in-place packing. */
object Compressor {
    private val json = Json { ignoreUnknownKeys = true }

    fun cancel() {
        if (NativeBridge.loaded) {
            NativeBridge.nativeCancelCompress()
        }
    }

    /** Queries HatchZip core's authoritative filesystem safety check for shrink-in-place ZIP packing. */
    fun supportsZipInPlace(source: String, destDir: String): Boolean {
        if (!NativeBridge.loaded) return false
        return runCatching { NativeBridge.nativeSupportsZipInPlace(source, destDir) }.getOrDefault(false)
    }

    fun compressAdvanced(
        output: String,
        inputs: List<String>,
        format: ArchiveFormat = ArchiveFormat.Zip,
        level: CompressionLevel = CompressionLevel.Normal,
        password: String? = null,
        encryption: ZipEncryptionMode = ZipEncryptionMode.Aes256,
        encryptHeaders: Boolean = true,
        rawSingleFile: Boolean = false,
        splitBytes: Long = 0L,
        keepSources: Boolean = true,
        keepFree: Long = DEFAULT_KEEP_FREE,
        onProgress: (CompressProgress) -> Unit = {},
    ): Result<CompressSummary> = runCatching {
        if (!NativeBridge.loaded) {
            throw IllegalStateException("The compression engine is not available in this build.")
        }
        val config = buildJsonObject {
            put("output", output)
            putJsonArray("inputs") {
                inputs.forEach { add(JsonPrimitive(it)) }
            }
            put("store", level == CompressionLevel.Store)
            val rawId = format.rawFormatId
            val effectiveFmt = if (rawSingleFile && inputs.size == 1 && rawId != null) rawId else format.id
            put("format", effectiveFmt)
            put("level", level.level)
            if (!password.isNullOrEmpty() && format.supportsPassword) {
                put("password", password)
                if (format == ArchiveFormat.Zip) {
                    put("encryption", encryption.id)
                }
                if (format == ArchiveFormat.SevenZ) {
                    put("encryptHeaders", encryptHeaders)
                }
            }
            if (splitBytes > 0L) {
                put("splitBytes", splitBytes)
            }
            put("keepSources", keepSources)
            put("keepFree", keepFree)
        }.toString()
        val callback = NativeEventCallback { raw ->
            val ev = runCatching { json.decodeFromString<NativeEvent>(raw) }.getOrNull() ?: return@NativeEventCallback
            if (ev.type == "progress") {
                onProgress(
                    CompressProgress(
                        done = ev.done ?: 0L,
                        total = ev.total ?: 0L,
                        current = ev.current,
                    ),
                )
            }
        }
        val envelope = json.decodeFromString<ApiEnvelope>(NativeBridge.nativeCompress(config, callback))
        if (!envelope.ok) {
            throw IllegalStateException(envelope.message.ifBlank { "Compression failed." })
        }
        val data = envelope.data?.jsonObject
        CompressSummary(
            entries = data?.get("entries")?.jsonPrimitive?.int ?: 0,
            bytes = data?.get("bytes")?.jsonPrimitive?.long ?: 0L,
        )
    }
}
