package com.cronosmanager.app.data

object FileSort {

    fun sort(items: List<FileItem>, mode: SortMode, descending: Boolean): List<FileItem> {
        val folders = items
            .filter { it.directory }
            .sortedWith(orderFor(mode, folder = true, descending = descending))
        val files = items
            .filter { !it.directory }
            .sortedWith(orderFor(mode, folder = false, descending = descending))
        return folders + files
    }

    private fun orderFor(mode: SortMode, folder: Boolean, descending: Boolean): Comparator<FileItem> =
        when (mode) {
            SortMode.Name -> if (descending) byName.reversed() else byName
            SortMode.Date -> (if (descending) byDate.reversed() else byDate).then(byName)
            SortMode.Size -> (if (descending) bySize.reversed() else bySize).then(byName)
            SortMode.Type -> if (folder) {
                if (descending) byName.reversed() else byName
            } else {
                (if (descending) byType.reversed() else byType).then(byName)
            }
        }

    private val byName = Comparator<FileItem> { a, b -> naturalCompare(a.name, b.name) }

    private val bySize = Comparator<FileItem> { a, b -> a.size.compareTo(b.size) }

    private val byDate = Comparator<FileItem> { a, b -> a.modified.compareTo(b.modified) }

    private val byType = Comparator<FileItem> { a, b ->
        naturalCompare(extensionOf(a.name), extensionOf(b.name))
    }

    private fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot < 0 || dot == name.lastIndex) "" else name.substring(dot + 1)
    }

    fun naturalCompare(first: String, second: String): Int {
        val lenX = first.length
        val lenY = second.length
        var i = 0
        var j = 0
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
