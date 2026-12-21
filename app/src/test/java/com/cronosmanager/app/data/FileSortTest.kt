package com.cronosmanager.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSortTest {

    private fun item(
        name: String,
        directory: Boolean = false,
        size: Long = 0L,
        modified: Long = 0L,
    ) = FileItem(
        name = name,
        path = "/storage/emulated/0/$name",
        directory = directory,
        size = size,
        modified = modified,
        archive = false,
    )

    @Test
    fun naturalCompareOrdersNumericSuffixesNaturally() {
        assertTrue(FileSort.naturalCompare("part2.zip", "part10.zip") < 0)
        assertTrue(FileSort.naturalCompare("Part002.zip", "part10.zip") < 0)
        assertEquals(0, FileSort.naturalCompare("Game_1.7z", "game_01.7z"))
    }

    @Test
    fun foldersAlwaysStayAboveFiles() {
        val input = listOf(
            item("alpha.txt", directory = false, size = 100),
            item("Zebra", directory = true),
            item("beta.zip", directory = false, size = 50),
            item("ArchiveDir", directory = true),
        )
        val sortedAsc = FileSort.sort(input, SortMode.Name, descending = false)
        assertEquals(listOf("ArchiveDir", "Zebra", "alpha.txt", "beta.zip"), sortedAsc.map { it.name })

        val sortedDesc = FileSort.sort(input, SortMode.Name, descending = true)
        assertEquals(listOf("Zebra", "ArchiveDir", "beta.zip", "alpha.txt"), sortedDesc.map { it.name })
    }

    @Test
    fun sortsBySizeDateAndExtensionAccurately() {
        val input = listOf(
            item("c.zip", size = 300, modified = 1000),
            item("a.7z", size = 100, modified = 3000),
            item("b.rar", size = 200, modified = 2000),
        )
        assertEquals(
            listOf("a.7z", "b.rar", "c.zip"),
            FileSort.sort(input, SortMode.Size, descending = false).map { it.name },
        )
        assertEquals(
            listOf("a.7z", "b.rar", "c.zip"),
            FileSort.sort(input, SortMode.Date, descending = true).map { it.name },
        )
        assertEquals(
            listOf("a.7z", "b.rar", "c.zip"),
            FileSort.sort(input, SortMode.Type, descending = false).map { it.name },
        )
    }
}
