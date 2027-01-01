package com.cronosmanager.app.media

import android.content.Context
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class MusicSongItem(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val folderName: String,
    val durationMs: Long,
)

data class MusicGroupItem(
    val name: String,
    val subtitle: String,
    val songs: List<MusicSongItem>,
)

data class MusicLibrarySnapshot(
    val songs: List<MusicSongItem>,
    val folders: List<MusicGroupItem>,
    val albums: List<MusicGroupItem>,
    val artists: List<MusicGroupItem>,
    val recentlyPlayed: List<HistoryEntry>,
)

/**
 * Zero-bloat MediaStore audio library indexer + safe atomic MP3 ID3v2.3 tag editor.
 */
object MusicLibraryRepository {

    fun loadLibrary(context: Context): MusicLibrarySnapshot {
        val songs = mutableListOf<MusicSongItem>()
        val projection = arrayOf(
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val colData = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val colTitle = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val colArtist = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val colAlbum = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val colDur = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                while (cursor.moveToNext()) {
                    val path = if (colData >= 0) cursor.getString(colData).orEmpty() else ""
                    if (path.isBlank()) continue
                    val file = File(path)
                    if (!file.exists()) continue
                    val title = (if (colTitle >= 0) cursor.getString(colTitle) else null)
                        ?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
                    val artist = (if (colArtist >= 0) cursor.getString(colArtist) else null)
                        ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist"
                    val album = (if (colAlbum >= 0) cursor.getString(colAlbum) else null)
                        ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Album"
                    val dur = if (colDur >= 0) cursor.getLong(colDur).coerceAtLeast(0L) else 0L
                    val folder = file.parentFile?.name ?: "Storage"
                    songs.add(MusicSongItem(path, title, artist, album, folder, dur))
                }
            }
        }

        val folders = songs.groupBy { it.folderName }
            .entries.sortedBy { it.key.lowercase() }
            .map { (name, list) -> MusicGroupItem(name, "${list.size} track(s)", list) }

        val albums = songs.groupBy { it.album }
            .entries.sortedBy { it.key.lowercase() }
            .map { (name, list) -> MusicGroupItem(name, list.firstOrNull()?.artist ?: "", list) }

        val artists = songs.groupBy { it.artist }
            .entries.sortedBy { it.key.lowercase() }
            .map { (name, list) -> MusicGroupItem(name, "${list.size} track(s)", list) }

        val recent = PlaybackStore.readHistory(context).recentlyPlayed.filter { !it.isVideo && File(it.path).exists() }

        return MusicLibrarySnapshot(
            songs = songs,
            folders = folders,
            albums = albums,
            artists = artists,
            recentlyPlayed = recent,
        )
    }

    /**
     * Safe atomic MP3 ID3v2.3 tag updater: writes to a temporary sibling file first,
     * preserves all audio frames verbatim, and atomically replaces the target.
     * Returns null on success or an error reason string on failure.
     */
    fun saveMp3Tags(file: File, title: String, artist: String, album: String): String? {
        if (!file.exists() || !file.isFile) return "File not found."
        if (!file.extension.equals("mp3", ignoreCase = true)) {
            return "Safe tag editing is currently supported for MP3 files only."
        }
        val parent = file.parentFile ?: return "Cannot access parent directory."
        val tmp = File(parent, ".${file.name}.cronos_tag.tmp")
        return try {
            val existingSkip = detectId3v2Size(file)
            val id3Bytes = buildId3v23Tag(title.trim(), artist.trim(), album.trim())

            FileOutputStream(tmp).use { out ->
                out.write(id3Bytes)
                FileInputStream(file).use { input ->
                    if (existingSkip > 0L) {
                        var skipped = 0L
                        while (skipped < existingSkip) {
                            val s = input.skip(existingSkip - skipped)
                            if (s <= 0L) break
                            skipped += s
                        }
                    }
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                out.fd.sync()
            }
            if (tmp.length() <= id3Bytes.size) {
                tmp.delete()
                return "Aborted: output file verification failed."
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            ArtworkCache.invalidate(file.absolutePath)
            null
        } catch (t: Throwable) {
            tmp.delete()
            t.message ?: "Failed to write MP3 tags."
        }
    }

    private fun detectId3v2Size(file: File): Long {
        val header = ByteArray(10)
        FileInputStream(file).use { input ->
            if (input.read(header) < 10) return 0L
        }
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return 0L
        }
        val syncSafe = ((header[6].toInt() and 0x7F) shl 21) or
            ((header[7].toInt() and 0x7F) shl 14) or
            ((header[8].toInt() and 0x7F) shl 7) or
            (header[9].toInt() and 0x7F)
        return 10L + syncSafe.toLong()
    }

    private fun buildId3v23Tag(title: String, artist: String, album: String): ByteArray {
        val body = ByteArrayOutputStream()
        fun writeTextFrame(id: String, value: String) {
            if (value.isBlank()) return
            val utf16 = value.toByteArray(Charsets.UTF_16)
            val payloadSize = 1 + utf16.size
            body.write(id.toByteArray(Charsets.US_ASCII))
            body.write((payloadSize ushr 24) and 0xFF)
            body.write((payloadSize ushr 16) and 0xFF)
            body.write((payloadSize ushr 8) and 0xFF)
            body.write(payloadSize and 0xFF)
            body.write(0)
            body.write(0)
            body.write(1) // UTF-16 with BOM
            body.write(utf16)
        }
        writeTextFrame("TIT2", title)
        writeTextFrame("TPE1", artist)
        writeTextFrame("TALB", album)
        val payload = body.toByteArray()
        val size = payload.size
        val out = ByteArrayOutputStream(10 + size)
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
        out.write((size ushr 21) and 0x7F)
        out.write((size ushr 14) and 0x7F)
        out.write((size ushr 7) and 0x7F)
        out.write(size and 0x7F)
        out.write(payload)
        return out.toByteArray()
    }
}
