package com.cronosmanager.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.android.apksig.apk.MinSdkVersionException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class ApkCertInfo(
    val subject: String,
    val issuer: String,
    val validFrom: String,
    val validUntil: String,
    val sha256: String,
    val sha1: String,
    val md5: String,
)

data class ApkInspection(
    val filePath: String,
    val fileName: String,
    val fileSize: Long,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val abis: List<String>,
    val dexCount: Int,
    val entryCount: Int,
    val permissions: List<String>,
    val activitiesCount: Int,
    val servicesCount: Int,
    val receiversCount: Int,
    val providersCount: Int,
    val arscUncompressed: Boolean,
    val signatureVerified: Boolean,
    val schemes: List<String>,
    val signatureError: String?,
    val certificates: List<ApkCertInfo>,
    val icon: Bitmap?,
)

data class ApkEditRequest(
    val newPackageName: String,
    val newAppName: String?,
    val newVersionName: String?,
    val newVersionCode: Int?,
    val outputFileName: String,
    val expandRelativeNames: Boolean = true,
    val renameAuthorities: Boolean = true,
    val autoSign: Boolean = true,
)

data class ApkPatchResult(
    val outputFile: File,
    val packageName: String,
    val signed: Boolean,
    val expandedComponents: Int,
    val renamedAuthorities: Int,
)

private const val TESTKEY_ASSET = "cronos_testkey.p12"
private const val TESTKEY_PASS = "cronoskey"
private const val TESTKEY_ALIAS = "cronos"

object ApkInspector {
    private val pkgRegex = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")

    fun isValidPackageName(pkg: String): Boolean = pkgRegex.matches(pkg.trim())

    fun inspect(context: Context, apkFile: File): Result<ApkInspection> = runCatching {
        if (!apkFile.isFile || !apkFile.canRead()) {
            throw IllegalStateException("APK file cannot be read.")
        }

        val abis = LinkedHashSet<String>()
        var dexCount = 0
        var entryCount = 0
        var arscUncompressed = false
        var manifestBytes: ByteArray? = null

        ZipFile(apkFile).use { zip ->
            val en = zip.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                entryCount++
                val name = e.name
                when {
                    name == "AndroidManifest.xml" -> {
                        manifestBytes = zip.getInputStream(e).use { it.readBytes() }
                    }
                    name == "resources.arsc" -> {
                        arscUncompressed = e.method == ZipEntry.STORED
                    }
                    name.startsWith("lib/") && name.endsWith(".so") -> {
                        val seg = name.removePrefix("lib/").substringBefore('/')
                        if (seg.isNotBlank()) abis.add(seg)
                    }
                    name.startsWith("classes") && name.endsWith(".dex") && !name.contains('/') -> {
                        dexCount++
                    }
                }
            }
        }

        val axmlMeta = manifestBytes?.let { runCatching { AxmlEditor.inspect(it) }.getOrNull() }

