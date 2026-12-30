package com.cronosmanager.app.viewmodel

import com.cronosmanager.app.data.ArchiveFormat
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveConvertPlannerTest {

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cronos-convert-test-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun uniqueConvertOutputNeverCollidesWithExistingArchives() = withTempDir { dir ->
        val first = ArchiveConvertPlanner.uniqueConvertOutput(dir, "Game", ".zip")
        assertEquals("Game.zip", first.name)

        first.writeText("existing-1")
        val second = ArchiveConvertPlanner.uniqueConvertOutput(dir, "Game", ".zip")
        assertEquals("Game_converted.zip", second.name)

        second.writeText("existing-2")
        val third = ArchiveConvertPlanner.uniqueConvertOutput(dir, "Game", ".zip")
        assertEquals("Game_converted_2.zip", third.name)
    }

    @Test
    fun planConversionPreservesOriginalWhenSpaceAllowsAndRefusesUnsafeFuseZipLowSpace() {
        val gb = 1024L * 1024L * 1024L

        val safeZip = ArchiveConvertPlanner.planConversion(
            format = ArchiveFormat.Zip,
            totalUnpackedBytes = 2L * gb,
            archiveBytes = 1L * gb,
            availableBytes = 10L * gb,
            keepFree = 1L * gb,
            zipInPlaceSupported = false,
        )
        assertTrue(safeZip.canProceed)
        assertTrue(safeZip.keepOriginalDuringExtract)
        assertNull(safeZip.refusalReason)

        val unsafeZip = ArchiveConvertPlanner.planConversion(
            format = ArchiveFormat.Zip,
            totalUnpackedBytes = 4L * gb,
            archiveBytes = 3L * gb,
            availableBytes = 3L * gb,
            keepFree = 1L * gb,
            zipInPlaceSupported = false,
        )
        assertFalse(unsafeZip.canProceed)
        assertTrue(unsafeZip.keepOriginalDuringExtract)
        assertNotNull(unsafeZip.refusalReason)

        val lowSpaceRar = ArchiveConvertPlanner.planConversion(
            format = ArchiveFormat.Rar,
            totalUnpackedBytes = 4L * gb,
            archiveBytes = 3L * gb,
            availableBytes = 3L * gb,
            keepFree = 1L * gb,
            zipInPlaceSupported = false,
        )
        assertTrue(lowSpaceRar.canProceed)
        assertFalse(lowSpaceRar.keepOriginalDuringExtract)
    }

    @Test
    fun cleanupAfterConvertFailurePreservesDataAcrossAllThreeFailureStates() = withTempDir { dir ->
        // Case 1: Original preserved -> temp workDir removed cleanly
        val work1 = File(dir, ".cronos-convert-1").apply { mkdirs() }
        File(work1, "partial.bin").writeText("partial")
        val note1 = ArchiveConvertPlanner.cleanupAfterConvertFailure(
            workDir = work1,
            parentDir = dir,
            stem = "MyArchive",
            originalPreserved = true,
            extractionCompleted = false,
        )
        assertNull(note1)
        assertFalse(work1.exists())

        // Case 2: Low-storage failure mid-Step 1 -> non-empty workDir kept in place for HatchZip journal/restore
        val workMid = File(dir, ".cronos-convert-mid").apply { mkdirs() }
        File(workMid, "in_progress.bin").writeText("keep-journal-path")
        val noteMid = ArchiveConvertPlanner.cleanupAfterConvertFailure(
            workDir = workMid,
            parentDir = dir,
            stem = "MyArchive",
            originalPreserved = false,
            extractionCompleted = false,
        )
        assertEquals(".cronos-convert-mid", noteMid)
        assertTrue(workMid.isDirectory)
        assertEquals("keep-journal-path", File(workMid, "in_progress.bin").readText())

        // Case 3: Original consumed in Step 1 & Step 2 failed -> extracted files exposed visibly as MyArchive_recovered
        val work2 = File(dir, ".cronos-convert-2").apply { mkdirs() }
        File(work2, "precious.sav").writeText("do-not-lose")
        val recoveredName = ArchiveConvertPlanner.cleanupAfterConvertFailure(
            workDir = work2,
            parentDir = dir,
            stem = "MyArchive",
            originalPreserved = false,
            extractionCompleted = true,
        )
        assertEquals("MyArchive_recovered", recoveredName)
        assertFalse(work2.exists())
        assertEquals("do-not-lose", File(dir, "MyArchive_recovered/precious.sav").readText())
    }
}
