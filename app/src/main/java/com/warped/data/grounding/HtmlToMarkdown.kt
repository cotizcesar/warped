package com.warped.data.grounding

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * WebFetch parity (quick task 20260928): Jsoup parse-only HTML→markdown
 * converter, zero new dependencies (no Turndown on JVM).
 *
 * Mirrors OpenCode `webfetch.ts` converter rules: ATX headings, fenced code,
 * `-` bullets, strips script/style/meta/link (plus a small superset of
 * layout/chrome tags). Text-mode parity: script/style/noscript/iframe/object/
 * embed content never leaks into output.
 *
 * Pipeline: Jsoup.parse(html, url) — parse-only, NEVER connect() — strip
 * chrome tags, walk the body tree emitting markdown blocks, then normalize
 * lines (trim/drop-blank, collapse 3+ newlines) and truncate at a line
 * boundary with the shared "… [truncated]" marker at the caller [budget].
 *
 * Returns "" when nothing usable so the caller falls back to
 * [HtmlToTextExtractor]. Pure Kotlin — no Android imports, JVM unit-testable.
 */
object HtmlToMarkdown {

    private const val MAX_DEPTH = 64

    fun convert(html: String, url: String, budget: Int): String {
        if (html.isBlank()) return ""
        val safeBudget = budget.coerceAtLeast(HtmlToTextExtractor.TRUNCATION_MARKER.length + 1)
        val doc = try {
            Jsoup.parse(html, url)
        } catch (_: Exception) {
            return ""
        }
        doc.select(
            "script, style, noscript, iframe, object, embed, nav, footer, aside, form, meta, link"
        ).remove()
        val title = doc.title().trim()
        val body = doc.body()
        val out = StringBuilder()
        for (child in body.children()) {
            renderBlock(child, out)
        }
        // Fallback: body with no element children (bare text) — keep it.
        if (out.isBlank()) {
            val bare = body.text().trim()
            if (bare.isNotEmpty()) out.append(bare).append("\n")
        }
        var text = normalize(out.toString())
        if (title.isNotEmpty()) {
            text = normalize("$title\n$text")
        }
        if (text.isBlank()) return ""
        if (text.length > safeBudget) {
            text = truncateAtLineBoundary(
                text,
                safeBudget - HtmlToTextExtractor.TRUNCATION_MARKER.length - 1
            ) + "\n" + HtmlToTextExtractor.TRUNCATION_MARKER
        }
        return text.trim().takeIf { it.isNotEmpty() } ?: ""
    }

    private fun normalize(text: String): String {
        val lines = text.split("\n").map { it.trimEnd() }
        // Keep leading structure but drop blank runs down to single blanks.
        val kept = lines.map { it.trim() }.filter { it.isNotEmpty() }
        return Regex("\n{3,}").replace(kept.joinToString("\n"), "\n\n").trim()
    }

    private fun truncateAtLineBoundary(text: String, budget: Int): String {
        if (text.length <= budget) return text
        val lastNewline = text.lastIndexOf('\n', budget)
        return if (lastNewline > 0) text.take(lastNewline) else text.take(budget)
    }