        val pm = context.packageManager
        val flags = PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        }

        var appName = axmlMeta?.appLabel.orEmpty()
        var iconBitmap: Bitmap? = null
        val appInfo = pkgInfo?.applicationInfo
        if (appInfo != null) {
            appInfo.sourceDir = apkFile.absolutePath
            appInfo.publicSourceDir = apkFile.absolutePath
            val pmLabel = runCatching { pm.getApplicationLabel(appInfo)?.toString() }.getOrNull()
            if (!pmLabel.isNullOrBlank()) appName = pmLabel
            iconBitmap = runCatching { drawableToBitmap(pm.getApplicationIcon(appInfo), 120) }.getOrNull()
        }

        val packageName = pkgInfo?.packageName?.takeIf { it.isNotBlank() }
            ?: axmlMeta?.packageName
            ?: ""
        val versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() }
            ?: axmlMeta?.versionName
            ?: ""
        val versionCode = if (pkgInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
            else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        } else {
            axmlMeta?.versionCode?.toLong() ?: 0L
        }
        val minSdk = appInfo?.minSdkVersion?.takeIf { it > 0 } ?: (axmlMeta?.minSdk ?: 0)
        val targetSdk = appInfo?.targetSdkVersion?.takeIf { it > 0 } ?: (axmlMeta?.targetSdk ?: 0)

        val permissions = (
            pkgInfo?.requestedPermissions?.toList().orEmpty() +
                axmlMeta?.permissions.orEmpty()
            ).distinct().sorted()

        val activitiesCount = pkgInfo?.activities?.size ?: (axmlMeta?.activitiesCount ?: 0)
        val servicesCount = pkgInfo?.services?.size ?: (axmlMeta?.servicesCount ?: 0)
        val receiversCount = pkgInfo?.receivers?.size ?: (axmlMeta?.receiversCount ?: 0)
        val providersCount = pkgInfo?.providers?.size ?: (axmlMeta?.providersCount ?: 0)

        var sigVerified = false
        val schemes = mutableListOf<String>()
        var sigError: String? = null
        val certs = mutableListOf<ApkCertInfo>()

        try {
            val res = ApkVerifier.Builder(apkFile).build().verify()
            sigVerified = res.isVerified
            if (res.isVerifiedUsingV1Scheme) schemes.add("v1")
            if (res.isVerifiedUsingV2Scheme) schemes.add("v2")
            if (res.isVerifiedUsingV3Scheme) schemes.add("v3")
            if (!sigVerified) {
                sigError = res.allErrors.firstOrNull()?.toString() ?: "Signature not verified"
            }
            val fmt = SimpleDateFormat("dd MMM yyyy", Locale.US)
            res.signerCertificates.forEach { cert ->
                val enc = cert.encoded
                certs.add(
                    ApkCertInfo(
                        subject = cert.subjectX500Principal?.name.orEmpty(),
                        issuer = cert.issuerX500Principal?.name.orEmpty(),
                        validFrom = fmt.format(cert.notBefore ?: Date(0)),
                        validUntil = fmt.format(cert.notAfter ?: Date(0)),
                        sha256 = digestHex(enc, "SHA-256"),
                        sha1 = digestHex(enc, "SHA-1"),
                        md5 = digestHex(enc, "MD5"),
                    ),
                )
            }
        } catch (err: Exception) {
            sigVerified = false
            sigError = err.message ?: "Could not verify APK signature."
        }

        ApkInspection(
            filePath = apkFile.absolutePath,
            fileName = apkFile.name,
            fileSize = apkFile.length(),
            appName = appName.ifBlank { apkFile.nameWithoutExtension },
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            abis = abis.sorted(),
            dexCount = dexCount,
            entryCount = entryCount,
            permissions = permissions,
            activitiesCount = activitiesCount,
            servicesCount = servicesCount,
            receiversCount = receiversCount,
            providersCount = providersCount,
            arscUncompressed = arscUncompressed,
            signatureVerified = sigVerified,
            schemes = schemes,
            signatureError = sigError,
            certificates = certs,
            icon = iconBitmap,
        )
    }

    /**
     * Auto-signs an existing APK cleanly with v1 + v2 + v3 without touching the original file.
     */
    fun signOnly(
        context: Context,
        inputApk: File,
        outputFileName: String? = null,
        onStatus: (String) -> Unit = {},
    ): Result<File> = runCatching {
        if (!inputApk.isFile || !inputApk.canRead()) {
            throw IllegalStateException("Input APK cannot be read.")
        }
        val parent = inputApk.parentFile ?: throw IllegalStateException("Invalid output directory.")
        val targetName = (outputFileName?.trim().takeIf { !it.isNullOrBlank() }
            ?: "${inputApk.nameWithoutExtension}_signed.apk").let {
            if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk"
        }
        val finalOut = uniqueOutputFile(parent, targetName, avoid = inputApk)
        val alignedTmp = File(context.cacheDir, "cronos_align_${System.nanoTime()}.apk")
        val signedTmp = File(context.cacheDir, "cronos_sign_${System.nanoTime()}.apk")
        try {
            onStatus("Aligning APK entries…")
            repackAlignedApk(inputApk, alignedTmp, replacedManifest = null)
            onStatus("Signing APK (v1 + v2 + v3)…")
            signApkWithTestKey(context, alignedTmp, signedTmp)
            onStatus("Saving signed APK…")
            moveToDestination(signedTmp, finalOut)
            finalOut
        } finally {
            alignedTmp.delete()
            signedTmp.delete()
        }
    }

    /**
     * Patches AndroidManifest.xml (package name, app label, version, relative component names,
     * provider authorities & custom permissions), aligns all stored entries, and auto-signs
     * with v1 + v2 + v3. Original APK is NEVER modified.
     */
    fun patchAndSign(
        context: Context,
        inputApk: File,
        request: ApkEditRequest,
        onStatus: (String) -> Unit = {},
    ): Result<ApkPatchResult> = runCatching {
        if (!inputApk.isFile || !inputApk.canRead()) {
            throw IllegalStateException("Input APK cannot be read.")
        }
        val cleanPkg = request.newPackageName.trim()
        if (!isValidPackageName(cleanPkg)) {
            throw IllegalArgumentException("Package name must look like com.example.app (letters, digits, underscores, at least two segments).")
        }
        val parent = inputApk.parentFile ?: throw IllegalStateException("Invalid output directory.")
        val rawName = request.outputFileName.trim().ifBlank { "${inputApk.nameWithoutExtension}_patched.apk" }
        val finalName = if (rawName.endsWith(".apk", ignoreCase = true)) rawName else "$rawName.apk"
        val finalOut = uniqueOutputFile(parent, finalName, avoid = inputApk)

        onStatus("Reading binary AndroidManifest.xml…")
        val originalManifest = ZipFile(inputApk).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml")
                ?: throw IllegalStateException("AndroidManifest.xml not found in APK.")
            zip.getInputStream(entry).use { it.readBytes() }
        }

        onStatus("Patching manifest metadata…")
        val patch = AxmlEditor.patch(
            raw = originalManifest,
            newPackage = cleanPkg,
            newAppName = request.newAppName?.trim()?.takeIf { it.isNotEmpty() },
            newVersionName = request.newVersionName?.trim()?.takeIf { it.isNotEmpty() },
            newVersionCode = request.newVersionCode,
            expandRelativeNames = request.expandRelativeNames,
            renameAuthorities = request.renameAuthorities,
        )

        val alignedTmp = File(context.cacheDir, "cronos_patch_align_${System.nanoTime()}.apk")
        val signedTmp = File(context.cacheDir, "cronos_patch_sign_${System.nanoTime()}.apk")
        try {
            onStatus("Repacking & aligning APK…")
            repackAlignedApk(inputApk, alignedTmp, replacedManifest = patch.bytes)

            if (request.autoSign) {
                onStatus("Auto-signing (v1 + v2 + v3)…")
                signApkWithTestKey(context, alignedTmp, signedTmp)
                onStatus("Writing final signed APK…")
                moveToDestination(signedTmp, finalOut)
            } else {
                onStatus("Writing patched unsigned APK…")
                moveToDestination(alignedTmp, finalOut)
            }

            ApkPatchResult(
                outputFile = finalOut,
                packageName = cleanPkg,
                signed = request.autoSign,
                expandedComponents = patch.expandedComponents,
                renamedAuthorities = patch.renamedAuthorities,
            )
        } finally {
            alignedTmp.delete()
            signedTmp.delete()
        }
    }

    private fun loadSigningCredentials(context: Context): SigningCredentials {
        runCatching { DeviceSigningKey.loadOrCreate(context) }.getOrNull()?.let { return it }
        val ks = KeyStore.getInstance("PKCS12")
        context.assets.open(TESTKEY_ASSET).use { stream ->
            ks.load(stream, TESTKEY_PASS.toCharArray())
        }
        val key = ks.getKey(TESTKEY_ALIAS, TESTKEY_PASS.toCharArray()) as? PrivateKey
            ?: throw IllegalStateException("Fallback signing key could not be loaded.")
        val cert = ks.getCertificate(TESTKEY_ALIAS) as? X509Certificate
            ?: throw IllegalStateException("Fallback signing certificate could not be loaded.")
        return SigningCredentials(key, cert, isDeviceKey = false)
    }

    private fun signApkWithTestKey(context: Context, inputApk: File, outputApk: File) {
        val creds = loadSigningCredentials(context)
        val signerConfig = ApkSigner.SignerConfig.Builder("CRONOS", creds.privateKey, listOf(creds.certificate)).build()

        fun runSign(minSdkOverride: Int?) {
            val builder = ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(inputApk)
                .setOutputApk(outputApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setOtherSignersSignaturesPreserved(false)
            if (minSdkOverride != null) {
                builder.setMinSdkVersion(minSdkOverride)
            }
            builder.build().sign()
        }

        try {
            runSign(null)
        } catch (_: MinSdkVersionException) {
            if (outputApk.exists()) outputApk.delete()
            runSign(21)
        }
    }

    /**
     * Rebuilds the APK without old META-INF signature files, replaces AndroidManifest.xml if
     * provided, keeps resources.arsc STORED + 4-byte aligned, and aligns STORED .so files to
     * 16 KiB (compatible with both 4 KB and Android 15/16 16 KB page-size devices).
     */
    private fun repackAlignedApk(inputApk: File, outputApk: File, replacedManifest: ByteArray?) {
        val buf = ByteArray(128 * 1024)
        ZipFile(inputApk).use { zip ->
            FileOutputStream(outputApk).use { fos ->
                val counter = CountingOutputStream(fos)
                ZipOutputStream(counter).use { zos ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val orig = entries.nextElement()
                        val name = orig.name
                        if (isOldSignatureEntry(name)) continue

                        if (name == "AndroidManifest.xml" && replacedManifest != null) {
                            val outEntry = ZipEntry(name).apply {
                                method = ZipEntry.DEFLATED
                                time = orig.time
                            }
                            zos.putNextEntry(outEntry)
                            zos.write(replacedManifest)
                            zos.closeEntry()
                            continue
                        }

                        if (orig.isDirectory) {
                            val dirEntry = ZipEntry(name).apply {
                                method = ZipEntry.STORED
                                size = 0L
                                compressedSize = 0L
                                crc = 0L
                                time = orig.time
                            }
                            zos.putNextEntry(dirEntry)
                            zos.closeEntry()
                            continue
                        }

                        val forceStored = name == "resources.arsc"
                        val keepStored = orig.method == ZipEntry.STORED || forceStored

                        if (keepStored) {
                            zos.flush()
                            val alignment = if (name.endsWith(".so", ignoreCase = true)) 16384 else 4
                            val nameBytesLen = name.toByteArray(Charsets.UTF_8).size
                            val dataOffsetWithoutExtra = counter.bytesWritten + 30L + nameBytesLen
                            val rem = (dataOffsetWithoutExtra % alignment).toInt()
                            val padLen = if (rem == 0) 0 else alignment - rem

                            val (sizeVal, crcVal) = if (orig.method == ZipEntry.STORED && orig.size >= 0L && orig.crc >= 0L) {
                                orig.size to orig.crc
                            } else {
                                val crcCalc = CRC32()
                                var streamedSize = 0L
                                zip.getInputStream(orig).use { input ->
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n <= 0) break
                                        crcCalc.update(buf, 0, n)
                                        streamedSize += n
                                    }
                                }
                                streamedSize to crcCalc.value
                            }

                            val outEntry = ZipEntry(name).apply {
                                method = ZipEntry.STORED
                                size = sizeVal
                                compressedSize = sizeVal
                                crc = crcVal
                                time = orig.time
                                if (padLen > 0) extra = ByteArray(padLen)
                            }
                            zos.putNextEntry(outEntry)
                            zip.getInputStream(orig).use { input ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    zos.write(buf, 0, n)
                                }
                            }
                            zos.closeEntry()
                        } else {
                            val outEntry = ZipEntry(name).apply {
                                method = ZipEntry.DEFLATED
                                time = orig.time
                            }
                            zos.putNextEntry(outEntry)
                            zip.getInputStream(orig).use { input ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    zos.write(buf, 0, n)
                                }
                            }
                            zos.closeEntry()
                        }
                    }
                }
            }
        }
    }

    private fun isOldSignatureEntry(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val rest = name.removePrefix("META-INF/")
        if (rest.contains('/')) return false
        val upper = rest.uppercase(Locale.US)
        return upper == "MANIFEST.MF" ||
            upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC") ||
            upper.startsWith("SIG-")
    }

    private fun uniqueOutputFile(dir: File, name: String, avoid: File): File {
        val candidate = File(dir, name)
        if (!candidate.exists() && candidate.absolutePath != avoid.absolutePath) return candidate
        val base = name.removeSuffix(".apk").removeSuffix(".APK")
        var n = 2
        while (n < 999) {
            val next = File(dir, "${base}_$n.apk")
            if (!next.exists() && next.absolutePath != avoid.absolutePath) return next
            n++
        }
        return File(dir, "${base}_${System.currentTimeMillis()}.apk")
    }

    private fun moveToDestination(src: File, dst: File) {
        if (src.renameTo(dst)) return
        src.inputStream().use { input ->
            FileOutputStream(dst).use { out ->
                input.copyTo(out, 128 * 1024)
                out.flush()
            }
        }
        src.delete()
    }

    private fun digestHex(bytes: ByteArray, algo: String): String {
        val digest = MessageDigest.getInstance(algo).digest(bytes)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(sizePx) ?: sizePx
        val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(sizePx) ?: sizePx
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten += 1L
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len.toLong()
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }
}

