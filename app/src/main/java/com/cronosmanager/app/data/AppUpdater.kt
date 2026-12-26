package com.cronosmanager.app.data

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.cronosmanager.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val apkDownloadUrl: String?,
    val apkName: String?,
    val apkSize: Long,
)

data class UpdateDownloadProgress(
    val done: Long = 0L,
    val total: Long = 0L,
    val speedBps: Long = 0L,
)

@Serializable
private data class GhRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
private data class GhAsset(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val size: Long = 0L,
)

/**
 * Checks GitHub Releases for strictly newer versions of Cronos Manager,
 * downloads the matching ABI APK directly inside the app, launches the installer,
 * and automatically deletes the downloaded APK once the new version is installed.
 */
object AppUpdater {
    private val json = Json { ignoreUnknownKeys = true }

    private val htmlCommentRe = Regex("""<!--[\s\S]*?-->""")
    private val htmlDivRe = Regex("""<div\b[^>]*>[\s\S]*?</div>""", RegexOption.IGNORE_CASE)
    private val htmlAlignPRe = Regex("""<p\b[^>]*align\s*=[^>]*>[\s\S]*?</p>""", RegexOption.IGNORE_CASE)
    private val htmlDetailsRe = Regex("""<details\b[^>]*>[\s\S]*?</details>""", RegexOption.IGNORE_CASE)
    private val fencedCodeRe = Regex("""```[\s\S]*?```""")
    private val htmlHeadingRe = Regex("""<h[1-6]\b[^>]*>[\s\S]*?</h[1-6]>""", RegexOption.IGNORE_CASE)
    private val htmlSubRe = Regex("""<sub\b[^>]*>[\s\S]*?</sub>""", RegexOption.IGNORE_CASE)
    private val htmlImgRe = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val htmlTagRe = Regex("""<[^>]+>""")
    private val mdImageRe = Regex("""!\[[^\]]*]\([^)]*\)""")
    private val hrLineRe = Regex("""^[-*_─━═]{3,}$""")
    private val mdLinkRe = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val mdBoldStarRe = Regex("""\*\*(.+?)\*\*""")
    private val mdBoldUnderRe = Regex("""__(.+?)__""")
    private val mdItalicRe = Regex("""(?<!\*)\*(?!\s)(.+?)(?<!\s)\*(?!\*)""")
    private val mdCodeRe = Regex("""`([^`]+)`""")
    private val ghPrTailRe = Regex("""\s+by\s+@[\w-]+\s+in\s+https?://\S+$""", RegexOption.IGNORE_CASE)
    private val mdBulletRe = Regex("""^[*\-+•]\s+""")
    private val cancelFlag = AtomicBoolean(false)

    private const val UPDATES_DIR = "updates"

    fun repoReleasesUrl(): String = "https://github.com/${BuildConfig.GITHUB_REPO}/releases/latest"

    fun cancelDownload() {
        cancelFlag.set(true)
    }

