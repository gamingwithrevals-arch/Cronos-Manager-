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

    @Test
    fun zeroAllocationTypeSortMatchesReferenceAcrossAll42EdgeCasesAnd1764Pairs() {
        val names = listOf(
            "",
            ".",
            "..",
            "...",
            ".a",
            ".gitignore",
            ".env",
            ".001",
            "a.",
            "a..",
            "README",
            "readme",
            "Makefile",
            "a.txt",
            "a.TXT",
            "b.Txt",
            "a.tar.gz",
            "a.tar.xz",
            "game.part1.rar",
            "game.part02.rar",
            "game.part10.rar",
            "split.001",
            "split.01",
            "split.2",
            "split.10",
            "file.000",
            "file.0",
            "file.00",
            "café.txt",
            "cafe.txt",
            "α.β",
            "α.Β",
            "日本語.zip",
            "🚀.7z",
            "a.z01",
            "a.z2",
            "a.z10",
            "a.Z01",
            "com.openai.chatgpt",
            "123.456",
            "001.002",
            "1.2",
        )
        assertEquals(42, names.size)

        fun refExtensionOf(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot < 0 || dot == name.lastIndex) "" else name.substring(dot + 1)
        }
        fun extStart(name: String): Int {
            val dot = name.lastIndexOf('.')
            return if (dot < 0 || dot == name.lastIndex) name.length else dot + 1
        }

        // 1. Exhaustive pairwise comparator equivalence across all 42 * 42 = 1,764 ordered pairs
        var pairsChecked = 0
        for (x in names) {
            for (y in names) {
                val expected = FileSort.naturalCompare(refExtensionOf(x), refExtensionOf(y))
                val actual = FileSort.naturalCompareSlice(x, extStart(x), y, extStart(y))
                assertEquals("Pair mismatch for ($x, $y)", expected, actual)
                pairsChecked++
            }
        }
        assertEquals(1764, pairsChecked)

        // 2. Full SortMode.Type ordering equivalence in both ascending & descending directions
        val items = names.mapIndexed { idx, n -> item(n, size = idx.toLong(), modified = idx.toLong()) }
        val refByName = Comparator<FileItem> { a, b -> FileSort.naturalCompare(a.name, b.name) }
        val refByType = Comparator<FileItem> { a, b -> FileSort.naturalCompare(refExtensionOf(a.name), refExtensionOf(b.name)) }

        for (descending in listOf(false, true)) {
            val expected = ArrayList(items).apply {
                sortWith(if (descending) refByType.reversed().then(refByName) else refByType.then(refByName))
            }
            val actual = FileSort.sort(items, SortMode.Type, descending = descending)
            assertEquals(
                "Type sort mismatch (descending=$descending)",
                expected.map { it.name },
                actual.map { it.name },
            )
        }
    }
}
