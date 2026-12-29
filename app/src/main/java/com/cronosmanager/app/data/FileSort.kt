package com.cronosmanager.app.data

object FileSort {

    fun sort(items: List<FileItem>, mode: SortMode, descending: Boolean): List<FileItem> {
        val count = items.size
        if (count <= 1) return items.toList()
        var dirCount = 0
        for (item in items) {
            if (item.directory) dirCount++
        }
        if (dirCount == 0) {
            val files = ArrayList<FileItem>(items)
            files.sortWith(orderFor(mode, folder = false, descending = descending))
            return files
        }
        if (dirCount == count) {
            val folders = ArrayList<FileItem>(items)
            folders.sortWith(orderFor(mode, folder = true, descending = descending))
            return folders
        }
        val folders = ArrayList<FileItem>(dirCount)
        val files = ArrayList<FileItem>(count - dirCount)
        for (item in items) {
            if (item.directory) folders.add(item) else files.add(item)
        }
        if (folders.size > 1) folders.sortWith(orderFor(mode, folder = true, descending = descending))
        if (files.size > 1) files.sortWith(orderFor(mode, folder = false, descending = descending))
        val result = ArrayList<FileItem>(count)
        result.addAll(folders)
        result.addAll(files)
        return result
    }

    private fun orderFor(mode: SortMode, folder: Boolean, descending: Boolean): Comparator<FileItem> =
        when (mode) {
            SortMode.Name -> if (descending) byNameDesc else byName
            SortMode.Date -> if (descending) byDateDesc else byDateAsc
            SortMode.Size -> if (descending) bySizeDesc else bySizeAsc
            SortMode.Type -> if (folder) {
                if (descending) byNameDesc else byName
            } else {
                if (descending) byTypeDesc else byTypeAsc
            }
        }

    private val byName = Comparator<FileItem> { a, b -> naturalCompare(a.name, b.name) }
    private val byNameDesc = byName.reversed()

    private val bySize = Comparator<FileItem> { a, b -> a.size.compareTo(b.size) }
    private val bySizeAsc = bySize.then(byName)
    private val bySizeDesc = bySize.reversed().then(byName)

    private val byDate = Comparator<FileItem> { a, b -> a.modified.compareTo(b.modified) }
    private val byDateAsc = byDate.then(byName)
    private val byDateDesc = byDate.reversed().then(byName)

    private val byType = Comparator<FileItem> { a, b ->
        naturalCompareSlice(a.name, extensionStart(a.name), b.name, extensionStart(b.name))
    }
    private val byTypeAsc = byType.then(byName)
    private val byTypeDesc = byType.reversed().then(byName)

    private fun extensionStart(name: String): Int {
        val dot = name.lastIndexOf('.')
        return if (dot < 0 || dot == name.lastIndex) name.length else dot + 1
    }

    fun naturalCompare(first: String, second: String): Int =
        naturalCompareSlice(first, 0, second, 0)

    fun naturalCompareSlice(first: String, startFirst: Int, second: String, startSecond: Int): Int {
        val lenX = first.length
        val lenY = second.length
        var i = startFirst
        var j = startSecond
        while (i < lenX && j < lenY) {
            val cx = first[i]
            val cy = second[j]
            if (cx in '0'..'9' && cy in '0'..'9') {
                val startX = i
                while (i < lenX && first[i] in '0'..'9') i++
                val startY = j
                while (j < lenY && second[j] in '0'..'9') j++
                var nzX = startX
                while (nzX < i && first[nzX] == '0') nzX++
                var nzY = startY
                while (nzY < j && second[nzY] == '0') nzY++
                val sigLenX = i - nzX
                val sigLenY = j - nzY
                if (sigLenX != sigLenY) return sigLenX.compareTo(sigLenY)
                for (k in 0 until sigLenX) {
                    val dx = first[nzX + k]
                    val dy = second[nzY + k]
                    if (dx != dy) return dx.compareTo(dy)
                }
            } else {
                val lx = cx.lowercaseChar()
                val ly = cy.lowercaseChar()
                if (lx != ly) return lx.compareTo(ly)
                i++
                j++
            }
        }
        return (lenX - i).compareTo(lenY - j)
    }
}