    /**
     * Strict forward-only semantic version check.
     * Returns true ONLY when [remote] is strictly greater than [current]
     * (e.g. 0.5.1 -> 0.5.5 or 0.6). Never allows same-version or downgrade updates.
     */
    fun isNewerVersion(remote: String, current: String = BuildConfig.VERSION_NAME): Boolean {
        val r = parseVersionParts(remote)
        val c = parseVersionParts(current)
        if (r.isEmpty() || c.isEmpty()) return false
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    /**
     * Cleans raw GitHub Release Markdown/HTML into a concise, readable in-app changelog
     * showing only actual changes, additions, and fixes (no HTML banners, links, or footers).
     */
    fun formatReleaseNotes(raw: String): String {
        if (raw.isBlank()) return "Bug fixes and performance improvements."

        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        // Remove HTML comments, centered header/footer blocks, details blocks, and fenced code blocks
        text = text.replace(htmlCommentRe, "")
        text = text.replace(htmlDivRe, "")
        text = text.replace(htmlAlignPRe, "")
        text = text.replace(htmlDetailsRe, "")
        text = text.replace(fencedCodeRe, "")
        // Remove HTML headings/subtitles/images and any remaining inline HTML tags
        text = text.replace(htmlHeadingRe, "")
        text = text.replace(htmlSubRe, "")
        text = text.replace(htmlImgRe, "")
        text = text.replace(htmlTagRe, "")
        // Remove Markdown images ![alt](url)
        text = text.replace(mdImageRe, "")

        val cleanedLines = ArrayList<String>()
        var skipSection = false

        for (rawLine in text.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                if (cleanedLines.isNotEmpty() && cleanedLines.last().isNotEmpty()) {
                    cleanedLines.add("")
                }
                continue
            }
            // Skip horizontal rules and Markdown table rows
            if (hrLineRe.matches(trimmed)) continue
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) continue

            val isHeading = trimmed.startsWith("#")
            val headingText = if (isHeading) trimmed.trimStart('#').trim() else trimmed

            if (isHeading) {
                val lower = headingText.lowercase()
                skipSection = lower.contains("new contributor") ||
                    lower.contains("checksum") ||
                    lower.contains("sha256") ||
                    lower.contains("sha-256") ||
                    lower.contains("download") ||
                    lower.contains("build info") ||
                    lower.contains("assets")
                if (skipSection) continue
            }
            if (skipSection) continue

            // Skip common GitHub footer / boilerplate lines
            val lowerTrimmed = trimmed.lowercase()
            if (lowerTrimmed.startsWith("**full changelog**") ||
                lowerTrimmed.startsWith("full changelog:") ||
                lowerTrimmed.contains("found a bug") ||
                lowerTrimmed.contains("have a feature idea") ||
                lowerTrimmed.contains("drop it in our") ||
                lowerTrimmed.contains("join our discord")
            ) {
                continue
            }

            // Strip inline Markdown formatting: links, bold, italic, inline code, GitHub PR/user noise
            var line = headingText
            line = line.replace(mdLinkRe, "$1")
            line = line.replace(mdBoldStarRe, "$1")
            line = line.replace(mdBoldUnderRe, "$1")
            line = line.replace(mdItalicRe, "$1")
            line = line.replace(mdCodeRe, "$1")
            // Clean auto-generated GitHub PR attribution tails (" by @user in https://...")
            line = line.replace(ghPrTailRe, "")
            line = line.trim()
            if (line.isEmpty()) continue

            if (isHeading) {
                if (cleanedLines.isNotEmpty() && cleanedLines.last().isNotEmpty()) {
                    cleanedLines.add("")
                }
                cleanedLines.add(line)
            } else if (mdBulletRe.containsMatchIn(line)) {
                val bulletBody = line.replaceFirst(mdBulletRe, "").trim()
                if (bulletBody.isNotEmpty()) {
                    cleanedLines.add("• $bulletBody")
                }
            } else {
                cleanedLines.add(line)
            }
        }

        while (cleanedLines.isNotEmpty() && cleanedLines.last().isEmpty()) {
            cleanedLines.removeAt(cleanedLines.lastIndex)
        }

