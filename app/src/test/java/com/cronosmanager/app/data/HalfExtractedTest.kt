package com.cronosmanager.app.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HalfExtractedTest {

    @Test
    fun detectsJournalsInKnownPathsAndNestedSubfolders() {
        val root = Files.createTempDirectory("cronos-half-test-").toFile()
        try {
            val topArchive = File(root, "root_game.7z").apply { writeText("7z") }
            val topJournal = File(root, "root_game.7z.hatchzip").apply {
                writeText("j1")
                setLastModified(1_000_000L)
            }

            val nestedDir = File(root, "Download/Games").apply { mkdirs() }
            val nestedArchive = File(nestedDir, "witcher.zip").apply { writeText("pk") }
            val nestedJournal = File(nestedDir, "witcher.zip.hatchzip-journal").apply {
                writeText("j2")
                setLastModified(2_000_000L)
            }

            // Orphaned journal without matching archive must be ignored
            File(nestedDir, "deleted.rar.hatchzip").writeText("orphan")

            // Hidden folder and Android folder should be skipped during recursive scan
            val hiddenDir = File(root, "Download/.hidden").apply { mkdirs() }
            File(hiddenDir, "secret.zip").writeText("pk")
            File(hiddenDir, "secret.zip.hatchzip").writeText("j3")

            val results = HalfExtracted.scanDirectories(
                knownPaths = listOf(topArchive.absolutePath),
                shallowDirs = listOf(root),
                deepDirs = listOf(File(root, "Download")),
                maxDepth = 2,
            )

            assertEquals(2, results.size)
            // Newest modified journal should appear first
            assertEquals(nestedArchive.absolutePath, results[0].archivePath)
            assertEquals(nestedJournal.absolutePath, results[0].journalPath)
            assertEquals(topArchive.absolutePath, results[1].archivePath)
            assertEquals(topJournal.absolutePath, results[1].journalPath)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun deduplicatesArchiveFoundViaBothKnownPathsAndDirectoryScan() {
        val root = Files.createTempDirectory("cronos-half-dedup-").toFile()
        try {
            val archive = File(root, "pack.7z").apply { writeText("7z") }
            File(root, "pack.7z.hatchzip").writeText("journal")

            val results = HalfExtracted.scanDirectories(
                knownPaths = listOf(archive.absolutePath),
                shallowDirs = listOf(root),
                deepDirs = listOf(root),
            )

            assertEquals(1, results.size)
            assertEquals("pack.7z", results[0].archiveName)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun ignoresBlankKnownPathsAndMissingDirectories() {
        val results = HalfExtracted.scanDirectories(
            knownPaths = listOf("", "   ", "/nonexistent/archive.zip"),
            shallowDirs = listOf(File("/nonexistent/dir")),
            deepDirs = listOf(File("/nonexistent/deep")),
        )
        assertTrue(results.isEmpty())
    }
}
