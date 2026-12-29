package com.cronosmanager.app.data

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
}