        val result = cleanedLines.joinToString("\n").trim()
        return result.ifBlank { "Bug fixes and performance improvements." }
    }

    private fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+').trim()

    private fun parseVersionParts(raw: String): List<Int> {
        val clean = normalizeVersion(raw)
        if (clean.isEmpty()) return emptyList()
        val parts = clean.split('.')
        val out = ArrayList<Int>(parts.size)
        for (p in parts) {
            val num = p.takeWhile { it.isDigit() }.toIntOrNull() ?: return emptyList()
            out.add(num)
        }
        return out
    }

    /**
     * Automatically deletes any downloaded update APKs whose version is now <= the installed version
     * (meaning the update succeeded) as well as any stale .part files.
     */
    suspend fun cleanupInstalledApks(context: Context) = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATES_DIR)
        if (!dir.isDirectory) return@withContext
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { file ->
            val name = file.name
            if (name.endsWith(".part")) {
                runCatching { file.delete() }
            } else if (name.endsWith(".apk", ignoreCase = true)) {
                val ver = name.removePrefix("CronosManager-").removeSuffix(".apk")
                val alreadyInstalled = !isNewerVersion(ver, BuildConfig.VERSION_NAME)
                val expired = now - file.lastModified() > 24L * 60L * 60L * 1000L
                if (alreadyInstalled || expired) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun existingUpdateApk(context: Context, versionName: String): File? {
        val f = File(File(context.cacheDir, UPDATES_DIR), "CronosManager-${normalizeVersion(versionName)}.apk")
        return f.takeIf { it.isFile && it.length() > 100_000L }
    }

    suspend fun checkForUpdate(): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val repo = BuildConfig.GITHUB_REPO.trim()
            if (repo.isEmpty() || !repo.contains('/')) return@runCatching null
            val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "CronosManager/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = conn.responseCode
                if (code == 404) return@runCatching null
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub returned HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val rel = json.decodeFromString<GhRelease>(body)
                if (rel.draft || rel.prerelease) return@runCatching null
                val remoteVer = normalizeVersion(rel.tagName)
                if (!isNewerVersion(remoteVer, BuildConfig.VERSION_NAME)) {
                    return@runCatching null
                }
                val asset = pickMatchingApkAsset(rel.assets)
                AppUpdateInfo(
                    tagName = rel.tagName.ifBlank { "v$remoteVer" },
                    versionName = remoteVer,
                    releaseName = rel.name.ifBlank { "Cronos Manager v$remoteVer" },
                    releaseNotes = formatReleaseNotes(rel.body),
                    releaseUrl = rel.htmlUrl.ifBlank { repoReleasesUrl() },
                    apkDownloadUrl = asset?.browserDownloadUrl?.takeIf { it.isNotBlank() },
                    apkName = asset?.name,
                    apkSize = asset?.size ?: 0L,
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun pickMatchingApkAsset(assets: List<GhAsset>): GhAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null
        val abis = Build.SUPPORTED_ABIS.map { it.lowercase() }
        for (abi in abis) {
            val match = apks.firstOrNull { it.name.lowercase().contains(abi) }
            if (match != null) return match
        }
        return apks.firstOrNull { !it.name.lowercase().contains("armeabi") && !it.name.lowercase().contains("x86") }
            ?: apks.first()
    }

    suspend fun downloadUpdateApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (UpdateDownloadProgress) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val downloadUrl = info.apkDownloadUrl
                ?: throw IllegalStateException("No matching APK found in this release. Tap the GitHub button to download manually.")
            cancelFlag.set(false)
            val dir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
            val target = File(dir, "CronosManager-${normalizeVersion(info.versionName)}.apk")
            val part = File(dir, "${target.name}.part")
            if (part.exists()) runCatching { part.delete() }

            var currentUrl = downloadUrl
            var conn: HttpURLConnection? = null
            try {
                // Follow up to 5 redirects (GitHub Releases redirect to CDN)
                for (redirect in 0 until 5) {
                    val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        instanceFollowRedirects = false
                        connectTimeout = 15_000
                        readTimeout = 30_000
                        setRequestProperty("User-Agent", "CronosManager/${BuildConfig.VERSION_NAME}")
                    }
                    val code = c.responseCode
                    if (code in 301..303 || code == 307 || code == 308) {
                        val loc = c.getHeaderField("Location")
                        c.disconnect()
                        if (loc.isNullOrBlank()) throw IllegalStateException("Invalid redirect from GitHub.")
                        currentUrl = loc
                        continue
                    }
                    conn = c
                    break
                }
                val activeConn = conn ?: throw IllegalStateException("Too many redirects while downloading update.")
                val status = activeConn.responseCode
                if (status !in 200..299) {
                    throw IllegalStateException("Download failed (HTTP $status).")
                }
                val totalBytes = activeConn.contentLengthLong.takeIf { it > 0L } ?: info.apkSize
                val startMs = System.currentTimeMillis()
                var done = 0L
                var lastEmit = 0L
                val buf = ByteArray(64 * 1024)
                activeConn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        while (true) {
                            if (cancelFlag.get()) {
                                throw IllegalStateException("Download cancelled.")
                            }
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L || (totalBytes > 0L && done >= totalBytes)) {
                                lastEmit = now
                                val elapsed = (now - startMs).coerceAtLeast(1L)
                                val bps = (done * 1000L) / elapsed
                                onProgress(UpdateDownloadProgress(done = done, total = totalBytes, speedBps = bps))
                            }
                        }
                    }
                }
                if (target.exists()) runCatching { target.delete() }
                if (!part.renameTo(target)) {
                    throw IllegalStateException("Could not save downloaded update APK.")
                }
                target
            } catch (t: Throwable) {
                runCatching { part.delete() }
                throw t
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
