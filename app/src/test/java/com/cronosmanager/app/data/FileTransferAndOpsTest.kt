package com.cronosmanager.app.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTransferAndOpsTest {
    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cronos-fileops-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun copiesFolderPreservesMtimeAndMovesInstantly() = withTempDir { root ->
        val srcFolder = File(root, "GameData").apply { mkdirs() }
        val payload = File(srcFolder, "save.bin").apply {
            writeBytes(ByteArray(256 * 1024) { (it and 0xFF).toByte() })
            setLastModified(1_700_000_000_000L)
        }
        val copyDest = File(root, "Backup").apply { mkdirs() }
        val moveDest = File(root, "Moved").apply { mkdirs() }

        val copyResult = FileTransfer.run(
            kind = TransferKind.Copy,
            paths = listOf(srcFolder.absolutePath),
            destDir = copyDest,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(copyResult.isSuccess)
        assertEquals(1, copyResult.getOrNull())
        val copiedFile = File(copyDest, "GameData/save.bin")
        assertTrue(copiedFile.isFile)
        assertEquals(payload.length(), copiedFile.length())
        assertEquals(payload.lastModified() / 1000L, copiedFile.lastModified() / 1000L)

        val moveResult = FileTransfer.run(
            kind = TransferKind.Move,
            paths = listOf(srcFolder.absolutePath),
            destDir = moveDest,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(moveResult.isSuccess)
        assertEquals(1, moveResult.getOrNull())
        assertFalse(srcFolder.exists())
        assertTrue(File(moveDest, "GameData/save.bin").isFile)

        val delResult = FileTransfer.run(
            kind = TransferKind.Delete,
            paths = listOf(File(moveDest, "GameData").absolutePath),
            destDir = null,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(delResult.isSuccess)
        assertFalse(File(moveDest, "GameData").exists())
    }

    @Test
    fun renamesCaseOnlyAndBlocksRealConflicts() = withTempDir { root ->
        val doc = File(root, "readme.txt").apply { writeText("hello") }
        val renamed = FileOperations.rename(doc, "README.txt")
        assertTrue(renamed.isSuccess)
        assertEquals("README.txt", renamed.getOrThrow().name)
        assertTrue(File(root, "README.txt").isFile)

        val other = File(root, "notes.txt").apply { writeText("keep") }
        val conflict = FileOperations.rename(other, "README.txt")
        assertTrue(conflict.isFailure)
        assertEquals("hello", File(root, "README.txt").readText())
        assertEquals("keep", other.readText())
    }

    @Test
    fun batchRenamePreviewHandlesShiftedSequencesAndCaseCollisions() = withTempDir { root ->
        val f2 = File(root, "shot_02.png").apply { writeText("2") }
        val f3 = File(root, "shot_03.png").apply { writeText("3") }
        val extSibling = File(root, "FINAL_01.PNG").apply { writeText("ext") }

        // Shifting shot_02, shot_03 -> shot_01, shot_02 must have ZERO false collisions
        val shifted = buildRenamePreview(
            files = listOf(f2, f3),
            prefix = "",
            suffix = "",
            startIndex = 1,
            findText = "_02",
            replaceText = "",
            keepExtension = true,
            siblingNames = setOf(f2.name, f3.name, extSibling.name),
            isFileMap = mapOf(f2.absolutePath to true, f3.absolutePath to true),
        )
        assertEquals("shot_01.png", shifted[0].targetName)
        assertFalse(shifted[0].collision)
        assertFalse(shifted[1].collision)

        // Colliding case-insensitively with an external sibling (FINAL_01.PNG) MUST flag collision
        val collided = buildRenamePreview(
            files = listOf(f2),
            prefix = "final",
            suffix = "",
            startIndex = 1,
            findText = "shot_02",
            replaceText = "",
            keepExtension = true,
            siblingNames = setOf(f2.name, extSibling.name),
            isFileMap = mapOf(f2.absolutePath to true),
        )
        assertEquals("final_01.png", collided[0].targetName)
        assertTrue(collided[0].collision)
    }
}