    private fun renderBlock(el: Element, out: StringBuilder, depth: Int = 0) {
        if (depth >= MAX_DEPTH) {
            val t = el.text().trim()
            if (t.isNotEmpty()) out.append(t).append("\n\n")
            return
        }
        when (el.tagName().lowercase()) {
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val level = el.tagName()[1].digitToInt()
                out.append("#".repeat(level)).append(" ").append(inlineText(el, depth + 1).trim()).append("\n\n")
            }
            "p", "div", "section", "article", "header", "main" -> {
                // Recurse so nested lists/tables/headings keep structure;
                // plain inline content falls back to a paragraph.
                val childBlocks = el.children()
                if (childBlocks.isEmpty()) {
                    val t = inlineText(el, depth + 1).trim()
                    if (t.isNotEmpty()) out.append(t).append("\n\n")
                } else {
                    val inline = StringBuilder()
                    for (child in childBlocks) {
                        if (isBlockTag(child.tagName())) {
                            if (inline.isNotBlank()) {
                                out.append(inline.toString().trim()).append("\n\n")
                                inline.clear()
                            }
                            renderBlock(child, out, depth + 1)
                        } else {
                            appendInline(child, inline, depth + 1)
                        }
                    }
                    if (inline.isNotBlank()) out.append(inline.toString().trim()).append("\n\n")
                    // Bare text nodes directly under the container.
                    val own = el.ownText().trim()
                    if (own.isNotEmpty() && out.isEmpty()) out.append(own).append("\n\n")
                }
            }
            "ul" -> {
                for (li in el.children()) {
                    if (li.tagName().equals("li", ignoreCase = true)) {
                        out.append("- ").append(inlineText(li, depth + 1).trim()).append("\n")
                    }
                }
                out.append("\n")
            }
            "ol" -> {
                var n = 1
                for (li in el.children()) {
                    if (li.tagName().equals("li", ignoreCase = true)) {
                        out.append("${n++}. ").append(inlineText(li, depth + 1).trim()).append("\n")
                    }
                }
                out.append("\n")
            }
            "li" -> out.append("- ").append(inlineText(el, depth + 1).trim()).append("\n\n")
            "pre" -> {
                val code = el.selectFirst("code") ?: el
                val lang = languageHint(code)
                val raw = code.wholeText().trim('\n')
                out.append("```").append(lang).append("\n")
                    .append(raw.trim()).append("\n```\n\n")
            }
            "table" -> renderTable(el, out, depth + 1)
            "blockquote" -> {
                val t = inlineText(el, depth + 1).trim()
                if (t.isNotEmpty()) {
                    for (line in t.split("\n")) {
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) out.append("> ").append(trimmed).append("\n")
                    }
                    out.append("\n")
                }
            }
            "hr" -> out.append("---\n\n")
            "img" -> {
                val alt = el.attr("alt").trim()
                if (alt.isNotEmpty()) out.append(alt).append("\n\n")
            }
            "br" -> out.append("\n")
            // Phrasing content as a direct body/block child (e.g. adjacent
            // `<a>` elements): preserve link targets, don't unwrap to text.
            "a" -> {
                val rendered = renderLink(el, depth + 1)
                if (rendered.isNotEmpty()) out.append(rendered).append("\n\n")
            }
            "span", "code", "b", "strong", "i", "em", "small", "label" -> {
                val t = inlineText(el, depth + 1).trim()
                if (t.isNotEmpty()) out.append(t).append("\n\n")
            }
            else -> {
                // Unknown/span containers: recurse into block children,
                // otherwise emit inline text.
                val blocks = el.children().filter { isBlockTag(it.tagName()) }
                if (blocks.isEmpty()) {
                    val t = inlineText(el, depth + 1).trim()
                    if (t.isNotEmpty()) out.append(t).append("\n\n")
                } else {
                    for (child in el.children()) renderBlockOrInline(child, out, depth + 1)
                }
            }
        }
    }

    private fun renderBlockOrInline(el: Element, out: StringBuilder, depth: Int) {
        if (isBlockTag(el.tagName())) renderBlock(el, out, depth)
        else {
            val t = inlineText(el, depth + 1).trim()
            if (t.isNotEmpty()) out.append(t).append("\n\n")
        }
    }

    private fun isBlockTag(tag: String): Boolean = when (tag.lowercase()) {
        "h1", "h2", "h3", "h4", "h5", "h6", "p", "div", "ul", "ol", "li",
        "pre", "table", "blockquote", "hr", "section", "article", "header", "main" -> true
        else -> false
    }

    private fun languageHint(code: Element): String {
        for (cls in code.className().split(" ")) {
            val c = cls.trim()
            if (c.startsWith("language-", ignoreCase = true)) {
                return c.substringAfter("-").trim().takeWhile { it.isLetterOrDigit() || it == '-' || it == '+' }
            }
        }
        return ""
    }

    private fun renderTable(table: Element, out: StringBuilder, depth: Int) {
        val rows = table.select("tr")
        if (rows.isEmpty()) return
        val cells = rows.map { row ->
            row.select("th, td").map { inlineText(it, depth + 1).trim().replace("|", "\\|") }
        }.filter { it.isNotEmpty() }
        if (cells.isEmpty()) return
        val width = cells.maxOf { it.size }
        val norm = cells.map { row ->
            if (row.size < width) row + List(width - row.size) { "" } else row
        }
        out.append("| ").append(norm.first().joinToString(" | ")).append(" |\n")
        out.append("| ").append(List(width) { "---" }.joinToString(" | ")).append(" |\n")
        for (row in norm.drop(1)) {
            out.append("| ").append(row.joinToString(" | ")).append(" |\n")
        }
        out.append("\n")
    }

    /** `[text](url)` for http(s) targets, bare text otherwise. Shared by
     * inline rendering and top-level `<a>` blocks. */
    private fun renderLink(el: Element, depth: Int): String {
        val text = inlineText(el, depth + 1).trim()
        if (text.isEmpty()) return ""
        val href = el.attr("href").trim()
        return if (href.startsWith("http://", ignoreCase = true) ||
            href.startsWith("https://", ignoreCase = true)
        ) {
            "[$text]($href)"
        } else {
            // Non-http(s) scheme (javascript:/data:/...): emit visible
            // text unwrapped — never a clickable target.
            text
        }
    }

    /** Inline markdown for phrasing content: bold/italic/links/images. */
    private fun inlineText(el: Element, depth: Int = 0): String {
        if (depth >= MAX_DEPTH) return el.text()
        val sb = StringBuilder()
        for (node in el.childNodes()) appendInline(node, sb, depth + 1)
        return sb.toString().replace(Regex("[ \\t]+"), " ")
    }

    private fun appendInline(node: Node, sb: StringBuilder, depth: Int) {
        if (depth >= MAX_DEPTH) {
            when (node) {
                is TextNode -> sb.append(node.text())
                is Element -> sb.append(node.text())
            }
            return
        }
        when (node) {
            is TextNode -> sb.append(node.text())
            is Element -> when (node.tagName().lowercase()) {
                "b", "strong" -> sb.append("**").append(inlineText(node, depth + 1).trim()).append("**")
                "i", "em" -> sb.append("*").append(inlineText(node, depth + 1).trim()).append("*")
                "code" -> sb.append("`").append(node.text().trim()).append("`")
                "a" -> {
                    val rendered = renderLink(node, depth + 1)
                    if (rendered.isNotEmpty()) sb.append(rendered)
                }
                "img" -> {
                    val alt = node.attr("alt").trim()
                    if (alt.isNotEmpty()) sb.append(alt)
                }
                "br" -> sb.append("\n")
                else -> sb.append(inlineText(node, depth + 1))
            }
        }
    }
}
