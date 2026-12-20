package com.deltaapps.gitstore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import com.deltaapps.gitstore.data.AppExtras
import com.deltaapps.gitstore.data.StoreApp
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

object Fmt {
    private fun one(d: Double): String = String.format(Locale.US, "%.1f", d).removeSuffix(".0")

    fun compact(n: Int): String = when {
        n < 1000 -> "$n"
        n < 1_000_000 -> one(n / 1000.0) + "K"
        else -> one(n / 1_000_000.0) + "M"
    }

    fun sizeParts(bytes: Long): Pair<String, String> = when {
        bytes >= 1L shl 30 -> one(bytes / 1073741824.0) to "GB"
        bytes >= 1L shl 20 -> one(bytes / 1048576.0) to "MB"
        else -> one(max(bytes, 1L) / 1024.0) to "KB"
    }

    fun size(bytes: Long): String = sizeParts(bytes).let { "${it.first} ${it.second}" }

    private fun instant(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() }

    /** "3d", "2w", "5mo" … */
    fun ageShort(iso: String?): String {
        val i = instant(iso) ?: return "—"
        val d = Duration.between(i, Instant.now())
        val days = d.toDays()
        return when {
            d.toMinutes() < 60 -> "${max(1, d.toMinutes())}m"
            d.toHours() < 24 -> "${d.toHours()}h"
            days < 7 -> "${days}d"
            days < 30 -> "${days / 7}w"
            days < 365 -> "${days / 30}mo"
            else -> "${days / 365}y"
        }
    }

    fun ago(iso: String?): String = ageShort(iso).let { if (it == "—") it else "$it ago" }

    fun date(iso: String?): String = instant(iso)?.let {
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()).withZone(ZoneId.systemDefault()).format(it)
    } ?: "—"

    fun version(tag: String): String = tag.trim().removePrefix("v").removePrefix("V").trim()
}

fun StoreApp.displayName(extras: AppExtras?): String = extras?.title ?: fallbackName

/** Turns GitHub markdown (release notes, READMEs) into styled text. */
object Markdown {
    private val HEADING = Regex("""^(#{1,6})\s+(.*?)\s*#*$""")
    private val BULLET = Regex("""^(\s*)[-*+]\s+(?:\[([ xX])]\s+)?(.*)$""")
    private val NUMBERED = Regex("""^(\s*)(\d+)[.)]\s+(.*)$""")
    private val QUOTE = Regex("""^>\s?(.*)$""")
    private val RULE = Regex("""^(?:-{3,}|\*{3,}|_{3,})$""")
    private val TABLE_SEP = Regex("""^\|?\s*:?-{2,}.*$""")
    private val INLINE = Regex(
        """\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`|\[([^\]]+)]\(([^)\s]+)(?:\s+"[^"]*")?\)|(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])|(https?://[^\s)<>]+)""",
    )

    // Compiled once: building these on every call was a large part of rendering time.
    private val HTML_COMMENT = Regex("<!--[\\s\\S]*?-->")
    private val HTML_BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val HTML_H = Regex("<h[1-6][^>]*>", RegexOption.IGNORE_CASE)
    private val HTML_BLOCK_END = Regex("</(p|div|h[1-6]|li|ul|ol|details|summary|table|tr)>", RegexOption.IGNORE_CASE)
    private val HTML_LI = Regex("<li[^>]*>", RegexOption.IGNORE_CASE)
    private val HTML_CELL = Regex("<td[^>]*>|<th[^>]*>", RegexOption.IGNORE_CASE)
    private val HTML_TAG = Regex("<[^>]+>")

    private fun preprocess(md: String): String = md
        .replace("\r\n", "\n")
        .replace(HTML_COMMENT, "")
        .replace(HTML_BR, "\n")
        .replace(HTML_H, "\n### ")
        .replace(HTML_BLOCK_END, "\n")
        .replace(HTML_LI, "\n- ")
        .replace(HTML_CELL, " ")
        .replace(HTML_TAG, "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")

