package com.deltaapps.gitstore.data

import android.net.Uri
import android.os.Build

data class ParsedReadme(
    val title: String?,
    val iconUrl: String?,
    val screenshots: List<Screenshot>,
    val body: String,
)

/** Pulls the app icon, screenshots and description out of a README. */
object ReadmeParser {
    private val IC = RegexOption.IGNORE_CASE
    private val MD_IMAGE = Regex("""!\[([^\]]*)]\(\s*<?([^)\s>]+)>?(?:\s+["'][^"']*["'])?\s*\)""")
    private val HTML_IMG = Regex("""<img\b[^>]*>""", IC)
    private val SRC = Regex("""\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", IC)
    private val ALT = Regex("""\balt\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", IC)
    private val H1_MD = Regex("""^\s{0,3}#\s+(.+?)\s*#*\s*$""", RegexOption.MULTILINE)
    private val H1_HTML = Regex("""<h1[^>]*>([\s\S]*?)</h1>""", IC)
    private val MOBILE = Regex("android|mobile|phone|portrait", IC)
    private val ICONISH = Regex("""(^|[^a-z])(icon|logo|appicon|app-icon)([^a-z]|$)""", IC)
    private val GITHUB_BLOB = Regex("""^https?://github\.com/([^/]+)/([^/]+)/(?:blob|raw)/([^?#]+)""", IC)

    private val BADGE_MARKERS = listOf(
        "shields.io", "badgen.net", "badge.fury.io", "travis-ci", "circleci.com", "codecov.io",
        "coveralls.io", "api.netlify.com", "codacy.com", "sonarcloud.io", "snyk.io", "gitter.im",
        "ko-fi.com/img", "buymeacoffee.com", "liberapay.com", "/badge", "badge.svg", "/workflows/",
        "visitor-badge", "hits.seeyoufarm", "komarev.com", "github-readme-stats", "get-it-on",
        "get_it_on", "f-droid.org/badge", "play.google.com/intl", "starchart.cc", "star-history.com",
        "contrib.rocks", "img.youtube.com",
    )

    fun parse(md: String, owner: String, repo: String, branch: String, dir: String): ParsedReadme {
        data class Img(val pos: Int, val url: String, val alt: String)

        val found = mutableListOf<Img>()
        MD_IMAGE.findAll(md).forEach { m ->
            resolve(m.groupValues[2], owner, repo, branch, dir)?.let { found += Img(m.range.first, it, m.groupValues[1]) }
        }
        HTML_IMG.findAll(md).forEach { m ->
            val src = attr(SRC, m.value) ?: return@forEach
            resolve(src, owner, repo, branch, dir)?.let { found += Img(m.range.first, it, attr(ALT, m.value).orEmpty()) }
        }
        val images = found.sortedBy { it.pos }.filterNot { isBadge(it.url, it.alt) }.distinctBy { it.url }

        fun fileName(u: String) = u.substringBefore('?').substringAfterLast('/')
        fun looksLikeIcon(i: Img) = ICONISH.containsMatchIn(i.alt) || ICONISH.containsMatchIn(fileName(i.url))
        val icon = images.take(4).firstOrNull { looksLikeIcon(it) && !it.alt.contains("screenshot", true) }

        val screenshots = images
            .filter { it != icon && !ICONISH.containsMatchIn(fileName(it.url)) }
            .map { Screenshot(it.url, it.alt, MOBILE.containsMatchIn(it.url + " " + it.alt)) }
            .sortedByDescending { it.mobile } // stable: phone shots first, original order kept

        return ParsedReadme(title(md), icon?.url, screenshots, cleanBody(md))
    }

    private fun attr(re: Regex, tag: String): String? =
        re.find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

    private fun title(md: String): String? {
        val html = H1_HTML.find(md)?.groupValues?.get(1)
        val mdH1 = H1_MD.find(md)?.groupValues?.get(1)
        val candidates = listOfNotNull(
            html?.let { it to md.indexOf(it) },
            mdH1?.let { it to md.indexOf(it) },
        ).sortedBy { it.second }
        val raw = candidates.firstOrNull()?.first ?: return null
        val clean = raw
            .replace(Regex("<[^>]+>"), "")
            .replace(MD_IMAGE, "")
            .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
            .replace(Regex("[*_`]"), "")
            .replace("&amp;", "&")
            .trim()
        return clean.takeIf { it.isNotEmpty() && it.length <= 40 }
    }

    private fun cleanBody(md: String): String {
        var s = md.replace(Regex("<!--[\\s\\S]*?-->"), "")
        s = s.replace(Regex("""\[\s*!\[[^\]]*]\([^)]*\)\s*]\([^)]*\)"""), "")
        s = s.replace(MD_IMAGE, "")
        s = s.replace(Regex("""<a\b[^>]*>\s*(?:<img\b[^>]*>\s*)+</a>""", IC), "")
        s = s.replace(HTML_IMG, "")
        s = H1_HTML.find(s)?.let { s.removeRange(it.range) } ?: s
        s = H1_MD.find(s)?.takeIf { it.range.first < 800 }?.let { s.removeRange(it.range) } ?: s
        s = s.replace(Regex("""\[\s*]\([^)]*\)"""), "")
        s = s.lines().filterNot { line ->
            line.contains('|') && line.all { it == '|' || it == ' ' || it == '-' || it == ':' }
        }.joinToString("\n")
        s = s.replace(Regex("""<p[^>]*>\s*</p>""", IC), "")
        return s.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun resolve(raw: String, owner: String, repo: String, branch: String, dir: String): String? {
        var u = raw.trim().replace("&amp;", "&")
        if (u.isEmpty() || u.startsWith("data:") || u.startsWith("#")) return null
        if (u.startsWith("//")) u = "https:$u"
        if (u.startsWith("http://") || u.startsWith("https://")) {
            GITHUB_BLOB.find(u)?.let { m ->
                val (o, r, rest) = m.destructured
                return "https://raw.githubusercontent.com/$o/$r/$rest"
            }
            return u
        }
        val path = if (u.startsWith("/")) u.trimStart('/') else normalize(dir + u.removePrefix("./"))
        return rawUrl(owner, repo, branch, path.substringBefore('#'))
    }

    private fun normalize(path: String): String {
        val out = ArrayDeque<String>()
        path.split('/').forEach { seg ->
            when (seg) {
                "", "." -> Unit
                ".." -> out.removeLastOrNull()
                else -> out.addLast(seg)
            }
        }
        return out.joinToString("/")
    }

    private fun isBadge(url: String, alt: String): Boolean {
        val l = url.lowercase()
        if (BADGE_MARKERS.any { it in l }) return true
        val a = alt.lowercase()
        if ("badge" in a || "build status" in a || a.startsWith("get it on") || "download on" in a) return true
        // An external SVG is almost always a status badge.
        return l.substringBefore('?').endsWith(".svg") && !l.contains("raw.githubusercontent.com")
    }
}

fun rawUrl(owner: String, repo: String, branch: String, path: String): String =
    "https://raw.githubusercontent.com/$owner/$repo/$branch/" +
        path.split('/').joinToString("/") { Uri.encode(it) }

/** Finds the most likely app icon in a repository's file tree. */
object IconFinder {
    private val EXCLUDE = listOf(
        "node_modules/", "/test/", "androidtest", "ios/", ".github/", "vendor/", "third_party",
        "foreground", "background", "monochrome", "splash", "favicon", "notification", "steam/",
        "tray", "small", "/fonts/", "screenshot",
    )
    private val IMAGE_EXT = setOf("png", "webp", "jpg", "jpeg", "svg")

    fun find(tree: GhTree, owner: String, repo: String, branch: String): String? {
        val best = tree.tree.asSequence()
            .filter { it.type == "blob" }
            .map { it.path }
            .filter { p -> val l = p.lowercase(); EXCLUDE.none { it in l } }
            .mapNotNull { p -> score(p)?.let { p to it } }
            .maxByOrNull { it.second } ?: return null
        return rawUrl(owner, repo, branch, best.first)
    }

    private fun score(path: String): Int? {
        val l = path.lowercase()
        val file = l.substringAfterLast('/')
        val ext = file.substringAfterLast('.', "")
        if (ext !in IMAGE_EXT) return null
        var s = when {
            "fastlane/metadata/android" in l && file.startsWith("icon.") -> 100
            "playstore" in file || "play_store" in file || "ic_launcher-web" in file -> 96
            file.startsWith("ic_launcher.") && "mipmap-xxxhdpi" in l -> 90
            file.startsWith("ic_launcher.") && "mipmap-xxhdpi" in l -> 85
            file.startsWith("ic_launcher_round.") && "mipmap-xxxhdpi" in l -> 84
            file.startsWith("ic_launcher.") && "mipmap-" in l -> 70
            file.substringBeforeLast('.') in setOf("icon", "app_icon", "app-icon", "appicon") -> if (ext == "svg") 72 else 80
            file.startsWith("logo.") -> 60
            "icon" in file && "icons" !in file -> 40
            else -> return null
        }
        if (l.startsWith("docs/") || l.startsWith("assets/") || '/' !in l) s += 4
        if ("android" in l || "mobile" in l) s += 3
        s -= l.count { it == '/' }
        return s
    }
}

object StoreBuilder {
    private val ABI_MARKERS = listOf("arm64", "aarch64", "armeabi", "armv7", "x86", "x86_64")

    fun pickApk(assets: List<GhAsset>): GhAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.size <= 1) return apks.firstOrNull()
        val primary = Build.SUPPORTED_ABIS.firstOrNull()?.lowercase().orEmpty()
        val all = Build.SUPPORTED_ABIS.map { it.lowercase() }
        fun score(a: GhAsset): Int {
            val n = a.name.lowercase()
            val base = when {
                "universal" in n -> 100
                primary.isNotEmpty() && (primary in n || (primary == "arm64-v8a" && ("arm64" in n || "aarch64" in n))) -> 90
                ABI_MARKERS.none { it in n } -> 80
                all.any { it in n } -> 70
                else -> 0
            }
            return base - (if ("debug" in n) 50 else 0)
        }
        return apks.maxBy(::score)
    }