// ============================================================================
// Pure-Kotlin Android Binary XML (AXML) Inspector & Safe String-Appending Patcher
// ============================================================================

internal data class AxmlMetadata(
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val versionCode: Int,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<String>,
    val activitiesCount: Int,
    val servicesCount: Int,
    val receiversCount: Int,
    val providersCount: Int,
)

internal data class AxmlPatchOutput(
    val bytes: ByteArray,
    val expandedComponents: Int,
    val renamedAuthorities: Int,
)

internal object AxmlEditor {
    private const val RES_XML_TYPE = 0x0003
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102

    private const val UTF8_FLAG = 0x00000100
    private const val SORTED_FLAG = 0x00000001

    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11

    private const val ATTR_LABEL = 0x01010001
    private const val ATTR_NAME = 0x01010003
    private const val ATTR_AUTHORITIES = 0x01010018
    private const val ATTR_MIN_SDK = 0x0101020c
    private const val ATTR_TARGET_SDK = 0x01010270
    private const val ATTR_VERSION_CODE = 0x0101021b
    private const val ATTR_VERSION_NAME = 0x0101021c
    private const val ATTR_TARGET_ACTIVITY = 0x01010402

    private val componentTags = setOf(
        "application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation",
    )

    private class StringPool(
        val chunkOffset: Int,
        val chunkSize: Int,
        val headerSize: Int,
        val styleCount: Int,
        val flags: Int,
        val isUtf8: Boolean,
        val strings: MutableList<String>,
        val styleOffsetsRaw: ByteArray,
        val stylesRaw: ByteArray,
    ) {
        private val addedIndex = HashMap<String, Int>()

        fun getOrAppend(value: String): Int {
            addedIndex[value]?.let { return it }
            val idx = strings.size
            strings.add(value)
            addedIndex[value] = idx
            return idx
        }

        fun serialize(): ByteArray {
            val stringCount = strings.size
            val offsets = IntArray(stringCount)
            val strData = ByteArrayOutputStream(strings.size * 24)

            for (i in 0 until stringCount) {
                offsets[i] = strData.size()
                val s = strings[i]
                if (isUtf8) {
                    writeUtf8Length(strData, s.length)
                    val bytes = s.toByteArray(Charsets.UTF_8)
                    writeUtf8Length(strData, bytes.size)
                    strData.write(bytes)
                    strData.write(0)
                } else {
                    writeUtf16Length(strData, s.length)
                    for (c in s) {
                        val code = c.code
                        strData.write(code and 0xFF)
                        strData.write((code ushr 8) and 0xFF)
                    }
                    strData.write(0)
                    strData.write(0)
                }
            }
            while (strData.size() % 4 != 0) strData.write(0)
            val stringBytes = strData.toByteArray()

            val stringsStart = headerSize + stringCount * 4 + styleCount * 4
            val stylesStart = if (styleCount > 0 && stylesRaw.isNotEmpty()) stringsStart + stringBytes.size else 0
            var totalSize = stringsStart + stringBytes.size + if (stylesStart > 0) stylesRaw.size else 0
            val tailPad = (4 - (totalSize % 4)) % 4
            totalSize += tailPad

            val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
            out.putShort(RES_STRING_POOL_TYPE.toShort())
            out.putShort(headerSize.toShort())
            out.putInt(totalSize)
            out.putInt(stringCount)
            out.putInt(styleCount)
            out.putInt(flags and SORTED_FLAG.inv())
            out.putInt(stringsStart)
            out.putInt(stylesStart)
            if (headerSize > 28) {
                out.put(ByteArray(headerSize - 28))
            }
            for (off in offsets) out.putInt(off)
            if (styleOffsetsRaw.isNotEmpty()) out.put(styleOffsetsRaw)
            out.put(stringBytes)
            if (stylesStart > 0) out.put(stylesRaw)
            if (tailPad > 0) out.put(ByteArray(tailPad))
            return out.array()
        }
    }

