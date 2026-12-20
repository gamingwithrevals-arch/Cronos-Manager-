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
    Tar("tar", "TAR", ".tar"),
    TarGz("tgz", "TAR.GZ", ".tar.gz"),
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

/** Builds ZIP, 7Z, TAR, or TAR.GZ archives with compression levels, AES-256 passwords, volume splitting, and live progress. */
object Compressor {
    private val json = Json { ignoreUnknownKeys = true }

    fun cancel() {
        if (NativeBridge.loaded) {
            NativeBridge.nativeCancel()
        }
    }

    fun compress(output: String, inputs: List<String>, store: Boolean): Result<CompressSummary> =
        compressAdvanced(
            output = output,
            inputs = inputs,
            format = ArchiveFormat.Zip,
            level = if (store) CompressionLevel.Store else CompressionLevel.Normal,
            password = null,
            splitBytes = 0L,
        )

    fun compressAdvanced(
        output: String,
        inputs: List<String>,
        format: ArchiveFormat = ArchiveFormat.Zip,
        level: CompressionLevel = CompressionLevel.Normal,
        password: String? = null,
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
            put("format", format.id)
            put("level", level.level)
            if (!password.isNullOrEmpty() && format == ArchiveFormat.Zip) {
                put("password", password)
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
