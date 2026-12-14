package com.cronosmanager.app.util

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class XapkInstallState(
    val active: Boolean = false,
    val title: String = "",
    val stage: String = "",
    val progress: Float = 0f,
    val error: String? = null,
    val done: Boolean = false,
)

/** Installs .xapk, .apks, and .apkm split-APK bundles (including OBB payloads) via Android PackageInstaller. */
object XapkInstaller {
    private const val COPY_BUFFER_SIZE = 256 * 1024

    private val _state = MutableStateFlow(XapkInstallState())
    val state = _state.asStateFlow()

    fun isSplitBundle(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == "xapk" || ext == "apks" || ext == "apkm"
    }

    fun dismiss() {
        _state.value = XapkInstallState()
    }

    internal fun onSystemStatus(status: Int, message: String?) {
        if (status == PackageInstaller.STATUS_SUCCESS) {
            _state.value = _state.value.copy(
                active = false,
                stage = "Installed successfully",
                progress = 1f,
                done = true,
            )
        } else {
            _state.value = _state.value.copy(
                active = false,
                error = message?.takeIf { it.isNotBlank() } ?: "Installation was cancelled or failed.",
            )
        }
    }

    suspend fun install(context: Context, bundlePath: String) {
        val file = File(bundlePath)
        if (!file.isFile) {
            _state.value = XapkInstallState(error = "Bundle file not found.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.value = XapkInstallState(
                error = "Allow \"Install unknown apps\" for Cronos Manager in Settings, then tap the bundle again.",
            )
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }

        _state.value = XapkInstallState(active = true, title = file.name, stage = "Inspecting bundle…", progress = 0.08f)

        withContext(Dispatchers.IO) {
            val installer = context.packageManager.packageInstaller
            var sessionId = -1
            runCatching {
                ZipFile(file).use { zip ->
                    val allEntries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                    val apkEntries = allEntries.filter { it.name.lowercase().endsWith(".apk") }
                    if (apkEntries.isEmpty()) {
                        throw IllegalStateException("No installable APK files found inside ${file.name}.")
                    }

                    // Extract Android/obb/* entries if present in .xapk
                    val obbEntries = allEntries.filter {
                        it.name.replace('\\', '/').startsWith("Android/obb/", ignoreCase = true)
                    }
                    if (obbEntries.isNotEmpty()) {
                        _state.value = _state.value.copy(stage = "Copying OBB game data…", progress = 0.22f)
                        val externalRoot = Environment.getExternalStorageDirectory()
                        for (obb in obbEntries) {
                            val cleanRel = obb.name.replace('\\', '/').trimStart('/')
                            if (cleanRel.contains("..")) continue
                            val dest = File(externalRoot, cleanRel)
                            dest.parentFile?.mkdirs()
                            zip.getInputStream(obb).use { input ->
                                FileOutputStream(dest).use { output -> input.copyTo(output, COPY_BUFFER_SIZE) }
                            }
                        }
                    }

                    _state.value = _state.value.copy(stage = "Staging ${apkEntries.size} APK split(s)…", progress = 0.45f)
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                    sessionId = installer.createSession(params)

                    installer.openSession(sessionId).use { session ->
                        apkEntries.forEachIndexed { index, entry ->
                            val splitName = entry.name.substringAfterLast('/').ifBlank { "split_$index.apk" }
                            val size = entry.size.takeIf { it > 0L } ?: -1L
                            zip.getInputStream(entry).use { input ->
                                session.openWrite(splitName, 0L, size).use { out ->
                                    input.copyTo(out, COPY_BUFFER_SIZE)
                                    session.fsync(out)
                                }
                            }
                            val pct = 0.45f + (0.45f * ((index + 1).toFloat() / apkEntries.size.toFloat()))
                            _state.value = _state.value.copy(
                                stage = "Staged ${index + 1} of ${apkEntries.size}: $splitName",
                                progress = pct,
                            )
                        }

                        _state.value = _state.value.copy(stage = "Waiting for system installer…", progress = 0.95f)
                        val intent = Intent(context, XapkInstallReceiver::class.java).apply {
                            action = XapkInstallReceiver.ACTION_INSTALL_STATUS
                        }
                        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                        val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                        session.commit(pending.intentSender)
                    }
                }
            }.onFailure { err ->
                if (sessionId >= 0) {
                    runCatching { installer.abandonSession(sessionId) }
                }
                _state.value = _state.value.copy(
                    active = false,
                    error = err.message ?: "Could not install split APK bundle.",
                )
            }
        }
    }
}

class XapkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirmIntent != null) {
                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirmIntent) }
            }
        } else {
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            XapkInstaller.onSystemStatus(status, message)
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.cronosmanager.app.ACTION_XAPK_INSTALL_STATUS"
    }
}