    fun render(md: String, link: Color, code: Color): AnnotatedString {
        val linkStyles = TextLinkStyles(SpanStyle(color = link))
        val out = buildAnnotatedString {
            var inFence = false
            var pendingBlank = false
            var needNewline = false

            fun newline() {
                if (needNewline) append('\n')
                needNewline = false
            }

            fun inline(s: String) {
                var last = 0
                for (m in INLINE.findAll(s)) {
                    append(s.substring(last, m.range.first))
                    val g = m.groups
                    when {
                        g[1] != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { inline(g[1]!!.value) }
                        g[2] != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { inline(g[2]!!.value) }
                        g[3] != null -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = code)) {
                            append(g[3]!!.value)
                        }
                        g[4] != null -> withLink(LinkAnnotation.Url(g[5]!!.value, linkStyles)) { append(g[4]!!.value) }
                        g[6] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(g[6]!!.value) }
                        g[7] != null -> {
                            val url = g[7]!!.value.trimEnd('.', ',', ';', ':')
                            withLink(LinkAnnotation.Url(url, linkStyles)) { append(prettyUrl(url)) }
                            append(g[7]!!.value.substring(url.length))
                        }
                    }
                    last = m.range.last + 1
                }
                append(s.substring(last))
            }

            for (raw in preprocess(md).lines()) {
                val line = raw.trimEnd()
                val t = line.trim()
                if (t.startsWith("```") || t.startsWith("~~~")) {
                    inFence = !inFence
                    continue
                }
                if (inFence) {
                    newline()
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9.em)) { append(line) }
                    needNewline = true
                    continue
                }
                if (t.isEmpty()) {
                    pendingBlank = true
                    continue
                }
                if (RULE.matches(t) || (t.contains('|') && TABLE_SEP.matches(t) && t.all { it in "|-: " })) continue

                newline()
                if (pendingBlank && length > 0) append('\n')
                pendingBlank = false

                HEADING.matchEntire(t)?.let { m ->
                    val level = m.groupValues[1].length
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = if (level <= 2) 1.15.em else 1.05.em)) {
                        inline(m.groupValues[2])
                    }
                    return@let
                } ?: BULLET.matchEntire(line)?.let { m ->
                    val depth = m.groupValues[1].length / 2
                    append("    ".repeat(depth))
                    append(
                        when (m.groupValues[2]) {
                            "" -> if (depth == 0) "•  " else "◦  "
                            " " -> "☐  "
                            else -> "☑  "
                        },
                    )
                    inline(m.groupValues[3])
                } ?: NUMBERED.matchEntire(line)?.let { m ->
                    append("    ".repeat(m.groupValues[1].length / 3))
                    append("${m.groupValues[2]}.  ")
                    inline(m.groupValues[3])
                } ?: QUOTE.matchEntire(t)?.let { m ->
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(m.groupValues[1]) }
                } ?: run {
                    if (t.startsWith("|")) {
                        inline(t.split('|').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("   ·   "))
                    } else {
                        inline(t)
                    }
                }
                needNewline = true
            }
        }
        // Trim trailing whitespace.
        var end = out.length
        while (end > 0 && out.text[end - 1].isWhitespace()) end--
        return out.subSequence(0, end)
    }

    private val COMPARE_URL = Regex("""github\.com/[^/]+/[^/]+/compare/(.+)$""")

    private fun prettyUrl(url: String): String {
        val compare = COMPARE_URL.find(url)
        if (compare != null) return compare.groupValues[1]
        return url.removePrefix("https://").removePrefix("http://").removeSuffix("/")
    }
}

/** Rendered markdown, kept across list items scrolling in and out of view. */
private val markdownCache = android.util.LruCache<Pair<String, Boolean>, AnnotatedString>(96)

@Composable
fun rememberMarkdown(md: String): AnnotatedString {
    val c = Store.colors
    return remember(md, c.dark) {
        val key = md to c.dark
        markdownCache.get(key) ?: Markdown.render(md, c.accent, c.fill).also { markdownCache.put(key, it) }
    }
}
