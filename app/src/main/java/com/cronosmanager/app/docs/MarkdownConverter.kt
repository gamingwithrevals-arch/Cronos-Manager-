package com.cronosmanager.app.docs

import java.io.File

/**
 * Pure-Kotlin GitHub-Flavored Markdown to HTML converter (zero external dependencies).
 * Supports ATX headings, fenced code blocks, blockquotes, horizontal rules, ordered/unordered
 * lists, task lists, GFM tables, inline code, bold, italic, strikethrough, links and images.
 */
object MarkdownConverter {
    private val hrRe = Regex("^([-*_])\\s*\\1\\s*\\1[\\s\\1]*$")
    private val headingRe = Regex("^(#{1,6})\\s+(.*)$")
    private val ulRe = Regex("^[-*+]\\s+")
    private val olRe = Regex("^\\d+\\.\\s+")
    private val tableSepCellRe = Regex("^:?-{2,}:?$")
    private val inlineCodeRe = Regex("`([^`]+)`")
    private val inlineImgRe = Regex("!\\[([^\\]]*)]\\(([^)\\s]+)\\)")
    private val inlineLinkRe = Regex("\\[([^\\]]+)]\\(([^)\\s]+)\\)")
    private val boldStarRe = Regex("\\*\\*([^*]+)\\*\\*")
    private val boldUnderRe = Regex("__([^_]+)__")
    private val strikeRe = Regex("~~([^~]+)~~")
    private val italicRe = Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)")


    fun convert(markdown: String, name: String, baseDir: File? = null): DocResult {
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        val sb = StringBuilder(markdown.length + 512)
        var i = 0
        var inCode = false
        val codeBuf = StringBuilder()

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                if (!inCode) {
                    inCode = true
                    codeBuf.setLength(0)
                } else {
                    inCode = false
                    sb.append("<pre><code>").append(escHtml(codeBuf.toString())).append("</code></pre>\n")
                }
                i++
                continue
            }
            if (inCode) {
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(line)
                i++
                continue
            }
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            if (trimmed.matches(hrRe)) {
                sb.append("<hr>\n")
                i++
                continue
            }
            val hMatch = headingRe.find(trimmed)
            if (hMatch != null) {
                val lvl = hMatch.groupValues[1].length
                val title = hMatch.groupValues[2].trimEnd('#', ' ')
                sb.append("<h").append(lvl).append(">")
                    .append(renderInline(title, baseDir))
                    .append("</h").append(lvl).append(">\n")
                i++
                continue
            }
            if (trimmed.startsWith(">")) {
                val quoteLines = ArrayList<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                    i++
                }
                sb.append("<blockquote><p>")
                    .append(quoteLines.joinToString("<br>") { renderInline(it, baseDir) })
                    .append("</p></blockquote>\n")
                continue
            }
            if (i + 1 < lines.size && line.contains('|') && isTableSeparator(lines[i + 1])) {
                val headers = splitTableRow(line)
                i += 2
                sb.append("<table><thead><tr>")
                headers.forEach { h -> sb.append("<th>").append(renderInline(h, baseDir)).append("</th>") }
                sb.append("</tr></thead><tbody>\n")
                while (i < lines.size && lines[i].contains('|') && lines[i].trim().isNotEmpty()) {
                    val cells = splitTableRow(lines[i])
                    sb.append("<tr>")
                    for (c in 0 until maxOf(headers.size, cells.size)) {
                        val cell = cells.getOrElse(c) { "" }
                        sb.append("<td>").append(renderInline(cell, baseDir)).append("</td>")
                    }
                    sb.append("</tr>\n")
                    i++
                }
                sb.append("</tbody></table>\n")
                continue
            }
            if (ulRe.containsMatchIn(trimmed)) {
                sb.append("<ul>\n")
                while (i < lines.size && ulRe.containsMatchIn(lines[i].trim())) {
                    val itemText = lines[i].trim().replaceFirst(ulRe, "")
                    val rendered = when {
                        itemText.startsWith("[x] ", ignoreCase = true) -> "&#9745; " + renderInline(itemText.drop(4), baseDir)
                        itemText.startsWith("[ ] ") -> "&#9744; " + renderInline(itemText.drop(4), baseDir)
                        else -> renderInline(itemText, baseDir)
                    }
                    sb.append("<li>").append(rendered).append("</li>\n")
                    i++
                }
                sb.append("</ul>\n")
                continue
            }
            if (olRe.containsMatchIn(trimmed)) {
                sb.append("<ol>\n")
                while (i < lines.size && olRe.containsMatchIn(lines[i].trim())) {
                    val itemText = lines[i].trim().replaceFirst(olRe, "")
                    sb.append("<li>").append(renderInline(itemText, baseDir)).append("</li>\n")
                    i++
                }
                sb.append("</ol>\n")
                continue
            }
            val para = ArrayList<String>()
            while (i < lines.size) {
                val cur = lines[i].trim()
                if (cur.isEmpty() || cur.startsWith("#") || cur.startsWith(">") ||
                    cur.startsWith("```") || cur.startsWith("~~~") ||
                    ulRe.containsMatchIn(cur) ||
                    olRe.containsMatchIn(cur)
                ) {
                    break
                }
                para.add(lines[i])
                i++
            }
            if (para.isNotEmpty()) {
                sb.append("<p>").append(para.joinToString("<br>") { renderInline(it, baseDir) }).append("</p>\n")
            }
        }
        if (inCode && codeBuf.isNotEmpty()) {
            sb.append("<pre><code>").append(escHtml(codeBuf.toString())).append("</code></pre>\n")
        }

        val pageTitle = name.substringBeforeLast('.').ifBlank { name }
        return DocResult(DocKind.MARKDOWN, pageTitle, listOf(DocPage(pageTitle, sb.toString())))
    }

    private fun isTableSeparator(line: String): Boolean {
        val t = line.trim().trim('|')
        if (t.isEmpty() || !t.contains('-')) return false
        return t.split('|').all { cell -> cell.trim().matches(tableSepCellRe) }
    }

    private fun splitTableRow(line: String): List<String> =
        line.trim().trim('|').split('|').map { it.trim() }

    private fun renderInline(raw: String, baseDir: File?): String {
        var s = escHtml(raw)
        s = inlineCodeRe.replace(s) { "<code>${it.groupValues[1]}</code>" }
        s = inlineImgRe.replace(s) { m ->
            val alt = m.groupValues[1]
            val src = resolveTarget(m.groupValues[2], baseDir)
            if (src != null) "<img src=\"$src\" alt=\"$alt\">" else "[$alt]"
        }
        s = inlineLinkRe.replace(s) { m ->
            val label = m.groupValues[1]
            val href = resolveTarget(m.groupValues[2], baseDir)
            if (href != null) "<a href=\"$href\">$label</a>" else label
        }
        s = boldStarRe.replace(s) { "<strong>${it.groupValues[1]}</strong>" }
        s = boldUnderRe.replace(s) { "<strong>${it.groupValues[1]}</strong>" }
        s = strikeRe.replace(s) { "<del>${it.groupValues[1]}</del>" }
        s = italicRe.replace(s) { "<em>${it.groupValues[1]}</em>" }
        return s
    }

    private fun resolveTarget(rawHref: String, baseDir: File?): String? {
        val href = rawHref.trim()
        if (href.startsWith("http://", true) || href.startsWith("https://", true) ||
            href.startsWith("mailto:", true) || href.startsWith("#")
        ) {
            return href
        }
        if (baseDir != null && !href.contains("://") && !href.startsWith("javascript:", true)) {
            val resolved = runCatching { File(baseDir, href).canonicalFile }.getOrNull()
            if (resolved != null && resolved.exists()) {
                return "file://${resolved.absolutePath}"
            }
        }
        return null
    }

    private fun escHtml(s: String): String = buildString(s.length + 8) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }
}
