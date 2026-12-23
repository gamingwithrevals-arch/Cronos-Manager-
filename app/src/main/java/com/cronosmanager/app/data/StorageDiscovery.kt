package com.cronosmanager.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

data class BookmarkEntry(
    val path: String,
    val label: String,
    val isSaf: Boolean = false,
    val isDirectory: Boolean = true,
)

/** Persistent universal bookmarks for local folders, SAF app storage paths, and favorite files. */
object BookmarkStore {
    private const val PREFS = "cronoszip.bookmarks"
    private const val KEY = "items"

    fun list(context: Context): List<BookmarkEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val path = o.optString("path").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = o.optString("label").ifBlank { path.substringAfterLast('/').ifBlank { "Folder" } }
                BookmarkEntry(
                    path = path,
                    label = label,
                    isSaf = o.optBoolean("isSaf", path.startsWith("content://")),
                    isDirectory = o.optBoolean("isDir", true),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun isBookmarked(context: Context, path: String): Boolean =
        list(context).any { it.path == path }

    fun toggle(context: Context, entry: BookmarkEntry): Boolean {
        val current = list(context)
        val exists = current.any { it.path == entry.path }
        val next = if (exists) current.filterNot { it.path == entry.path } else current + entry
        save(context, next)
        return !exists
    }

    fun remove(context: Context, path: String) {
        save(context, list(context).filterNot { it.path == path })
    }

    private fun save(context: Context, items: List<BookmarkEntry>) {
        val arr = JSONArray()
        items.forEach { b ->
            arr.put(
                JSONObject()
                    .put("path", b.path)
                    .put("label", b.label)
                    .put("isSaf", b.isSaf)
                    .put("isDir", b.isDirectory),
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}

data class DiscoveredAppStorage(
    val packageName: String,
    val authority: String,
    val label: String,
    val icon: Drawable?,
    val alreadyMounted: Boolean,
)

/** Auto-discovers installed apps exposing SAF DocumentsProvider storage (emulators, Termux, etc.). */
object AppStorageDiscovery {
    private val SYSTEM_AUTHORITIES = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
        "com.android.providers.media.documents",
        "com.android.mtp.documents",
        "com.android.shell.documents",
        "com.google.android.apps.docs.storage",
        "com.google.android.apps.docs.storage.legacy",
    )

    fun discover(context: Context, mountedUris: List<Uri>): List<DiscoveredAppStorage> {
        val pm = context.packageManager
        val mountedAuthorities = mountedUris.mapNotNull { it.authority }.toSet()
        val intent = Intent("android.content.action.DOCUMENTS_PROVIDER")
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentContentProviders(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentContentProviders(intent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = HashSet<String>()
        val out = ArrayList<DiscoveredAppStorage>()
        for (info in resolved) {
            val pi = info.providerInfo ?: continue
            val auth = pi.authority?.takeIf { it.isNotBlank() } ?: continue
            if (auth in SYSTEM_AUTHORITIES || pi.packageName == context.packageName || !pi.exported) continue
            if (!seen.add(auth)) continue
            val appLabel = runCatching {
                pi.applicationInfo?.let { pm.getApplicationLabel(it).toString() }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: pi.packageName
            val icon = runCatching { pi.loadIcon(pm) }.getOrNull()
            out.add(
                DiscoveredAppStorage(
                    packageName = pi.packageName,
                    authority = auth,
                    label = appLabel,
                    icon = icon,
                    alreadyMounted = auth in mountedAuthorities,
                ),
            )
        }
        return out.sortedWith(compareBy<DiscoveredAppStorage>({ it.alreadyMounted }, { it.label.lowercase() }))
    }
}

data class ExternalVolumeInfo(
    val id: String,
    val label: String,
    val path: String,
    val isUsb: Boolean,
    val totalBytes: Long,
    val freeBytes: Long,
)

/** Live detector for removable SD cards and USB OTG drives mounted under /storage. */
object VolumeMonitor {
    fun listRemovableVolumes(context: Context): List<ExternalVolumeInfo> {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return emptyList()
        val internalPath = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrDefault("/storage/emulated/0")
        val out = ArrayList<ExternalVolumeInfo>()
        for (vol in sm.storageVolumes) {
            if (vol.isPrimary || !vol.isRemovable) continue
            if (vol.state != Environment.MEDIA_MOUNTED && vol.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
            val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                vol.directory
            } else {
                vol.uuid?.let { File("/storage/$it") }
            } ?: continue
            if (!dir.isDirectory || !dir.canRead()) continue
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (canonical == internalPath) continue
            val label = runCatching { vol.getDescription(context) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: dir.name
            val lower = label.lowercase()
            val isUsb = lower.contains("usb") || lower.contains("otg") || lower.contains("drive")
            val (total, free) = runCatching {
                val stat = StatFs(dir.absolutePath)
                stat.totalBytes to stat.availableBytes
            }.getOrDefault(0L to 0L)
            out.add(
                ExternalVolumeInfo(
                    id = vol.uuid ?: canonical,
                    label = label,
                    path = dir.absolutePath,
                    isUsb = isUsb,
                    totalBytes = total,
                    freeBytes = free,
                ),
            )
        }
        return out
    }

    fun registerMediaReceiver(context: Context, onChanged: () -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                onChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        }
        return { runCatching { context.unregisterReceiver(receiver) } }
    }
}