    fun inspect(raw: ByteArray): AxmlMetadata {
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        if (raw.size < 8 || (buf.getShort(0).toInt() and 0xFFFF) != RES_XML_TYPE) {
            throw IllegalStateException("Not a valid binary AndroidManifest.xml.")
        }
        val fileHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        var pool: StringPool? = null
        var resMap = IntArray(0)

        var packageName = ""
        var appLabel = ""
        var versionName = ""
        var versionCode = 0
        var minSdk = 0
        var targetSdk = 0
        val permissions = mutableListOf<String>()
        var activities = 0
        var services = 0
        var receivers = 0
        var providers = 0

        var pos = fileHeaderSize
        while (pos + 8 <= raw.size) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val hdrSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > raw.size) break

            when (type) {
                RES_STRING_POOL_TYPE -> pool = parseStringPool(raw, pos, hdrSize, chunkSize)
                RES_XML_RESOURCE_MAP_TYPE -> resMap = parseResourceMap(buf, pos, hdrSize, chunkSize)
                RES_XML_START_ELEMENT_TYPE -> {
                    val sp = pool ?: break
                    val tagIdx = buf.getInt(pos + hdrSize + 4)
                    val tagName = sp.strings.getOrNull(tagIdx).orEmpty()
                    when (tagName) {
                        "activity" -> activities++
                        "service" -> services++
                        "receiver" -> receivers++
                        "provider" -> providers++
                    }
                    val attrStart = buf.getShort(pos + hdrSize + 8).toInt() and 0xFFFF
                    val attrSize = buf.getShort(pos + hdrSize + 10).toInt() and 0xFFFF
                    val attrCount = buf.getShort(pos + hdrSize + 12).toInt() and 0xFFFF
                    val base = pos + hdrSize + attrStart
                    for (i in 0 until attrCount) {
                        val aOff = base + i * attrSize
                        if (aOff + 20 > pos + chunkSize) break
                        val aNameIdx = buf.getInt(aOff + 4)
                        val aRawVal = buf.getInt(aOff + 8)
                        val aType = buf.get(aOff + 15).toInt() and 0xFF
                        val aData = buf.getInt(aOff + 16)
                        val aName = sp.strings.getOrNull(aNameIdx).orEmpty()
                        val aResId = resMap.getOrNull(aNameIdx) ?: 0

                        fun strVal(): String? = when {
                            aType == TYPE_STRING && aData in sp.strings.indices -> sp.strings[aData]
                            aRawVal in sp.strings.indices -> sp.strings[aRawVal]
                            else -> null
                        }

                        fun intVal(): Int? = if (aType == TYPE_INT_DEC || aType == TYPE_INT_HEX) aData else null

                        when (tagName) {
                            "manifest" -> {
                                if (aName == "package" && aResId == 0) {
                                    strVal()?.let { packageName = it }
                                } else if (aResId == ATTR_VERSION_NAME || aName == "versionName") {
                                    strVal()?.let { versionName = it }
                                } else if (aResId == ATTR_VERSION_CODE || aName == "versionCode") {
                                    intVal()?.let { versionCode = it }
                                }
                            }
                            "application" -> {
                                if (aResId == ATTR_LABEL || aName == "label") {
                                    if (aType == TYPE_STRING) strVal()?.let { appLabel = it }
                                }
                            }
                            "uses-sdk" -> {
                                if (aResId == ATTR_MIN_SDK || aName == "minSdkVersion") {
                                    intVal()?.let { minSdk = it }
                                } else if (aResId == ATTR_TARGET_SDK || aName == "targetSdkVersion") {
                                    intVal()?.let { targetSdk = it }
                                }
                            }
                            "uses-permission" -> {
                                if (aResId == ATTR_NAME || aName == "name") {
                                    strVal()?.takeIf { it.isNotBlank() }?.let { permissions.add(it) }
                                }
                            }
                        }
                    }
                }
            }
            pos += chunkSize
        }

        return AxmlMetadata(
            packageName = packageName,
            appLabel = appLabel,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            permissions = permissions,
            activitiesCount = activities,
            servicesCount = services,
            receiversCount = receivers,
            providersCount = providers,
        )
    }

    fun patch(
        raw: ByteArray,
        newPackage: String,
        newAppName: String?,
        newVersionName: String?,
        newVersionCode: Int?,
        expandRelativeNames: Boolean,
        renameAuthorities: Boolean,
    ): AxmlPatchOutput {
        val working = raw.copyOf()
        val buf = ByteBuffer.wrap(working).order(ByteOrder.LITTLE_ENDIAN)
        if (working.size < 8 || (buf.getShort(0).toInt() and 0xFFFF) != RES_XML_TYPE) {
            throw IllegalStateException("AndroidManifest.xml is not a valid binary XML file.")
        }
        val fileHeaderSize = buf.getShort(2).toInt() and 0xFFFF

        var pool: StringPool? = null
        var resMap = IntArray(0)
        var oldPackage = ""

        var pos = fileHeaderSize
        while (pos + 8 <= working.size) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val hdrSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > working.size) break

            when (type) {
                RES_STRING_POOL_TYPE -> if (pool == null) pool = parseStringPool(working, pos, hdrSize, chunkSize)
                RES_XML_RESOURCE_MAP_TYPE -> resMap = parseResourceMap(buf, pos, hdrSize, chunkSize)
                RES_XML_START_ELEMENT_TYPE -> {
                    val sp = pool ?: break
                    val tagIdx = buf.getInt(pos + hdrSize + 4)
                    if (sp.strings.getOrNull(tagIdx) == "manifest" && oldPackage.isEmpty()) {
                        val attrStart = buf.getShort(pos + hdrSize + 8).toInt() and 0xFFFF
                        val attrSize = buf.getShort(pos + hdrSize + 10).toInt() and 0xFFFF
                        val attrCount = buf.getShort(pos + hdrSize + 12).toInt() and 0xFFFF
                        val base = pos + hdrSize + attrStart
                        for (i in 0 until attrCount) {
                            val aOff = base + i * attrSize
                            if (aOff + 20 > pos + chunkSize) break
                            val aNameIdx = buf.getInt(aOff + 4)
                            val aResId = resMap.getOrNull(aNameIdx) ?: 0
                            if (aResId == 0 && sp.strings.getOrNull(aNameIdx) == "package") {
                                val aData = buf.getInt(aOff + 16)
                                oldPackage = sp.strings.getOrNull(aData).orEmpty()
                                break
                            }
                        }
                    }
                }
            }
            pos += chunkSize
        }

        val sp = pool ?: throw IllegalStateException("String pool missing from AndroidManifest.xml.")
        val pkgChanged = oldPackage.isNotEmpty() && oldPackage != newPackage
        var expandedCount = 0
        var renamedAuthCount = 0

        fun writeStringAttr(aOff: Int, value: String) {
            val idx = sp.getOrAppend(value)
            buf.putInt(aOff + 8, idx)
            buf.putShort(aOff + 12, 8.toShort())
            buf.put(aOff + 14, 0.toByte())
            buf.put(aOff + 15, TYPE_STRING.toByte())
            buf.putInt(aOff + 16, idx)
        }

        fun writeIntAttr(aOff: Int, value: Int) {
            buf.putInt(aOff + 8, -1)
            buf.putShort(aOff + 12, 8.toShort())
            buf.put(aOff + 14, 0.toByte())
            buf.put(aOff + 15, TYPE_INT_DEC.toByte())
            buf.putInt(aOff + 16, value)
        }

        pos = fileHeaderSize
        while (pos + 8 <= working.size) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val hdrSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > working.size) break

            if (type == RES_XML_START_ELEMENT_TYPE) {
                val tagIdx = buf.getInt(pos + hdrSize + 4)
                val tagName = sp.strings.getOrNull(tagIdx).orEmpty()
                val attrStart = buf.getShort(pos + hdrSize + 8).toInt() and 0xFFFF
                val attrSize = buf.getShort(pos + hdrSize + 10).toInt() and 0xFFFF
                val attrCount = buf.getShort(pos + hdrSize + 12).toInt() and 0xFFFF
                val base = pos + hdrSize + attrStart

                for (i in 0 until attrCount) {
                    val aOff = base + i * attrSize
                    if (aOff + 20 > pos + chunkSize) break
                    val aNameIdx = buf.getInt(aOff + 4)
                    val aRawVal = buf.getInt(aOff + 8)
                    val aType = buf.get(aOff + 15).toInt() and 0xFF
                    val aData = buf.getInt(aOff + 16)
                    val aName = sp.strings.getOrNull(aNameIdx).orEmpty()
                    val aResId = resMap.getOrNull(aNameIdx) ?: 0
                    val curStr = when {
                        aType == TYPE_STRING && aData in sp.strings.indices -> sp.strings[aData]
                        aRawVal in sp.strings.indices -> sp.strings[aRawVal]
                        else -> null
                    }

                    when {
                        tagName == "manifest" && aResId == 0 && aName == "package" -> {
                            writeStringAttr(aOff, newPackage)
                        }
                        tagName == "manifest" && newVersionName != null && (aResId == ATTR_VERSION_NAME || aName == "versionName") -> {
                            writeStringAttr(aOff, newVersionName)
                        }
                        tagName == "manifest" && newVersionCode != null && (aResId == ATTR_VERSION_CODE || aName == "versionCode") -> {
                            writeIntAttr(aOff, newVersionCode)
                        }
                        tagName == "application" && newAppName != null && (aResId == ATTR_LABEL || aName == "label") -> {
                            writeStringAttr(aOff, newAppName)
                        }
                        pkgChanged && expandRelativeNames && tagName in componentTags &&
                            (aResId == ATTR_NAME || aResId == ATTR_TARGET_ACTIVITY) && curStr != null -> {
                            val expanded = expandClassName(curStr, oldPackage)
                            if (expanded != null) {
                                writeStringAttr(aOff, expanded)
                                expandedCount++
                            }
                        }
                        pkgChanged && renameAuthorities && tagName == "provider" &&
                            (aResId == ATTR_AUTHORITIES || aName == "authorities") && curStr != null -> {
                            val updated = curStr.split(';').joinToString(";") { part ->
                                val p = part.trim()
                                when {
                                    p == oldPackage -> newPackage
                                    p.startsWith("$oldPackage.") -> newPackage + p.removePrefix(oldPackage)
                                    else -> p
                                }
                            }
                            if (updated != curStr) {
                                writeStringAttr(aOff, updated)
                                renamedAuthCount++
                            }
                        }
                        pkgChanged && renameAuthorities &&
                            (tagName == "permission" || tagName == "uses-permission") &&
                            (aResId == ATTR_NAME || aName == "name") && curStr != null -> {
                            if (curStr.startsWith("$oldPackage.")) {
                                val updated = newPackage + curStr.removePrefix(oldPackage)
                                writeStringAttr(aOff, updated)
                                renamedAuthCount++
                            }
                        }
                    }
                }
            }
            pos += chunkSize
        }

        val newPoolBytes = sp.serialize()
        val beforeSize = sp.chunkOffset
        val afterStart = sp.chunkOffset + sp.chunkSize
        val afterSize = working.size - afterStart
        val newTotalSize = beforeSize + newPoolBytes.size + afterSize

        val out = ByteArray(newTotalSize)
        System.arraycopy(working, 0, out, 0, beforeSize)
        System.arraycopy(newPoolBytes, 0, out, beforeSize, newPoolBytes.size)
        System.arraycopy(working, afterStart, out, beforeSize + newPoolBytes.size, afterSize)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, newTotalSize)

        return AxmlPatchOutput(
            bytes = out,
            expandedComponents = expandedCount,
            renamedAuthorities = renamedAuthCount,
        )
    }

    private fun expandClassName(name: String, oldPackage: String): String? = when {
        name.startsWith(".") -> "$oldPackage$name"
        !name.contains('.') && name.isNotEmpty() -> "$oldPackage.$name"
        else -> null
    }

    private fun parseResourceMap(buf: ByteBuffer, offset: Int, hdrSize: Int, chunkSize: Int): IntArray {
        val count = ((chunkSize - hdrSize) / 4).coerceAtLeast(0)
        return IntArray(count) { i -> buf.getInt(offset + hdrSize + i * 4) }
    }

    private fun parseStringPool(raw: ByteArray, offset: Int, hdrSize: Int, chunkSize: Int): StringPool {
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val stringCount = buf.getInt(offset + 8)
        val styleCount = buf.getInt(offset + 12)
        val flags = buf.getInt(offset + 16)
        val stringsStart = buf.getInt(offset + 20)
        val stylesStart = buf.getInt(offset + 24)
        val isUtf8 = (flags and UTF8_FLAG) != 0

        val offsetsBase = offset + hdrSize
        val stringOffsets = IntArray(stringCount) { i -> buf.getInt(offsetsBase + i * 4) }
        val styleOffsetsBase = offsetsBase + stringCount * 4
        val styleOffsetsBytes = if (styleCount > 0) {
            raw.copyOfRange(styleOffsetsBase, (styleOffsetsBase + styleCount * 4).coerceAtMost(offset + chunkSize))
        } else {
            ByteArray(0)
        }

        val dataBase = offset + stringsStart
        val dataEnd = if (styleCount > 0 && stylesStart > stringsStart) {
            (offset + stylesStart).coerceAtMost(offset + chunkSize)
        } else {
            offset + chunkSize
        }

        val strings = ArrayList<String>(stringCount + 16)
        for (i in 0 until stringCount) {
            val sPos = dataBase + stringOffsets[i]
            if (sPos < dataBase || sPos >= dataEnd) {
                strings.add("")
                continue
            }
            if (isUtf8) {
                var p = sPos
                val (_, step1) = readUtf8Length(raw, p)
                p += step1
                val (byteLen, step2) = readUtf8Length(raw, p)
                p += step2
                val safeEnd = (p + byteLen).coerceAtMost(dataEnd)
                strings.add(if (safeEnd >= p) String(raw, p, safeEnd - p, Charsets.UTF_8) else "")
            } else {
                var p = sPos
                val (charLen, step) = readUtf16Length(raw, p)
                p += step
                val byteLen = charLen * 2
                val safeEnd = (p + byteLen).coerceAtMost(dataEnd)
                strings.add(if (safeEnd >= p) String(raw, p, safeEnd - p, Charsets.UTF_16LE) else "")
            }
        }

        val stylesRaw = if (styleCount > 0 && stylesStart > 0 && offset + stylesStart < offset + chunkSize) {
            raw.copyOfRange(offset + stylesStart, offset + chunkSize)
        } else {
            ByteArray(0)
        }

        return StringPool(
            chunkOffset = offset,
            chunkSize = chunkSize,
            headerSize = hdrSize,
            styleCount = styleCount,
            flags = flags,
            isUtf8 = isUtf8,
            strings = strings,
            styleOffsetsRaw = styleOffsetsBytes,
            stylesRaw = stylesRaw,
        )
    }

    private fun readUtf8Length(raw: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos >= raw.size) return 0 to 0
        val first = raw[pos].toInt() and 0xFF
        return if ((first and 0x80) == 0) {
            first to 1
        } else {
            val second = if (pos + 1 < raw.size) raw[pos + 1].toInt() and 0xFF else 0
            (((first and 0x7F) shl 8) or second) to 2
        }
    }

    private fun writeUtf8Length(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7F) {
            out.write(((len ushr 8) and 0x7F) or 0x80)
            out.write(len and 0xFF)
        } else {
            out.write(len and 0x7F)
        }
    }

    private fun readUtf16Length(raw: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos + 1 >= raw.size) return 0 to 0
        val first = (raw[pos].toInt() and 0xFF) or ((raw[pos + 1].toInt() and 0xFF) shl 8)
        return if ((first and 0x8000) == 0) {
            first to 2
        } else {
            val second = if (pos + 3 < raw.size) {
                (raw[pos + 2].toInt() and 0xFF) or ((raw[pos + 3].toInt() and 0xFF) shl 8)
            } else {
                0
            }
            (((first and 0x7FFF) shl 16) or second) to 4
        }
    }

    private fun writeUtf16Length(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7FFF) {
            val high = ((len ushr 16) and 0x7FFF) or 0x8000
            val low = len and 0xFFFF
            out.write(high and 0xFF)
            out.write((high ushr 8) and 0xFF)
            out.write(low and 0xFF)
            out.write((low ushr 8) and 0xFF)
        } else {
            out.write(len and 0xFF)
            out.write((len ushr 8) and 0xFF)
        }
    }
}
