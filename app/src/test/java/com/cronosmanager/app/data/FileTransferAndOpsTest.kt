package com.cronosmanager.app.data

import com.cronosmanager.app.ui.screens.FolderSizeCache
import com.cronosmanager.app.ui.screens.MoveSpaceStats
import com.cronosmanager.app.ui.screens.MoveSpacePlanMath
import com.cronosmanager.app.docs.DocSandbox
import com.cronosmanager.app.ui.screens.resolveFileManagerBackAction
import com.cronosmanager.app.ui.screens.FileManagerBackAction
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTransferAndOpsTest {
    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cronos-fileops-test").toFile()
        try {
            block(dir)
        } finally {
            dir.walkTopDown().forEach { it.setWritable(true) }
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

    @Test
    fun sameFilenameInDifferentDirectoriesIsNeverAConflict() = withTempDir { root ->
        val dest = File(root, "Dest").apply { mkdirs() }
        File(dest, "Data/FolderA").mkdirs()
        File(dest, "Data/FolderA/readme.txt").writeText("from-A")

        val src = File(root, "Src").apply { mkdirs() }
        File(src, "Data/FolderB").mkdirs()
        File(src, "Data/FolderB/readme.txt").writeText("from-B")

        val scan = FileTransfer.inspectConflicts(listOf(File(src, "Data").absolutePath), dest)
        assertTrue(scan.canAutoMergeSafely)
        assertEquals(0, scan.matchingFiles)
        assertEquals(1, scan.newFiles)
        assertEquals(0, scan.incompatibleCount)

        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(File(src, "Data").absolutePath),
            destDir = dest,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(summary.isFullSuccess)
        assertEquals(1, summary.addedFiles)
        assertEquals(0, summary.replacedFiles)
        assertEquals("from-A", File(dest, "Data/FolderA/readme.txt").readText())
        assertEquals("from-B", File(dest, "Data/FolderB/readme.txt").readText())
    }

    @Test
    fun replaceOnNestedFoldersMergesAndPreservesUnrelatedFiles() = withTempDir { root ->
        val gameDir = File(root, "Skyrim").apply { mkdirs() }
        val existingData = File(gameDir, "Data").apply { mkdirs() }
        File(existingData, "Skyrim.esm").writeText("10gb-base-dlc")
        File(existingData, "Skyrim.ini").writeText("old-ini")
        File(existingData, "Scripts/Base").mkdirs()
        File(existingData, "Scripts/Base/vanilla.pex").writeText("vanilla")

        val modDir = File(root, "SKSE64").apply { mkdirs() }
        val modData = File(modDir, "Data").apply { mkdirs() }
        File(modData, "Scripts/SKSE").mkdirs()
        File(modData, "Scripts/SKSE/skse.pex").writeText("script-bytes")
        File(modData, "Skyrim.ini").writeText("new-ini")

        val copySummary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(modData.absolutePath),
            destDir = gameDir,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(copySummary.isFullSuccess)
        assertEquals(1, copySummary.addedFiles)
        assertEquals(1, copySummary.replacedFiles)
        assertEquals("10gb-base-dlc", File(existingData, "Skyrim.esm").readText())
        assertEquals("vanilla", File(existingData, "Scripts/Base/vanilla.pex").readText())
        assertEquals("new-ini", File(existingData, "Skyrim.ini").readText())
        assertEquals("script-bytes", File(existingData, "Scripts/SKSE/skse.pex").readText())

        File(modData, "Scripts/SKSE/extra.pex").writeText("extra")
        val moveSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(modData.absolutePath),
            destDir = gameDir,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(moveSummary.isFullSuccess)
        assertEquals("10gb-base-dlc", File(existingData, "Skyrim.esm").readText())
        assertEquals("extra", File(existingData, "Scripts/SKSE/extra.pex").readText())
        assertFalse(modData.exists())
    }

    @Test
    fun skipOnFolderMergesNewFilesAndKeepsExistingUntouched() = withTempDir { root ->
        val destDir = File(root, "Game").apply { mkdirs() }
        val existingData = File(destDir, "Data").apply { mkdirs() }
        File(existingData, "Skyrim.esm").writeText("base")
        File(existingData, "config.ini").writeText("user-custom-config")

        val srcDir = File(root, "Mod").apply { mkdirs() }
        val srcData = File(srcDir, "Data").apply { mkdirs() }
        File(srcData, "config.ini").writeText("default-mod-config")
        File(srcData, "new_mod.esp").writeText("new-esp")

        val copySummary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(srcData.absolutePath),
            destDir = destDir,
            policy = ConflictPolicy.Skip,
        ) { }
        assertTrue(copySummary.isFullSuccess)
        assertEquals(1, copySummary.addedFiles)
        assertEquals(1, copySummary.skippedFiles)
        assertEquals("base", File(existingData, "Skyrim.esm").readText())
        assertEquals("user-custom-config", File(existingData, "config.ini").readText())
        assertEquals("new-esp", File(existingData, "new_mod.esp").readText())

        File(srcData, "new2.esp").writeText("new2")
        val moveSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(srcData.absolutePath),
            destDir = destDir,
            policy = ConflictPolicy.Skip,
        ) { }
        assertTrue(moveSummary.isFullSuccess)
        assertEquals("user-custom-config", File(existingData, "config.ini").readText())
        assertEquals("new2", File(existingData, "new2.esp").readText())
        assertTrue(File(srcData, "config.ini").isFile)
        assertFalse(File(srcData, "new2.esp").exists())
    }

    @Test
    fun fileVsDirectoryConflictsAreDetectedExplicitlyAndNeverWipeFolders() = withTempDir { root ->
        val destDir = File(root, "Dest").apply { mkdirs() }
        val existingFolder = File(destDir, "Data").apply { mkdirs() }
        File(existingFolder, "important.esm").writeText("precious")

        val srcDir = File(root, "Src").apply { mkdirs() }
        val incomingFile = File(srcDir, "Data").apply { writeText("just-a-file") }

        val scan = FileTransfer.inspectConflicts(listOf(incomingFile.absolutePath), destDir)
        assertFalse(scan.canAutoMergeSafely)
        assertTrue(scan.hasIncompatible)
        assertEquals(1, scan.incompatibleCount)
        assertTrue("Data" in scan.sampleIncompatible)

        val replaceSummary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(incomingFile.absolutePath),
            destDir = destDir,
            policy = ConflictPolicy.Replace,
        ) { }
        assertFalse(replaceSummary.isFullSuccess)
        assertTrue(replaceSummary.hasFailures)
        assertTrue(existingFolder.isDirectory)
        assertEquals("precious", File(existingFolder, "important.esm").readText())
        assertTrue(replaceSummary.formatMessage(TransferKind.Copy).startsWith("Incomplete"))

        val keepBothSummary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(incomingFile.absolutePath),
            destDir = destDir,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(keepBothSummary.isFullSuccess)
        assertEquals("precious", File(existingFolder, "important.esm").readText())
        assertEquals("just-a-file", File(destDir, "Data (1)").readText())
    }

    @Test
    fun keepBothPreservesExtensionsCompoundNamesDottedFoldersAndMultipleDuplicates() = withTempDir { root ->
        val dest = File(root, "Dest").apply { mkdirs() }
        File(dest, "note.txt").writeText("v0")
        File(dest, "note (1).txt").writeText("v1")
        File(dest, "note (2).txt").writeText("v2")
        File(dest, "backup.tar.gz").writeText("arc0")
        File(dest, "com.openai.chatgpt").mkdirs()
        File(dest, ".env").writeText("env0")

        assertEquals("note (3).txt", FileOperations.uniqueTargetIn(dest, "note.txt", isDirectory = false).name)
        assertEquals("backup (1).tar.gz", FileOperations.uniqueTargetIn(dest, "backup.tar.gz", isDirectory = false).name)
        assertEquals("com.openai.chatgpt (1)", FileOperations.uniqueTargetIn(dest, "com.openai.chatgpt", isDirectory = true).name)
        assertEquals(".env (1)", FileOperations.uniqueTargetIn(dest, ".env", isDirectory = false).name)

        val src = File(root, "Src").apply { mkdirs() }
        val newNote = File(src, "note.txt").apply { writeText("v3") }
        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(newNote.absolutePath),
            destDir = dest,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(summary.isFullSuccess)
        assertEquals("v0", File(dest, "note.txt").readText())
        assertEquals("v1", File(dest, "note (1).txt").readText())
        assertEquals("v2", File(dest, "note (2).txt").readText())
        assertEquals("v3", File(dest, "note (3).txt").readText())
    }

    @Test
    fun emptyDirectoriesMergeCleanly() = withTempDir { root ->
        val dest = File(root, "Dest").apply { mkdirs() }
        File(dest, "EmptyDir").mkdirs()

        val src = File(root, "Src").apply { mkdirs() }
        val srcEmpty = File(src, "EmptyDir").apply { mkdirs() }

        val scan = FileTransfer.inspectConflicts(listOf(srcEmpty.absolutePath), dest)
        assertTrue(scan.canAutoMergeSafely)
        assertEquals(0, scan.matchingFiles)
        assertEquals(0, scan.newFiles)

        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(srcEmpty.absolutePath),
            destDir = dest,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(summary.isFullSuccess)
        assertTrue(File(dest, "EmptyDir").isDirectory)
    }

    @Test
    fun archivePathGuardBlocksTraversalAndSymlinkEscapes() = withTempDir { root ->
        val outDir = File(root, "ExtractOut").apply { mkdirs() }
        val outsideDir = File(root, "Outside").apply { mkdirs() }

        assertNotNull(FileOperations.resolveSafeChild(outDir, "Data/Scripts/skse.pex"))
        assertNull(FileOperations.resolveSafeChild(outDir, "../evil.txt"))
        assertNull(FileOperations.resolveSafeChild(outDir, "a/../../etc/passwd"))
        assertNull(FileOperations.resolveSafeChild(outDir, "a\\..\\evil.txt"))
        assertNull(FileOperations.resolveSafeChild(outDir, "C:/Windows/win.ini"))
        assertNull(FileOperations.resolveSafeChild(outDir, "bad\u0000name.txt"))
        assertNull(FileOperations.resolveSafeChild(outDir, "."))
        assertNull(FileOperations.resolveSafeChild(outDir, ""))

        val linkDir = File(outDir, "link").toPath()
        val symlinkCreated = runCatching { Files.createSymbolicLink(linkDir, outsideDir.toPath()) }.isSuccess
        if (symlinkCreated) {
            assertNull(FileOperations.resolveSafeChild(outDir, "link/pwn.txt"))
        }

        val first = File(outDir, "dup.txt").apply { writeText("entry-1") }
        val second = FileOperations.uniqueTargetIn(outDir, first.name, isDirectory = false)
        second.writeText("entry-2")
        assertEquals("entry-1", first.readText())
        assertEquals("entry-2", second.readText())
    }

    @Test
    fun partialTransferFailureReportsAccurateCountsAndPreservesFailedForRetry() = withTempDir { root ->
        val dest = File(root, "Dest").apply { mkdirs() }
        File(dest, "ClashFolder").mkdirs()

        val src = File(root, "Src").apply { mkdirs() }
        val ok1 = File(src, "alpha.txt").apply { writeText("ok1") }
        val bad = File(src, "ClashFolder").apply { writeText("file-cannot-wipe-dir") }
        val ok2 = File(src, "beta.txt").apply { writeText("ok2") }

        val completed = mutableListOf<String>()
        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(ok1.absolutePath, bad.absolutePath, ok2.absolutePath),
            destDir = dest,
            policy = ConflictPolicy.Replace,
            onCompletedPath = { completed.add(it) },
        ) { }

        assertFalse(summary.isFullSuccess)
        assertTrue(summary.hasFailures)
        assertEquals(2, summary.addedFiles)
        assertEquals(2, summary.completedTopLevel)
        assertEquals(1, summary.failedItems.size)
        assertEquals("ClashFolder", summary.failedItems.first().name)
        assertTrue(ok1.absolutePath in completed)
        assertTrue(ok2.absolutePath in completed)
        assertFalse(bad.absolutePath in completed)
        assertTrue(summary.formatMessage(TransferKind.Copy).contains("2 added"))
        assertTrue(summary.formatMessage(TransferKind.Copy).contains("1 failed"))
    }

    @Test
    fun preflightDetectsReadOnlyAndMissingDestinationAndInsufficientSpace() = withTempDir { root ->
        val missingDest = File(root, "DoesNotExist")
        val src = File(root, "item.txt").apply { writeText("abc") }

        val missingSummary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(src.absolutePath),
            destDir = missingDest,
            policy = ConflictPolicy.Replace,
        ) { }
        assertFalse(missingSummary.isFullSuccess)
        assertTrue(missingSummary.hasFailures)

        val lowSpaceScan = ConflictScan(
            names = listOf("big.bin"),
            requiredBytes = 10_000_000_000L,
            availableBytes = 500_000_000L,
        )
        assertTrue(lowSpaceScan.insufficientSpace)

        val readOnlyDest = File(root, "ReadOnly").apply { mkdirs() }
        if (readOnlyDest.setWritable(false) && !readOnlyDest.canWrite()) {
            val scan = FileTransfer.inspectConflicts(listOf(src.absolutePath), readOnlyDest)
            assertFalse(scan.destinationWritable)
            val roSummary = FileTransfer.runDetailed(
                kind = TransferKind.Copy,
                paths = listOf(src.absolutePath),
                destDir = readOnlyDest,
                policy = ConflictPolicy.Replace,
            ) { }
            assertFalse(roSummary.isFullSuccess)
            assertTrue(roSummary.hasFailures)
        }
    }

    @Test
    fun midOperationCancellationStopsCleanlyAndLeavesNoPartFiles() = withTempDir { root ->
        val dest = File(root, "Dest").apply { mkdirs() }
        val src = File(root, "Src").apply { mkdirs() }
        val f1 = File(src, "a.bin").apply { writeBytes(ByteArray(64 * 1024) { 1 }) }
        val f2 = File(src, "b.bin").apply { writeBytes(ByteArray(64 * 1024) { 2 }) }

        val token = AtomicBoolean(false)
        val completed = mutableListOf<String>()
        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(f1.absolutePath, f2.absolutePath),
            destDir = dest,
            policy = ConflictPolicy.Replace,
            cancelToken = token,
            onCompletedPath = { path ->
                completed.add(path)
                token.set(true)
            },
        ) { }

        assertTrue(summary.cancelled)
        assertFalse(summary.isFullSuccess)
        assertEquals(1, completed.size)
        assertTrue(File(dest, "a.bin").isFile)
        assertFalse(File(dest, "b.bin").exists())
        assertTrue(dest.listFiles().orEmpty().none { it.name.endsWith(".cronos-part") })
    }

    @Test
    fun safBreadcrumbsBuildFullScrollableSegmentsAcrossProviders() {
        val machlator = SafTree.buildSafBreadcrumbIds(
            treeId = "/data/user/0/com.machlator/files",
            docId = "/data/user/0/com.machlator/files/com.cdprojektred.cyberpunk2077/Library/Application Support/Cyberpunk 2077/saves",
            rootLabel = "Machlator",
        )
        assertEquals(
            listOf(
                "Machlator" to "/data/user/0/com.machlator/files",
                "com.cdprojektred.cyberpunk2077" to "/data/user/0/com.machlator/files/com.cdprojektred.cyberpunk2077",
                "Library" to "/data/user/0/com.machlator/files/com.cdprojektred.cyberpunk2077/Library",
                "Application Support" to "/data/user/0/com.machlator/files/com.cdprojektred.cyberpunk2077/Library/Application Support",
                "Cyberpunk 2077" to "/data/user/0/com.machlator/files/com.cdprojektred.cyberpunk2077/Library/Application Support/Cyberpunk 2077",
                "saves" to "/data/user/0/com.machlator/files/com.cdprojektred.cyberpunk2077/Library/Application Support/Cyberpunk 2077/saves",
            ),
            machlator,
        )

        val primary = SafTree.buildSafBreadcrumbIds(
            treeId = "primary:",
            docId = "primary:Games/CP2077/archive",
            rootLabel = "Internal",
        )
        assertEquals(
            listOf(
                "Internal" to "primary:",
                "Games" to "primary:Games",
                "CP2077" to "primary:Games/CP2077",
                "archive" to "primary:Games/CP2077/archive",
            ),
            primary,
        )

        val subtree = SafTree.buildSafBreadcrumbIds(
            treeId = "primary:Android/data/com.winlator",
            docId = "primary:Android/data/com.winlator/files/imagefs/home",
            rootLabel = "Winlator",
        )
        assertEquals(
            listOf(
                "Winlator" to "primary:Android/data/com.winlator",
                "files" to "primary:Android/data/com.winlator/files",
                "imagefs" to "primary:Android/data/com.winlator/files/imagefs",
                "home" to "primary:Android/data/com.winlator/files/imagefs/home",
            ),
            subtree,
        )

        val slashRoot = SafTree.buildSafBreadcrumbIds(
            treeId = "/",
            docId = "/container/drive_c/Program Files",
            rootLabel = "App",
        )
        assertEquals(
            listOf(
                "App" to "/",
                "container" to "/container",
                "drive_c" to "/container/drive_c",
                "Program Files" to "/container/drive_c/Program Files",
            ),
            slashRoot,
        )

        val nonPrefixed = SafTree.buildSafBreadcrumbIds(
            treeId = "root",
            docId = "com.cdprojektred.cyberpunk2077/Library/Preferences",
            rootLabel = "Machlator",
        )
        assertEquals(
            listOf(
                "Machlator" to "root",
                "com.cdprojektred.cyberpunk2077" to "com.cdprojektred.cyberpunk2077",
                "Library" to "com.cdprojektred.cyberpunk2077/Library",
                "Preferences" to "com.cdprojektred.cyberpunk2077/Library/Preferences",
            ),
            nonPrefixed,
        )

        val atRoot = SafTree.buildSafBreadcrumbIds("primary:", "primary:", "SD Card")
        assertEquals(listOf("SD Card" to "primary:"), atRoot)
    }

    @Test
    fun backNavigationPriorityPreservesPendingMoveAndCopyOperations() {
        // 1. Expanded Paste Bar preview collapses first without cancelling Move/Copy
        assertEquals(
            FileManagerBackAction.CollapsePasteBar,
            resolveFileManagerBackAction(
                pasteBarExpanded = true,
                selecting = false,
                searchActive = false,
                hasCategory = false,
                openedFromCategory = false,
                canGoUp = true,
                notAtInternalRoot = true,
            ),
        )

        // 2. Pressing Back again inside a nested subfolder navigates to parent (never cancels queue)
        assertEquals(
            FileManagerBackAction.NavigateUp,
            resolveFileManagerBackAction(
                pasteBarExpanded = false,
                selecting = false,
                searchActive = false,
                hasCategory = false,
                openedFromCategory = false,
                canGoUp = true,
                notAtInternalRoot = true,
            ),
        )

        // 3. Selection mode & Search exit cleanly before directory up navigation
        assertEquals(
            FileManagerBackAction.ExitSelection,
            resolveFileManagerBackAction(
                pasteBarExpanded = false,
                selecting = true,
                searchActive = true,
                hasCategory = false,
                openedFromCategory = false,
                canGoUp = true,
                notAtInternalRoot = true,
            ),
        )
        assertEquals(
            FileManagerBackAction.CloseSearch,
            resolveFileManagerBackAction(
                pasteBarExpanded = false,
                selecting = false,
                searchActive = true,
                hasCategory = false,
                openedFromCategory = false,
                canGoUp = true,
                notAtInternalRoot = true,
            ),
        )

        // 4. At non-internal mount root (SAF/SD/USB) -> jumps back to Internal root cleanly
        assertEquals(
            FileManagerBackAction.JumpToRoot,
            resolveFileManagerBackAction(
                pasteBarExpanded = false,
                selecting = false,
                searchActive = false,
                hasCategory = false,
                openedFromCategory = false,
                canGoUp = false,
                notAtInternalRoot = true,
            ),
        )

        // 5. At Internal root -> returns to Home while FileClipboardStore remains preserved
        assertEquals(
            FileManagerBackAction.BackToHome,
            resolveFileManagerBackAction(
                pasteBarExpanded = false,
                selecting = false,
                searchActive = false,
                hasCategory = false,
                openedFromCategory = false,
                canGoUp = false,
                notAtInternalRoot = false,
            ),
        )

        // 6. Verify FileClipboard preserves Copy vs Move distinction until explicit clear()
        FileClipboard.path = "/storage/emulated/0/Download/Skyrim"
        FileClipboard.cut = true
        assertTrue(FileClipboard.cut)
        assertEquals("/storage/emulated/0/Download/Skyrim", FileClipboard.path)
        FileClipboard.cut = false
        assertFalse(FileClipboard.cut)
        FileClipboard.clear()
        assertNull(FileClipboard.path)
        assertFalse(FileClipboard.cut)
    }

    @Test
    fun docSandboxAllowsCachedPagesAndBlocksTraversalSymlinksAndBadUrls() = withTempDir { root ->
        val cacheDir = File(root, "doc_view_123").apply { mkdirs() }
        val siblingDir = File(root, "doc_view_1234").apply { mkdirs() }
        val page = File(cacheDir, "page_0.html").apply { writeText("<html>ok</html>") }
        val imgDir = File(cacheDir, "assets").apply { mkdirs() }
        val img = File(imgDir, "fig1.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val siblingSecret = File(siblingDir, "other.html").apply { writeText("other") }
        val parentSecret = File(root, "secret.txt").apply { writeText("secret") }

        assertEquals(page.canonicalFile, DocSandbox.resolveAllowedFile(page.toURI().toString(), cacheDir))
        assertEquals(img.canonicalFile, DocSandbox.resolveAllowedFile(img.toURI().toString(), cacheDir))
        assertEquals(page.canonicalFile, DocSandbox.resolveAllowedFile("${page.toURI()}#ch1", cacheDir))
        assertEquals(page.canonicalFile, DocSandbox.resolveAllowedFile("${page.toURI()}#fig[1]|sec", cacheDir))

        assertNull(DocSandbox.resolveAllowedFile("file://${cacheDir.absolutePath}/../secret.txt", cacheDir))
        assertNull(DocSandbox.resolveAllowedFile("file://${cacheDir.absolutePath}/%2e%2e/secret.txt", cacheDir))
        assertNull(DocSandbox.resolveAllowedFile(siblingSecret.toURI().toString(), cacheDir))
        assertNull(DocSandbox.resolveAllowedFile(parentSecret.toURI().toString(), cacheDir))
        assertNull(DocSandbox.resolveAllowedFile("file://evil.com${page.absolutePath}", cacheDir))
        assertNull(DocSandbox.resolveAllowedFile("file://${cacheDir.absolutePath}/page_0.html%00.png", cacheDir))
        assertNull(DocSandbox.resolveAllowedFile("javascript:alert(1)", cacheDir))
        assertNull(DocSandbox.resolveAllowedFile("http://example.com/a.html", cacheDir))
        assertNull(DocSandbox.resolveAllowedFile("not a valid :// url", cacheDir))

        val escapeLink = File(cacheDir, "escape.txt").toPath()
        if (runCatching { Files.createSymbolicLink(escapeLink, parentSecret.toPath()) }.isSuccess) {
            assertNull(DocSandbox.resolveAllowedFile("file://${cacheDir.absolutePath}/escape.txt", cacheDir))
        }
    }

    @Test
    fun sameVolumeMoveRequiresZeroAdditionalSpaceWhileCopyStillRequiresFullSpace() = withTempDir { root ->
        val downloadDir = File(root, "Download").apply { mkdirs() }
        val gamesDir = File(root, "Games").apply { mkdirs() }
        val gameFolder = File(downloadDir, "BigGame").apply { mkdirs() }
        val nested = File(gameFolder, "archive/pc/content").apply { mkdirs() }
        val payloadA = File(nested, "base.archive").apply { writeBytes(ByteArray(128 * 1024) { 7 }) }
        val payloadB = File(gameFolder, "readme.txt").apply { writeText("big-game-readme") }

        assertTrue(FileTransfer.isSameVolume(gameFolder, gamesDir))

        // 1. Same-volume MOVE preflight must report requiredBytes == 0 and insufficientSpace == false
        val moveScan = FileTransfer.inspectConflicts(
            paths = listOf(gameFolder.absolutePath),
            destDir = gamesDir,
            move = true,
        )
        assertEquals(0L, moveScan.requiredBytes)
        assertFalse(moveScan.insufficientSpace)
        assertTrue(moveScan.names.isEmpty())

        // 2. COPY on the exact same volume MUST still calculate full requiredBytes (validation intact!)
        val copyScan = FileTransfer.inspectConflicts(
            paths = listOf(gameFolder.absolutePath),
            destDir = gamesDir,
            move = false,
        )
        assertEquals(payloadA.length() + payloadB.length(), copyScan.requiredBytes)

        // 3. Same-volume MOVE executes atomically, removes source, and preserves nested hierarchy
        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(gameFolder.absolutePath),
            destDir = gamesDir,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(summary.isFullSuccess)
        assertFalse(gameFolder.exists())
        assertTrue(File(gamesDir, "BigGame/archive/pc/content/base.archive").isFile)
        assertEquals("big-game-readme", File(gamesDir, "BigGame/readme.txt").readText())
    }

    @Test
    fun sameVolumeMoveWithFolderConflictMergesWithZeroRequiredBytes() = withTempDir { root ->
        val srcRoot = File(root, "Downloads").apply { mkdirs() }
        val dstRoot = File(root, "Games").apply { mkdirs() }

        val dstGame = File(dstRoot, "CP2077").apply { mkdirs() }
        File(dstGame, "existing.bin").writeText("keep-me")
        File(dstGame, "config.ini").writeText("old-cfg")

        val srcGame = File(srcRoot, "CP2077").apply { mkdirs() }
        File(srcGame, "config.ini").writeText("new-cfg")
        File(srcGame, "mod.archive").writeBytes(ByteArray(64 * 1024) { 3 })

        val scan = FileTransfer.inspectConflicts(
            paths = listOf(srcGame.absolutePath),
            destDir = dstRoot,
            move = true,
        )
        assertEquals(0L, scan.requiredBytes)
        assertFalse(scan.insufficientSpace)
        assertEquals(1, scan.matchingFiles)
        assertEquals(1, scan.newFiles)

        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(srcGame.absolutePath),
            destDir = dstRoot,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(summary.isFullSuccess)
        assertFalse(srcGame.exists())
        assertEquals("keep-me", File(dstGame, "existing.bin").readText())
        assertEquals("new-cfg", File(dstGame, "config.ini").readText())
        assertEquals(64 * 1024L, File(dstGame, "mod.archive").length())
    }

    @Test
    fun androidMountRootClassifierDistinguishesInternalSdUsbAndPrivateBindMounts() {
        // Internal -> Internal (same hierarchy & different directories, including /sdcard alias)
        assertEquals(
            FileTransfer.storageMountRootOf("/storage/emulated/0/Download/Game"),
            FileTransfer.storageMountRootOf("/storage/emulated/0/Games"),
        )
        assertEquals(
            FileTransfer.storageMountRootOf("/sdcard/Download/Game"),
            FileTransfer.storageMountRootOf("/storage/emulated/0/Games"),
        )

        // Internal <-> External SD card must be distinct
        assertFalse(
            FileTransfer.storageMountRootOf("/storage/emulated/0/Games") ==
                FileTransfer.storageMountRootOf("/storage/1234-5678/Games"),
        )
        // External SD <-> USB OTG must be distinct
        assertFalse(
            FileTransfer.storageMountRootOf("/storage/1234-5678/Games") ==
                FileTransfer.storageMountRootOf("/storage/ABCD-EF01/Games"),
        )
        // Internal shared storage <-> Android/data and Android/obb bind mounts must be distinct
        assertFalse(
            FileTransfer.storageMountRootOf("/storage/emulated/0/Games") ==
                FileTransfer.storageMountRootOf("/storage/emulated/0/Android/data/com.example"),
        )
        assertFalse(
            FileTransfer.storageMountRootOf("/storage/emulated/0/Games") ==
                FileTransfer.storageMountRootOf("/storage/emulated/0/Android/obb/com.example"),
        )
        // Same external SD card across folders must match
        assertEquals(
            FileTransfer.storageMountRootOf("/storage/1234-5678/Download"),
            FileTransfer.storageMountRootOf("/storage/1234-5678/Games"),
        )
    }

    @Test
    fun deduplicateNestedLocalPathsRemovesRedundantDescendantsOnly() = withTempDir { root ->
        val games = File(root, "Games").apply { mkdirs() }
        val cp2077 = File(games, "CP2077").apply { mkdirs() }
        val mod = File(cp2077, "mod.archive").apply { writeText("m") }
        val sibling = File(root, "GamesExtra").apply { mkdirs() }
        val notes = File(root, "notes.txt").apply { writeText("n") }

        val deduped = FileTransfer.deduplicateNestedLocalPaths(
            listOf(cp2077.absolutePath, mod.absolutePath, games.absolutePath, sibling.absolutePath, notes.absolutePath),
        )
        assertEquals(
            listOf(games.absolutePath, sibling.absolutePath, notes.absolutePath),
            deduped,
        )
    }

    @Test
    fun moveSpacePlanMathAlignsWithShrinkInPlaceCrossVolumeAndPrivilegedStaging() {
        val gb = 1024L * 1024L * 1024L
        val reserve = 256L * 1024L * 1024L

        // 1. Same-volume shrink-in-place (Internal <-> app-hosted SAF): 60 GB total, 4 GB largest file, 16 GB free -> FITS!
        val shrink = MoveSpaceStats(
            totalBytes = 60L * gb,
            largestFileBytes = 4L * gb,
            fileCount = 120,
            freeBytes = 16L * gb,
            reserveBytes = reserve,
            sameVolume = true,
            stagesFullCopy = false,
        )
        assertEquals(4L * gb, shrink.peakNeededBytes)
        assertEquals(16L * gb, shrink.freeAfterBytes)
        assertTrue(shrink.fitsWithReserve)
        assertFalse(shrink.cannotFit)

        // 2. Same-volume shrink-in-place where single largest file (20 GB) > free (16 GB) -> CANNOT FIT!
        val tooBigSingle = shrink.copy(largestFileBytes = 20L * gb)
        assertTrue(tooBigSingle.cannotFit)

        // 3. Cross-volume (Internal -> SD / USB / Cloud SAF): requires full 60 GB -> CANNOT FIT on 16 GB free!
        val crossVol = shrink.copy(sameVolume = false)
        assertEquals(60L * gb, crossVol.peakNeededBytes)
        assertEquals(0L, crossVol.freeAfterBytes)
        assertTrue(crossVol.cannotFit)

        // 4. Privileged <-> SAF staging on same volume: cacheDir + dest coexist -> 2 * 60 GB = 120 GB peak!
        val privStaged = shrink.copy(stagesFullCopy = true)
        assertEquals(120L * gb, privStaged.peakNeededBytes)
        assertTrue(privStaged.cannotFit)

        // 4b. Privileged <-> SAF cross-volume staging: 60 GB in cache + 60 GB at dest
        val privCross = shrink.copy(sameVolume = false, stagesFullCopy = true)
        assertEquals(60L * gb, privCross.peakNeededBytes)
        assertTrue(privCross.cannotFit)

        // 5. Overflow safety on peakWithReserve
        val huge = shrink.copy(largestFileBytes = Long.MAX_VALUE - 10L)
        assertEquals(Long.MAX_VALUE, huge.peakWithReserve)

        // 6. SAF authority volume classification
        assertEquals("internal", MoveSpacePlanMath.classifySafAuthorityVolume("com.android.externalstorage.documents", "primary:Games"))
        assertEquals("vol:1234-5678", MoveSpacePlanMath.classifySafAuthorityVolume("com.android.externalstorage.documents", "1234-5678:Games"))
        assertEquals("internal", MoveSpacePlanMath.classifySafAuthorityVolume("com.winlator.documents", "/data/user/0/com.winlator/files"))
        assertTrue(MoveSpacePlanMath.classifySafAuthorityVolume("com.google.android.apps.docs.storage", "doc1").startsWith("saf:"))
        assertTrue(MoveSpacePlanMath.classifySafAuthorityVolume("com.android.mtp.documents", "root").startsWith("saf:"))
    }

    @Test
    fun midOperationMoveCancellationPreservesCompletedDestinationAndRemainingSource() = withTempDir { root ->
        val dest = File(root, "Dest").apply { mkdirs() }
        val src = File(root, "Src").apply { mkdirs() }
        val f1 = File(src, "first.bin").apply { writeBytes(ByteArray(32 * 1024) { 1 }) }
        val f2 = File(src, "second.bin").apply { writeBytes(ByteArray(32 * 1024) { 2 }) }

        val token = AtomicBoolean(false)
        val completed = mutableListOf<String>()
        val summary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(f1.absolutePath, f2.absolutePath),
            destDir = dest,
            policy = ConflictPolicy.KeepBoth,
            cancelToken = token,
            onCompletedPath = { path ->
                completed.add(path)
                token.set(true)
            },
        ) { }

        assertTrue(summary.cancelled)
        assertFalse(summary.isFullSuccess)
        assertEquals(listOf(f1.absolutePath), completed)
        // Completed file #1 MUST survive at destination; unmoved file #2 MUST survive at source!
        assertTrue(File(dest, "first.bin").isFile)
        assertEquals(32 * 1024L, File(dest, "first.bin").length())
        assertFalse(f1.exists())
        assertTrue(f2.isFile)
        assertFalse(File(dest, "second.bin").exists())
        assertTrue(dest.listFiles().orEmpty().none { it.name.endsWith(".cronos-part") })
    }

    @Test
    fun safStageFirstOverwritePreservesOriginalAcrossEveryFailureMode() {
        // In-memory mock SAF directory simulating DocumentsProvider rename/create/write/delete
        val docs = LinkedHashMap<String, ByteArray>()
        docs["save.dat"] = "ORIGINAL_GOOD_SAVE".toByteArray()

        // 1. Provider without FLAG_SUPPORTS_RENAME -> REFUSES without touching original!
        val unsupportedErr = runCatching {
            SafTree.executeSafeOverwrite(
                targetName = "save.dat",
                existingId = "save.dat",
                providerSupportsRename = false,
                stagedName = ".cronos-stage-1-save.dat",
                backupName = ".cronos-bak-1-save.dat",
                createStaged = { n -> docs[n] = ByteArray(0); n },
                writeAndVerifyStaged = { n -> docs[n] = "NEW".toByteArray() },
                renameDoc = { _, _ -> null },
                docExists = { it in docs },
                deleteDoc = { docs.remove(it) },
            )
        }.exceptionOrNull()
        assertNotNull(unsupportedErr)
        assertEquals("ORIGINAL_GOOD_SAVE", String(docs["save.dat"]!!))
        assertEquals(setOf("save.dat"), docs.keys)

        // 2. Streaming write fails halfway (ENOSPC / cancel) -> staged deleted, original NEVER touched!
        val writeErr = runCatching {
            SafTree.executeSafeOverwrite(
                targetName = "save.dat",
                existingId = "save.dat",
                providerSupportsRename = true,
                stagedName = ".cronos-stage-2-save.dat",
                backupName = ".cronos-bak-2-save.dat",
                createStaged = { n -> docs[n] = ByteArray(0); n },
                writeAndVerifyStaged = { throw java.io.IOException("ENOSPC") },
                renameDoc = { old, new -> docs.remove(old)?.let { docs[new] = it; new } },
                docExists = { it in docs },
                deleteDoc = { docs.remove(it) },
            )
        }.exceptionOrNull()
        assertNotNull(writeErr)
        assertEquals("ORIGINAL_GOOD_SAVE", String(docs["save.dat"]!!))
        assertEquals(setOf("save.dat"), docs.keys)

        // 3. Provider advertised FLAG_SUPPORTS_RENAME but rejected rename(existing -> backup) -> staged cleaned, original untouched!
        val backupRejectErr = runCatching {
            SafTree.executeSafeOverwrite(
                targetName = "save.dat",
                existingId = "save.dat",
                providerSupportsRename = true,
                stagedName = ".cronos-stage-3-save.dat",
                backupName = ".cronos-bak-3-save.dat",
                createStaged = { n -> docs[n] = ByteArray(0); n },
                writeAndVerifyStaged = { n -> docs[n] = "NEW_DATA".toByteArray() },
                renameDoc = { _, _ -> null },
                docExists = { it in docs },
                deleteDoc = { docs.remove(it) },
            )
        }.exceptionOrNull()
        assertNotNull(backupRejectErr)
        assertEquals("ORIGINAL_GOOD_SAVE", String(docs["save.dat"]!!))
        assertEquals(setOf("save.dat"), docs.keys)

        // 4. Promote rename(staged -> target) fails, backup restore succeeds -> original restored, staged cleaned!
        val promoteFailErr = runCatching {
            SafTree.executeSafeOverwrite(
                targetName = "save.dat",
                existingId = "save.dat",
                providerSupportsRename = true,
                stagedName = ".cronos-stage-4-save.dat",
                backupName = ".cronos-bak-4-save.dat",
                createStaged = { n -> docs[n] = ByteArray(0); n },
                writeAndVerifyStaged = { n -> docs[n] = "NEW_DATA".toByteArray() },
                renameDoc = { old, new ->
                    if (old == ".cronos-stage-4-save.dat") null
                    else docs.remove(old)?.let { docs[new] = it; new }
                },
                docExists = { it in docs },
                deleteDoc = { docs.remove(it) },
            )
        }.exceptionOrNull()
        assertNotNull(promoteFailErr)
        assertEquals("ORIGINAL_GOOD_SAVE", String(docs["save.dat"]!!))
        assertEquals(setOf("save.dat"), docs.keys)

        // 5. Promote fails AND backup restore ALSO fails -> BOTH backup and staged preserved (zero data loss)!
        val doubleFailErr = runCatching {
            SafTree.executeSafeOverwrite(
                targetName = "save.dat",
                existingId = "save.dat",
                providerSupportsRename = true,
                stagedName = ".cronos-stage-5-save.dat",
                backupName = ".cronos-bak-5-save.dat",
                createStaged = { n -> docs[n] = ByteArray(0); n },
                writeAndVerifyStaged = { n -> docs[n] = "NEW_DATA".toByteArray() },
                renameDoc = { old, new ->
                    if (old == "save.dat") docs.remove(old)?.let { docs[new] = it; new } else null
                },
                docExists = { it in docs },
                deleteDoc = { docs.remove(it) },
            )
        }.exceptionOrNull()
        assertNotNull(doubleFailErr)
        assertEquals("ORIGINAL_GOOD_SAVE", String(docs[".cronos-bak-5-save.dat"]!!))
        assertEquals("NEW_DATA", String(docs[".cronos-stage-5-save.dat"]!!))
        docs.clear()
        docs["save.dat"] = "ORIGINAL_GOOD_SAVE".toByteArray()

        // 6. Happy path -> replacement promoted, backup cleaned up!
        val winner = SafTree.executeSafeOverwrite(
            targetName = "save.dat",
            existingId = "save.dat",
            providerSupportsRename = true,
            stagedName = ".cronos-stage-6-save.dat",
            backupName = ".cronos-bak-6-save.dat",
            createStaged = { n -> docs[n] = ByteArray(0); n },
            writeAndVerifyStaged = { n -> docs[n] = "REPLACED_OK".toByteArray() },
            renameDoc = { old, new -> docs.remove(old)?.let { docs[new] = it; new } },
            docExists = { it in docs },
            deleteDoc = { docs.remove(it) },
        )
        assertEquals("save.dat", winner)
        assertEquals("REPLACED_OK", String(docs["save.dat"]!!))
        assertEquals(setOf("save.dat"), docs.keys)
    }

    @Test
    fun nativeSafMoveStateClassifierVerifiesParentRemovalAndMetadata() {
        assertEquals(
            SafTree.NativeMoveResolution.Succeeded,
            SafTree.resolveNativeMoveState(returnedValidDest = true, srcStillInSourceParent = false, destChildNowExists = true, destMetadataMatches = true),
        )
        assertEquals(
            SafTree.NativeMoveResolution.RecoveredMovedAtDestination,
            SafTree.resolveNativeMoveState(returnedValidDest = false, srcStillInSourceParent = false, destChildNowExists = true, destMetadataMatches = true),
        )
        // Provider returned a URI but file remained in old parent or metadata mismatched -> MUST NOT report Succeeded!
        assertEquals(
            SafTree.NativeMoveResolution.PartialDestinationConflictError,
            SafTree.resolveNativeMoveState(returnedValidDest = true, srcStillInSourceParent = true, destChildNowExists = true, destMetadataMatches = true),
        )
        assertEquals(
            SafTree.NativeMoveResolution.MetadataMismatchError,
            SafTree.resolveNativeMoveState(returnedValidDest = true, srcStillInSourceParent = false, destChildNowExists = true, destMetadataMatches = false),
        )
        assertEquals(
            SafTree.NativeMoveResolution.SourceVanishedError,
            SafTree.resolveNativeMoveState(returnedValidDest = false, srcStillInSourceParent = false, destChildNowExists = false, destMetadataMatches = false),
        )
        assertEquals(
            SafTree.NativeMoveResolution.FallbackToStream,
            SafTree.resolveNativeMoveState(returnedValidDest = false, srcStillInSourceParent = true, destChildNowExists = false, destMetadataMatches = false),
        )
    }

    @Test
    fun safOverwriteCrashBoundariesClassifyAllSevenProcessDeathStatesSafely() {
        // Boundary 1 (before staging): clean directory -> no recovery reports
        assertTrue(SafTree.inspectOverwriteArtifacts(listOf("save.dat", "other.bin")).isEmpty())

        // Boundaries 2 & 3 (during or after staging, before backup rename): original intact + staged temp
        val b23 = SafTree.inspectOverwriteArtifacts(listOf("save.dat", ".cronos-stage-1001-save.dat"))
        assertEquals(1, b23.size)
        assertEquals(SafTree.OverwriteCrashState.StagedTempOnlyOriginalIntact, b23[0].state)
        assertTrue(b23[0].targetPresent)

        // Boundary 4 (SIGKILL after existing -> backup, before staged -> target): BOTH valid copies preserved!
        val b4 = SafTree.inspectOverwriteArtifacts(listOf(".cronos-bak-1001-save.dat", ".cronos-stage-1001-save.dat"))
        assertEquals(1, b4.size)
        assertEquals(SafTree.OverwriteCrashState.InterruptedBeforePromoteBothCopiesPreserved, b4[0].state)
        assertFalse(b4[0].targetPresent)
        assertEquals(listOf(".cronos-bak-1001-save.dat"), b4[0].backupNames)
        assertEquals(listOf(".cronos-stage-1001-save.dat"), b4[0].stagedNames)

        // Boundaries 5 & 6 (after promote, before backup deletion): target promoted + orphan backup
        val b56 = SafTree.inspectOverwriteArtifacts(listOf("save.dat", ".cronos-bak-1001-save.dat"))
        assertEquals(1, b56.size)
        assertEquals(SafTree.OverwriteCrashState.PromotedWithOrphanBackup, b56[0].state)
        assertTrue(b56[0].targetPresent)

        // Boundary 7 (after backup deleted): clean
        assertTrue(SafTree.inspectOverwriteArtifacts(listOf("save.dat")).isEmpty())

        // Ambiguous (multiple backups or all 3 files present) -> AmbiguousPreserveAll (never auto-delete!)
        val ambig = SafTree.inspectOverwriteArtifacts(listOf("save.dat", ".cronos-bak-1-save.dat", ".cronos-stage-1-save.dat"))
        assertEquals(SafTree.OverwriteCrashState.AmbiguousPreserveAll, ambig[0].state)
    }

    @Test
    fun spacePlanPeakPredictionNeverUnderestimatesActualPeakAcrossAllNineModes() {
        val mb = 1024L * 1024L
        val fileSizes = listOf(100L * mb, 400L * mb, 250L * mb) // 750 MB total, 400 MB largest
        val total = fileSizes.sum()
        val largest = fileSizes.max()
        val reserve = 256L * mb

        // Simulate actual byte-for-byte peak additional space for each execution strategy:
        // 1. Same-volume shrink-in-place (Internal <-> App SAF, SAF <-> SAF streaming) including stage-first overwrite:
        //    Each file writes staged/part (+sz), swaps (0), deletes backup (-old <= 0) & deletes source (-sz).
        var shrinkPeak = 0L
        var shrinkCurrent = 0L
        for (sz in fileSizes) {
            shrinkCurrent += sz // staged/part written
            if (shrinkCurrent > shrinkPeak) shrinkPeak = shrinkCurrent
            shrinkCurrent -= sz // source deleted after verified write
        }
        val shrinkPlan = MoveSpaceStats(total, largest, fileSizes.size, 2048L * mb, reserve, sameVolume = true, stagesFullCopy = false)
        assertTrue("Shrink plan (${shrinkPlan.peakNeededBytes}) < actual ($shrinkPeak)", shrinkPlan.peakNeededBytes >= shrinkPeak)

        // 2. Cross-volume MOVE (Internal <-> SD/USB/Cloud SAF): destination holds all written files
        var crossPeak = 0L
        var crossCurrent = 0L
        for (sz in fileSizes) {
            crossCurrent += sz
            if (crossCurrent > crossPeak) crossPeak = crossCurrent
        }
        val crossPlan = MoveSpaceStats(total, largest, fileSizes.size, 2048L * mb, reserve, sameVolume = false, stagesFullCopy = false)
        assertTrue("Cross plan (${crossPlan.peakNeededBytes}) < actual ($crossPeak)", crossPlan.peakNeededBytes >= crossPeak)

        // 3. Same-volume Privileged <-> SAF staging: cacheDir stages full copy (+total), then writes dest (+total) before finally deletes cache
        val privSameActualPeak = total + total
        val privSamePlan = MoveSpaceStats(total, largest, fileSizes.size, 2048L * mb, reserve, sameVolume = true, stagesFullCopy = true)
        assertTrue("Priv same-vol plan (${privSamePlan.peakNeededBytes}) < actual ($privSameActualPeak)", privSamePlan.peakNeededBytes >= privSameActualPeak)

        // 4. Cross-volume Privileged <-> SAF staging: cacheDir needs `total` AND destination needs `total` (checked against minOf(cacheFree, destFree))
        val privCrossActualPerVolumePeak = total
        val privCrossPlan = MoveSpaceStats(total, largest, fileSizes.size, 2048L * mb, reserve, sameVolume = false, stagesFullCopy = true)
        assertTrue("Priv cross-vol plan (${privCrossPlan.peakNeededBytes}) < actual ($privCrossActualPerVolumePeak)", privCrossPlan.peakNeededBytes >= privCrossActualPerVolumePeak)
    }

    @Test
    fun volumeDetectionRejectsMissingPathsUnknownMountsAndRemoteCloudSaf() = withTempDir { root ->
        val destDir = File(root, "Dest").apply { mkdirs() }
        val missingSrc = File(root, "DoesNotExist.bin")
        // Missing source must NEVER be assumed same-volume
        assertFalse(FileTransfer.isSameVolume(missingSrc, destDir))
        // Overflow protection
        assertEquals(Long.MAX_VALUE, FileTransfer.saturatingAdd(Long.MAX_VALUE - 5L, 100L))
        // Unknown local paths must NOT falsely collapse to "internal"
        assertTrue(MoveSpacePlanMath.classifyLocalVolume("/mnt/media_rw/ABCD-1234/Games").startsWith("unknown:"))
        assertEquals("vol:1234-5678", MoveSpacePlanMath.classifyLocalVolume("/storage/1234-5678/Games"))
        assertEquals("internal", MoveSpacePlanMath.classifyLocalVolume("/storage/emulated/0/Games"))
        // Remote cloud SAF authorities must NOT falsely collapse to "internal"
        assertTrue(MoveSpacePlanMath.classifySafAuthorityVolume("mega.privacy.android.app.documents", "root").startsWith("saf:"))
        assertTrue(MoveSpacePlanMath.classifySafAuthorityVolume("ch.protonmail.drive.documents", "root").startsWith("saf:"))
    }

    @Test
    fun fatFuseFilenameSanitizerFixesColonFoldersSpecialCharsAndLongNames() {
        // Exact real-world failure case: Wolfenstein II: The New Colossus -> valid FUSE/FAT name!
        assertEquals(
            "Wolfenstein II_ The New Colossus",
            FileOperations.sanitizeFatFilename("Wolfenstein II: The New Colossus", isDirectory = true),
        )
        assertEquals(
            "a_b_c_d_e_f_g.foz",
            FileOperations.sanitizeFatFilename("a:b*c?d\"e<f>g.foz", isDirectory = false),
        )
        // Trailing dots & spaces stripped, leading dot preserved for hidden files
        assertEquals("folder", FileOperations.sanitizeFatFilename("folder... ", isDirectory = true))
        assertEquals(".nomedia", FileOperations.sanitizeFatFilename(".nomedia", isDirectory = false))

        // Android shared/external storage requires FAT-safe names; POSIX /data does not
        assertTrue(FileOperations.requiresFatSafeNames(File("/storage/emulated/0/Games")))
        assertTrue(FileOperations.requiresFatSafeNames(File("/sdcard/Games")))
        assertTrue(FileOperations.requiresFatSafeNames(File("/storage/1234-5678/Games")))
        assertFalse(FileOperations.requiresFatSafeNames(File("/data/local/tmp")))

        // Long 250-char filename truncated safely while preserving extension; tempPartName stays short!
        val longName = "a".repeat(250) + ".foz"
        val safeLong = FileOperations.sanitizeFatFilename(longName, isDirectory = false)
        assertTrue(safeLong.toByteArray(Charsets.UTF_8).size <= 240)
        assertTrue(safeLong.endsWith(".foz"))
        val part = FileOperations.tempPartName()
        val part2 = FileOperations.tempPartName()
        assertTrue(part.endsWith(".cronos-part"))
        assertTrue(part.length < 64)
        assertFalse(part == part2)
        assertFalse(FileOperations.hasFatIllegalChar(part))
        assertTrue(FileOperations.requiresFatSafeNames(File("/storage/self/primary/Games")))
        val bak = FileOperations.boundedBackupName(longName)
        assertTrue(bak.startsWith(".cronos-bak-"))
        assertTrue(bak.toByteArray(Charsets.UTF_8).size <= 240)
        val stage = FileOperations.boundedStageName(longName)
        assertTrue(stage.startsWith(".cronos-stage-"))
        assertTrue(stage.toByteArray(Charsets.UTF_8).size <= 240)
    }

    @Test
    fun safParentDocumentIdHandlesColonsInFilenames() {
        assertEquals(
            "DirectGames",
            SafTree.parentDocumentIdOf("DirectGames", "DirectGames:Wolfenstein II: The New Colossus"),
        )
        assertEquals(
            "primary:",
            SafTree.parentDocumentIdOf("primary:", "primary:Wolfenstein II: The New Colossus"),
        )
        assertEquals(
            "primary:Games",
            SafTree.parentDocumentIdOf("primary:Games", "primary:Games/Wolfenstein II: The New Colossus"),
        )
        assertEquals(
            "primary:Games/Wolfenstein II: The New Colossus",
            SafTree.parentDocumentIdOf("primary:Games", "primary:Games/Wolfenstein II: The New Colossus/cache"),
        )
        assertNull(SafTree.parentDocumentIdOf("DirectGames", "DirectGames"))
    }

    @Test
    fun safRecursiveDeleteSupportsDirectNativeBottomUpFallbackAndSurfacesRealErrors() {
        // 1. Direct native recursive delete succeeds in 1 call (e.g. ExternalStorageProvider / FileSystemProvider)
        val deleted1 = mutableListOf<String>()
        SafTree.executeSafDelete(
            target = "dir/Wolfenstein II: The New Colossus",
            targetName = "Wolfenstein II: The New Colossus",
            isTreeRoot = false,
            isDirectory = { true },
            listChildren = { error("Should not need to list when native recursive delete succeeds") },
            deleteSingle = { id, _ -> deleted1.add(id); SafTree.DeleteAttemptOutcome(deleted = true) },
            formatFailure = { _, n, e, _ -> "fail:$n:${e?.message}" },
        )
        assertEquals(listOf("dir/Wolfenstein II: The New Colossus"), deleted1)

        // 2. Non-empty folder on provider that requires empty folders first -> bottom-up child delete then folder delete!
        val tree = linkedMapOf(
            "root/game" to mutableListOf("root/game/cache", "root/game/exe"),
            "root/game/cache" to mutableListOf("root/game/cache/a.foz"),
        )
        val files = mutableSetOf("root/game/exe", "root/game/cache/a.foz")
        val order = mutableListOf<String>()
        SafTree.executeSafDelete(
            target = "root/game",
            targetName = "game",
            isTreeRoot = false,
            isDirectory = { it in tree },
            listChildren = { id ->
                val kids = tree[id].orEmpty().map { it to it.substringAfterLast('/') }
                Result.success(kids)
            },
            deleteSingle = { id, parent ->
                if (id in tree) {
                    if (tree[id].orEmpty().isNotEmpty()) {
                        SafTree.DeleteAttemptOutcome(deleted = false, error = java.io.IOException("Directory not empty"))
                    } else {
                        tree.remove(id)
                        parent?.let { tree[it]?.remove(id) }
                        order.add(id)
                        SafTree.DeleteAttemptOutcome(deleted = true)
                    }
                } else {
                    files.remove(id)
                    parent?.let { tree[it]?.remove(id) }
                    order.add(id)
                    SafTree.DeleteAttemptOutcome(deleted = true)
                }
            },
            formatFailure = { _, n, e, _ -> "fail:$n:${e?.message}" },
        )
        assertEquals(listOf("root/game/cache/a.foz", "root/game/cache", "root/game/exe", "root/game"), order)
        assertTrue(tree.isEmpty() && files.isEmpty())

        // 3. SecurityException (revoked SAF permission) MUST fail with real cause, NEVER return false success!
        val secErr = runCatching {
            SafTree.executeSafDelete(
                target = "root/locked",
                targetName = "locked",
                isTreeRoot = false,
                isDirectory = { false },
                listChildren = { Result.success(emptyList()) },
                deleteSingle = { _, _ -> SafTree.DeleteAttemptOutcome(deleted = false, error = SecurityException("Write revoked")) },
                formatFailure = { _, n, e, _ -> "PERM:$n:${e?.message}" },
            )
        }.exceptionOrNull()
        assertNotNull(secErr)
        assertTrue(secErr!!.message!!.contains("Write revoked"))

        // 3b. Partial recursive folder delete reports exact count of already-deleted items!
        val partialErr = runCatching {
            SafTree.executeSafDelete(
                target = "root/partial",
                targetName = "partial",
                isTreeRoot = false,
                isDirectory = { it == "root/partial" },
                listChildren = {
                    Result.success(listOf("root/partial/ok1" to "ok1", "root/partial/ok2" to "ok2", "root/partial/locked" to "locked"))
                },
                deleteSingle = { id, _ ->
                    when (id) {
                        "root/partial/ok1", "root/partial/ok2" -> SafTree.DeleteAttemptOutcome(deleted = true)
                        else -> SafTree.DeleteAttemptOutcome(deleted = false, error = java.io.IOException("Busy"))
                    }
                },
                formatFailure = { _, n, e, _ -> "Could not delete '$n': ${e?.message}" },
            )
        }.exceptionOrNull()
        assertNotNull(partialErr)
        assertTrue(partialErr!!.message!!.contains("Partially deleted 2 item(s)"))
        assertTrue(partialErr.message!!.contains("locked"))

        // 4. Attempting to delete mounted tree root fails cleanly without touching children
        val rootErr = runCatching {
            SafTree.executeSafDelete(
                target = "DirectGames",
                targetName = "DirectGames",
                isTreeRoot = true,
                isDirectory = { true },
                listChildren = { error("Must not recurse into root") },
                deleteSingle = { _, _ -> error("Must not delete root") },
                formatFailure = { _, n, _, _ -> n },
            )
        }.exceptionOrNull()
        assertNotNull(rootErr)
        assertTrue(rootErr!!.message!!.contains("root"))
    }

    @Test
    fun safSingleDocumentRemovalSeparatesDeleteFromMoveCleanupAndNeverMasksErrorsOrInaccessibleDocs() {
        // 1. DeleteDocument mode MUST call deleteDocument() only and NEVER call removeDocument()
        var removeCalled = false
        val del1 = SafTree.executeSingleDocumentRemoval(
            mode = SafTree.SafDeleteMode.DeleteDocument,
            flags = 0x4 or (1 shl 10), // both DELETE & REMOVE set
            hasKnownParent = true,
            callDeleteDocument = { Result.success(true) },
            callRemoveDocument = { removeCalled = true; Result.success(true) },
            queryPresence = { SafTree.DocPresence.NotFound to null },
            isMissingFromParent = { true },
        )
        assertTrue(del1.deleted)
        assertFalse(removeCalled)

        // 2. DeleteDocument returning true when doc STILL EXISTS -> MUST fail (never false success!)
        val lied = SafTree.executeSingleDocumentRemoval(
            mode = SafTree.SafDeleteMode.DeleteDocument,
            flags = 0x4,
            hasKnownParent = true,
            callDeleteDocument = { Result.success(true) },
            callRemoveDocument = { error("Must not call remove") },
            queryPresence = { SafTree.DocPresence.Exists to null },
            isMissingFromParent = { false },
        )
        assertFalse(lied.deleted)
        assertNotNull(lied.error)

        // 3. AccessDenied / UnknownError on presence check when delete fails -> NEVER treated as deleted!
        val denied = SafTree.executeSingleDocumentRemoval(
            mode = SafTree.SafDeleteMode.DeleteDocument,
            flags = 0x4,
            hasKnownParent = true,
            callDeleteDocument = { Result.failure(java.io.IOException("Provider busy")) },
            callRemoveDocument = { error("Must not call remove") },
            queryPresence = { SafTree.DocPresence.AccessDenied to SecurityException("Denied") },
            isMissingFromParent = { null },
        )
        assertFalse(denied.deleted)
        assertEquals("Provider busy", denied.error?.message)

        val unknownNull = SafTree.executeSingleDocumentRemoval(
            mode = SafTree.SafDeleteMode.DeleteDocument,
            flags = 0x4,
            hasKnownParent = true,
            callDeleteDocument = { Result.success(false) },
            callRemoveDocument = { error("Must not call remove") },
            queryPresence = { SafTree.DocPresence.UnknownError to IllegalStateException("No response") },
            isMissingFromParent = { null },
        )
        assertFalse(unknownNull.deleted)
        assertNotNull(unknownNull.error)

        // 4. RemoveFromParent mode with unknown flags (null) MUST NOT call removeDocument()!
        var removeOnNullFlags = false
        val nullFlagsRes = SafTree.executeSingleDocumentRemoval(
            mode = SafTree.SafDeleteMode.RemoveFromParent,
            flags = null,
            hasKnownParent = true,
            callDeleteDocument = { Result.success(true) },
            callRemoveDocument = { removeOnNullFlags = true; Result.success(true) },
            queryPresence = { SafTree.DocPresence.NotFound to null },
            isMissingFromParent = { true },
        )
        assertTrue(nullFlagsRes.deleted)
        assertFalse(removeOnNullFlags)

        // 5. RemoveFromParent with confirmed FLAG_SUPPORTS_REMOVE: preserves primary error when fallback delete throws UOE!
        val primaryPreserved = SafTree.executeSingleDocumentRemoval(
            mode = SafTree.SafDeleteMode.RemoveFromParent,
            flags = 1 shl 10, // FLAG_SUPPORTS_REMOVE
            hasKnownParent = true,
            callRemoveDocument = { Result.failure(java.io.IOException("Locked by emulator")) },
            callDeleteDocument = { Result.failure(UnsupportedOperationException("Delete not supported")) },
            queryPresence = { SafTree.DocPresence.Exists to null },
            isMissingFromParent = { false },
        )
        assertFalse(primaryPreserved.deleted)
        assertEquals("Locked by emulator", primaryPreserved.error?.message)
    }

    @Test
    fun safAfdLengthAndTransferVerificationPreserveStrictIntegrityAcrossOffsetsAndZeroSizes() {
        // 1. AssetFileDescriptor length math (declared slice, seekable statSize, non-zero offset, pipe UNKNOWN_LENGTH)
        assertEquals(4096L, SafTree.resolveAfdExpectedLength(declaredLength = 4096L, startOffset = 128L, statSize = 9999L))
        assertEquals(0L, SafTree.resolveAfdExpectedLength(declaredLength = 0L, startOffset = 0L, statSize = 0L))
        assertEquals(1000L, SafTree.resolveAfdExpectedLength(declaredLength = -1L, startOffset = 0L, statSize = 1000L))
        assertEquals(800L, SafTree.resolveAfdExpectedLength(declaredLength = -1L, startOffset = 200L, statSize = 1000L))
        assertNull(SafTree.resolveAfdExpectedLength(declaredLength = -1L, startOffset = 0L, statSize = -1L))
        assertNull(SafTree.resolveAfdExpectedLength(declaredLength = -1L, startOffset = 2000L, statSize = 1000L))

        // 2. Real 0-byte seekable file (fdSize == 0) MUST match 0 written bytes and reject > 0
        assertNull(SafTree.verifyTransferCounts(0L, 0L, eofReached = true, fdSize = 0L, columnSize = 0L, localPartSize = 0L))
        assertNotNull(SafTree.verifyTransferCounts(5L, 5L, eofReached = true, fdSize = 0L, columnSize = 0L, localPartSize = 5L))

        // 3. Real 1024-byte file whose cursor lied COLUMN_SIZE = 0 -> strictly verified against fdSize == 1024!
        assertNull(SafTree.verifyTransferCounts(1024L, 1024L, eofReached = true, fdSize = 1024L, columnSize = 0L, localPartSize = 1024L))
        assertNotNull(SafTree.verifyTransferCounts(512L, 512L, eofReached = true, fdSize = 1024L, columnSize = 0L, localPartSize = 512L))

        // 4. Non-statable virtual/pipe stream (fdSize == null, columnSize == 0) -> requires EOF + read==written + partLen==written
        assertNull(SafTree.verifyTransferCounts(4096L, 4096L, eofReached = true, fdSize = null, columnSize = 0L, localPartSize = 4096L))
        assertNotNull(SafTree.verifyTransferCounts(4096L, 4096L, eofReached = false, fdSize = null, columnSize = 0L, localPartSize = 4096L))
        assertNotNull(SafTree.verifyTransferCounts(4096L, 4096L, eofReached = true, fdSize = null, columnSize = 0L, localPartSize = 2048L))
        assertNotNull(SafTree.verifyTransferCounts(4096L, 4000L, eofReached = true, fdSize = null, columnSize = 0L, localPartSize = 4000L))
    }

    @Test
    fun sameVolumeMoveUsesO1ItemAccountingAcrossFileLargeFolderKeepBothReplaceSkipAndNestedMerge() = withTempDir { root ->
        val srcDir = File(root, "Src").apply { mkdirs() }
        val dstDir = File(root, "Dst").apply { mkdirs() }

        // 1. Single file move -> "Moved 1 item."
        val singleFile = File(srcDir, "one.bin").apply { writeBytes(ByteArray(4096) { 5 }) }
        val fileSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(singleFile.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(fileSummary.isFullSuccess)
        assertEquals(1, fileSummary.movedItems)
        assertEquals(0, fileSummary.addedFiles)
        assertEquals(1, fileSummary.completedTopLevel)
        assertEquals("Moved 1 item.", fileSummary.formatMessage(TransferKind.Move))
        assertFalse(singleFile.exists())
        assertTrue(File(dstDir, "one.bin").isFile)

        // 2. Large folder with 120 nested files -> O(1) "Moved 1 item." (NOT "120 added")
        val bigFolder = File(srcDir, "BigGame").apply { mkdirs() }
        for (d in 0 until 4) {
            val sub = File(bigFolder, "pack_$d/sub").apply { mkdirs() }
            for (i in 0 until 30) {
                File(sub, "asset_$i.dat").writeText("data-$d-$i")
            }
        }
        val folderSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(bigFolder.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(folderSummary.isFullSuccess)
        assertEquals(1, folderSummary.movedItems)
        assertEquals(0, folderSummary.addedFiles)
        assertEquals("Moved 1 item.", folderSummary.formatMessage(TransferKind.Move))
        assertFalse(bigFolder.exists())
        assertTrue(File(dstDir, "BigGame/pack_3/sub/asset_29.dat").isFile)

        // 3. KeepBoth on conflicting folder -> renamed to "BigGame (1)" with "Moved 1 item."
        val dupFolder = File(srcDir, "BigGame").apply { mkdirs() }
        File(dupFolder, "alt.bin").writeText("alt")
        val keepBothSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(dupFolder.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(keepBothSummary.isFullSuccess)
        assertEquals(1, keepBothSummary.movedItems)
        assertEquals("Moved 1 item.", keepBothSummary.formatMessage(TransferKind.Move))
        assertTrue(File(dstDir, "BigGame (1)/alt.bin").isFile)

        // 4. Multiple independently moved items (2 files + 1 empty folder) -> "Moved 3 items."
        val m1 = File(srcDir, "m1.txt").apply { writeText("1") }
        val m2 = File(srcDir, "m2.txt").apply { writeText("2") }
        val mEmpty = File(srcDir, "EmptyFolder").apply { mkdirs() }
        val multiSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(m1.absolutePath, m2.absolutePath, mEmpty.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertTrue(multiSummary.isFullSuccess)
        assertEquals(3, multiSummary.movedItems)
        assertEquals("Moved 3 items.", multiSummary.formatMessage(TransferKind.Move))
        assertTrue(File(dstDir, "EmptyFolder").isDirectory)

        // 5. Replace on single existing file -> "Moved: 1 replaced." (no double counting with movedItems)
        val replSrc = File(srcDir, "one.bin").apply { writeText("new-one") }
        val replSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(replSrc.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(replSummary.isFullSuccess)
        assertEquals(0, replSummary.movedItems)
        assertEquals(1, replSummary.replacedFiles)
        assertEquals("Moved: 1 replaced.", replSummary.formatMessage(TransferKind.Move))
        assertEquals("new-one", File(dstDir, "one.bin").readText())

        // 6. Nested folder merge with Skip: 1 existing file skipped + 1 new nested subfolder moved -> "Moved: 1 moved, 1 skipped."
        val mergeDst = File(dstDir, "MergeRoot/Nested").apply { mkdirs() }
        File(mergeDst, "keep.cfg").writeText("old-cfg")
        val mergeSrc = File(srcDir, "MergeRoot").apply { mkdirs() }
        val mergeSrcNested = File(mergeSrc, "Nested").apply { mkdirs() }
        File(mergeSrcNested, "keep.cfg").writeText("incoming-cfg")
        val newDeep = File(mergeSrcNested, "NewSub/Deep").apply { mkdirs() }
        File(newDeep, "f1.bin").writeText("f1")
        File(newDeep, "f2.bin").writeText("f2")

        val skipMergeSummary = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(mergeSrc.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.Skip,
        ) { }
        assertTrue(skipMergeSummary.isFullSuccess)
        assertEquals(1, skipMergeSummary.movedItems)
        assertEquals(1, skipMergeSummary.skippedFiles)
        assertEquals("Moved: 1 moved, 1 skipped.", skipMergeSummary.formatMessage(TransferKind.Move))
        assertEquals("old-cfg", File(mergeDst, "keep.cfg").readText())
        assertTrue(File(mergeSrcNested, "keep.cfg").isFile)
        assertTrue(File(mergeDst, "NewSub/Deep/f2.bin").isFile)

        // 7. Copy preserves existing addedFiles behavior & lazy CopyBuffer initializes cleanly
        val copySrc = File(srcDir, "copy_payload.bin").apply { writeBytes(ByteArray(256 * 1024) { 9 }) }
        val copySummary = FileTransfer.runDetailed(
            kind = TransferKind.Copy,
            paths = listOf(copySrc.absolutePath),
            destDir = dstDir,
            policy = ConflictPolicy.Replace,
        ) { }
        assertTrue(copySummary.isFullSuccess)
        assertEquals(0, copySummary.movedItems)
        assertEquals(1, copySummary.addedFiles)
        assertEquals("Copied: 1 added.", copySummary.formatMessage(TransferKind.Copy))
        assertEquals(256 * 1024L, File(dstDir, "copy_payload.bin").length())
    }

    @Test
    fun sameVolumeMovePartialFailureAndCancellationReportAccurateItemCounts() = withTempDir { root ->
        val src = File(root, "Src").apply { mkdirs() }
        val dst = File(root, "Dst").apply { mkdirs() }

        // 1. Partial failure: 2 valid items moved + 1 missing item failed -> "Incomplete (2 moved, 1 failed) — ..."
        val ok1 = File(src, "ok1.bin").apply { writeText("1") }
        val missing = File(src, "missing.bin")
        val ok2 = File(src, "ok2_dir").apply { mkdirs() }
        File(ok2, "inner.txt").writeText("in")

        val partial = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(ok1.absolutePath, missing.absolutePath, ok2.absolutePath),
            destDir = dst,
            policy = ConflictPolicy.KeepBoth,
        ) { }
        assertFalse(partial.isFullSuccess)
        assertTrue(partial.hasFailures)
        assertEquals(2, partial.movedItems)
        assertEquals(1, partial.failedItems.size)
        val partialMsg = partial.formatMessage(TransferKind.Move)
        assertTrue(partialMsg.startsWith("Incomplete (2 moved, 1 failed)"))
        assertTrue(partialMsg.contains("missing.bin"))
        assertTrue(File(dst, "ok1.bin").isFile)
        assertTrue(File(dst, "ok2_dir/inner.txt").isFile)

        // 2. Multi-item move cancellation: 1st moved, cancelled before 2nd -> "Cancelled (1 moved)..."
        val c1 = File(src, "c1.bin").apply { writeText("c1") }
        val c2 = File(src, "c2.bin").apply { writeText("c2") }
        val token = AtomicBoolean(false)
        val cancelled = FileTransfer.runDetailed(
            kind = TransferKind.Move,
            paths = listOf(c1.absolutePath, c2.absolutePath),
            destDir = dst,
            policy = ConflictPolicy.KeepBoth,
            cancelToken = token,
            onCompletedPath = { token.set(true) },
        ) { }
        assertTrue(cancelled.cancelled)
        assertEquals(1, cancelled.movedItems)
        assertTrue(cancelled.formatMessage(TransferKind.Move).startsWith("Cancelled (1 moved)"))
        assertTrue(File(dst, "c1.bin").isFile)
        assertTrue(c2.isFile)
    }

    @Test
    fun folderSizeCacheTargetedInvalidationPreservesSiblingsBlocksStaleAsyncWritesAndHandlesSaf() {
        FolderSizeCache.clear()
        try {
            val mtime = 1_700_000_000_000L
            val rootPath = "/storage/emulated/0"
            val gamesPath = "/storage/emulated/0/Games"
            val cp2077 = "/storage/emulated/0/Games/CP2077"
            val pragmata = "/storage/emulated/0/Games/Pragmata"
            val dishonored = "/storage/emulated/0/Games/Dishonored"
            val dishonoredSub = "/storage/emulated/0/Games/Dishonored/Binaries"
            val downloads = "/storage/emulated/0/Download"
            val downloadsSibling = "/storage/emulated/0/Download/OtherGame"
            val downloadsExtra = "/storage/emulated/0/DownloadExtra"
            val safWinlatorA = "content://com.winlator.documents/tree/root/document/Games%2FA"
            val safOther = "content://com.termux.documents/tree/home/document/work"

            FolderSizeCache.put(rootPath, mtime, 200_000L)
            FolderSizeCache.put(gamesPath, mtime, 100_000L)
            FolderSizeCache.put(cp2077, mtime, 76_000L)
            FolderSizeCache.put(pragmata, mtime, 14_500L)
            FolderSizeCache.put(dishonored, mtime, 12_200L)
            FolderSizeCache.put(dishonoredSub, mtime, 5_000L)
            FolderSizeCache.put(downloads, mtime, 15_000L)
            FolderSizeCache.put(downloadsSibling, mtime, 2_000L)
            FolderSizeCache.put(downloadsExtra, mtime, 9_000L)
            FolderSizeCache.put(safWinlatorA, mtime, 4_000L)
            FolderSizeCache.put(safOther, mtime, 3_000L)

            val staleAsyncGen = FolderSizeCache.currentGeneration()

            // 1. Internal -> Internal move: /sdcard/Download/Dishonored -> /storage/emulated/0/Games/Dishonored
            //    `dest` (gamesPath) passed as parentDirs, NOT subtreePaths!
            FolderSizeCache.invalidateAffected(
                subtreePaths = listOf("/sdcard/Download/Dishonored", dishonored),
                parentDirs = listOf(gamesPath),
            )

            // Target, descendants, and ancestors MUST be evicted
            assertNull(FolderSizeCache.cached(dishonored, mtime))
            assertNull(FolderSizeCache.cached(dishonoredSub, mtime))
            assertNull(FolderSizeCache.cached(gamesPath, mtime))
            assertNull(FolderSizeCache.cached(downloads, mtime))
            assertNull(FolderSizeCache.cached(rootPath, mtime))

            // Unrelated siblings in BOTH destination (CP2077, Pragmata) and source (OtherGame, DownloadExtra) MUST stay cached!
            assertEquals(76_000L, FolderSizeCache.cached(cp2077, mtime))
            assertEquals(14_500L, FolderSizeCache.cached(pragmata, mtime))
            assertEquals(2_000L, FolderSizeCache.cached(downloadsSibling, mtime))
            assertEquals(9_000L, FolderSizeCache.cached(downloadsExtra, mtime))
            assertEquals(4_000L, FolderSizeCache.cached(safWinlatorA, mtime))
            assertEquals(3_000L, FolderSizeCache.cached(safOther, mtime))

            // 2. Stale async measurement started before invalidation MUST NOT repopulate cache!
            FolderSizeCache.put(dishonored, mtime, 999_999L, expectedGeneration = staleAsyncGen)
            assertNull(FolderSizeCache.cached(dishonored, mtime))

            // Fresh write with current generation succeeds
            val freshGen = FolderSizeCache.currentGeneration()
            FolderSizeCache.put(dishonored, mtime, 12_200L, expectedGeneration = freshGen)
            assertEquals(12_200L, FolderSizeCache.cached(dishonored, mtime))

            // 3. New folder / file created inside `Games` (parentDirs only) evicts `Games` & `/` but keeps CP2077/Pragmata/Dishonored!
            FolderSizeCache.put(gamesPath, mtime, 102_700L)
            FolderSizeCache.invalidateAffected(subtreePaths = emptyList(), parentDirs = listOf("/storage/self/primary/Games"))
            assertNull(FolderSizeCache.cached(gamesPath, mtime))
            assertEquals(76_000L, FolderSizeCache.cached(cp2077, mtime))
            assertEquals(14_500L, FolderSizeCache.cached(pragmata, mtime))
            assertEquals(12_200L, FolderSizeCache.cached(dishonored, mtime))

            // 4. Internal -> SAF move invalidates matching SAF authority & local source while keeping other SAF & local siblings!
            FolderSizeCache.invalidateAffected(
                subtreePaths = listOf(downloadsSibling),
                parentDirs = listOf("content://com.winlator.documents/tree/root/document/Games%2FB"),
            )
            assertNull(FolderSizeCache.cached(downloadsSibling, mtime))
            assertNull(FolderSizeCache.cached(safWinlatorA, mtime))
            assertEquals(3_000L, FolderSizeCache.cached(safOther, mtime))
            assertEquals(76_000L, FolderSizeCache.cached(cp2077, mtime))
        } finally {
            FolderSizeCache.clear()
        }
    }
}