    /**
     * Builds a store entry. With requireApk, repos without an APK give null; otherwise they
     * become entries with apk == null.
     */
    fun build(repo: GhRepo, releases: List<GhRelease>, includePrereleases: Boolean, requireApk: Boolean = true): StoreApp? {
        val published = releases.filter { !it.draft }.sortedByDescending { it.publishedAt.orEmpty() }
        val total = published.sumOf { r -> r.apks.sumOf { it.downloads } }
        fun pick(list: List<GhRelease>) =
            (if (includePrereleases) list.firstOrNull() else list.firstOrNull { !it.prerelease }) ?: list.firstOrNull()
        val withApk = published.filter { it.apks.isNotEmpty() }
        if (withApk.isEmpty()) {
            return if (requireApk) null else StoreApp(repo, published, pick(published), null, total)
        }
        val latest = pick(withApk)!!
        return StoreApp(repo, published, latest, pickApk(latest.assets), total)
    }
}

/** Compares versions like "1.2.0", "v1.2.0-beta.3". A release beats its betas. */
object Versions {
    private fun split(v: String): Pair<List<Int>, String?> {
        val clean = v.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val main = clean.substringBefore('-')
        val pre = clean.substringAfter('-', "").ifEmpty { null }
        return main.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 } to pre
    }

    /** "1.2.0-beta.3" → true, "1.2.0" → false. */
    fun isPrerelease(v: String): Boolean = split(v).second != null

    fun compare(a: String, b: String): Int {
        val (am, ap) = split(a)
        val (bm, bp) = split(b)
        for (i in 0 until maxOf(am.size, bm.size)) {
            val x = am.getOrElse(i) { 0 }
            val y = bm.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        if (ap == null || bp == null) return if (ap == bp) 0 else if (ap == null) 1 else -1
        val ai = ap.split('.')
        val bi = bp.split('.')
        for (i in 0 until minOf(ai.size, bi.size)) {
            val x = ai[i].toIntOrNull()
            val y = bi[i].toIntOrNull()
            val c = if (x != null && y != null) x.compareTo(y) else ai[i].compareTo(bi[i])
            if (c != 0) return c
        }
        return ai.size.compareTo(bi.size)
    }
}
