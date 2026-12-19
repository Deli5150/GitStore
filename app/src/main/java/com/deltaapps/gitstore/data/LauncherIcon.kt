package com.deltaapps.gitstore.data

import android.util.Base64
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Finds an app's real launcher icon in its source: reads the manifest's android:icon,
 * then the adaptive icon / vector drawable / PNG it points to. Vector and adaptive
 * icons are converted to SVG (cropped to the visible 72dp of the 108dp canvas) and
 * saved to [dir]; Coil draws them like any other image.
 */
class LauncherIcons(private val github: GitHubClient, private val dir: File) {

    /**
     * Returns an image URL (raw GitHub URL or file:// URI), or null.
     * [paths] is the repo's file list if known; without it, common locations are guessed.
     */
    suspend fun find(owner: String, repo: String, branch: String, paths: Set<String>? = null): String? {
        val manifests = if (paths == null) GUESSED_MANIFESTS else paths
            .filter { it.endsWith("src/main/AndroidManifest.xml") && EXCLUDE.none { x -> x in it.lowercase() } }
            .sortedWith(compareBy({ it !in GUESSED_MANIFESTS }, { it.count { c -> c == '/' } }))
            .take(4)
        val texts = coroutineScope {
            manifests.map { m -> async { github.raw(owner, repo, branch, m)?.toString(Charsets.UTF_8) } }.awaitAll()
        }
        for ((manifest, text) in manifests.zip(texts)) {
            text ?: continue
            if (!text.contains("<application")) continue
            val (type, name) = applicationIcon(text) ?: ("mipmap" to "ic_launcher")
            val res = Res(owner, repo, branch, manifest.removeSuffix("AndroidManifest.xml") + "res/", paths)
            val icon = runCatching { render(res, type, name, "$owner/$repo") }.getOrNull()
            if (icon != null) return icon
        }
        return null
    }

    private fun applicationIcon(manifest: String): Pair<String, String>? {
        val tag = Regex("<application\\b[^>]*>", RegexOption.DOT_MATCHES_ALL).find(manifest)?.value ?: return null
        val m = Regex("android:icon\\s*=\\s*\"@(mipmap|drawable)/([\\w.]+)\"").find(tag) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    private suspend fun render(res: Res, type: String, name: String, key: String): String? {
        val (_, xmlBytes) = res.firstOf(res.xmlCandidates(type, name)) ?: (null to null)
        val node = xmlBytes?.let { runCatching { XNode.parse(it) }.getOrNull() }
        if (node != null) {
            val svg = SvgWriter(res).run {
                when (node.name) {
                    "adaptive-icon" -> adaptive(node)
                    else -> standalone(node)
                }
            }
            if (svg != null) return save(key, svg)
        }
        // A plain bitmap icon: link to it directly.
        val (path, _) = res.firstOf(res.bitmapCandidates(type, name)) ?: return null
        return rawUrl(res.owner, res.repo, res.branch, path)
    }

    private fun save(key: String, svg: String): String {
        dir.mkdirs()
        val base = key.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val hash = MessageDigest.getInstance("SHA-1").digest(svg.toByteArray())
            .take(6).joinToString("") { "%02x".format(it) }
        val file = File(dir, "${base}_$hash.svg")
        if (!file.exists()) {
            dir.listFiles { f -> f.name.startsWith("${base}_") }?.forEach { it.delete() }
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(svg)
            tmp.renameTo(file)
        }
        return "file://${file.absolutePath}"
    }

    /** One module's res/ directory. */
    inner class Res(
        val owner: String,
        val repo: String,
        val branch: String,
        private val resDir: String,
        private val paths: Set<String>?,
    ) {
        private var colors: Map<String, String>? = null

        fun xmlCandidates(type: String, name: String): List<String> {
            val dirs = if (type == "mipmap") listOf("mipmap-anydpi-v26", "mipmap-anydpi", "mipmap")
            else listOf("drawable-anydpi-v26", "drawable-v26", "drawable-anydpi-v24", "drawable-v24", "drawable-anydpi", "drawable")
            return dirs.map { "$resDir$it/$name.xml" }
        }

        fun bitmapCandidates(type: String, name: String): List<String> {
            val densities = listOf("xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "mdpi")
            val dirs = densities.map { "$type-$it" } + listOf("$type-nodpi", type)
            return dirs.flatMap { d -> listOf("webp", "png").map { "$resDir$d/$name.$it" } }
        }

        /** The first candidate that exists, with its bytes. */
        suspend fun firstOf(candidates: List<String>): Pair<String, ByteArray>? {
            if (paths != null) {
                for (p in candidates.filter { it in paths }) {
                    github.raw(owner, repo, branch, p)?.let { return p to it }
                }
                return null
            }
            val results = coroutineScope {
                candidates.map { p -> async { github.raw(owner, repo, branch, p) } }.awaitAll()
            }
            return candidates.zip(results).firstOrNull { it.second != null }?.let { it.first to it.second!! }
        }

        suspend fun drawableXml(ref: String): XNode? {
            val (type, name) = parseRef(ref) ?: return null
            if (type != "drawable" && type != "mipmap") return null
            val (_, bytes) = firstOf(xmlCandidates(type, name)) ?: return null
            return runCatching { XNode.parse(bytes) }.getOrNull()
        }

        suspend fun bitmap(ref: String): Pair<String, ByteArray>? {
            val (type, name) = parseRef(ref) ?: return null
            if (type != "drawable" && type != "mipmap") return null
            return firstOf(bitmapCandidates(type, name))
        }

        suspend fun color(ref: String, depth: Int = 0): String? {
            if (ref.startsWith("#")) return ref
            if (depth > 4) return null
            ANDROID_COLORS[ref.removePrefix("@android:color/").takeIf { ref.startsWith("@android:color/") }]?.let { return it }
            val (type, name) = parseRef(ref) ?: return null
            if (type != "color") return null
            val map = colors ?: loadColors().also { colors = it }
            return map[name]?.let { color(it, depth + 1) }
        }

        private suspend fun loadColors(): Map<String, String> {
            val files = listOf("colors.xml", "ic_launcher_background.xml", "color.xml").map { "${resDir}values/$it" }
            val texts = coroutineScope {
                files.filter { paths == null || it in paths }
                    .map { async { github.raw(owner, repo, branch, it) } }.awaitAll()
            }
            val out = mutableMapOf<String, String>()
            for (bytes in texts.filterNotNull()) {
                val root = runCatching { XNode.parse(bytes) }.getOrNull() ?: continue
                for (c in root.children) if (c.name == "color") c.attrs["name"]?.let { out[it] = c.text.trim() }
            }
            return out
        }

        private fun parseRef(ref: String): Pair<String, String>? {
            val m = Regex("^@(?:\\+)?(?:[\\w.]+:)?(\\w+)/([\\w.]+)$").find(ref.trim()) ?: return null
            return m.groupValues[1] to m.groupValues[2]
        }
    }

    companion object {
        private val GUESSED_MANIFESTS = listOf("app/src/main/AndroidManifest.xml", "android/app/src/main/AndroidManifest.xml")
        private val EXCLUDE = listOf("node_modules/", "modules/", "/test", "androidtest", "sample", "example", "library/", "lib/")
        private val ANDROID_COLORS = mapOf(
            "white" to "#FFFFFFFF", "black" to "#FF000000", "transparent" to "#00000000",
        )
    }
}

/** A tiny XML DOM; attribute and tag names lose their namespace prefix. */
class XNode(val name: String, val attrs: Map<String, String>) {
    val children = mutableListOf<XNode>()
    var text = ""

    companion object {
        fun parse(bytes: ByteArray): XNode {
            val p = Xml.newPullParser()
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            p.setInput(bytes.inputStream(), null)
            val stack = ArrayDeque<XNode>()
            var root: XNode? = null
            while (true) {
                when (p.next()) {
                    XmlPullParser.START_TAG -> {
                        val attrs = (0 until p.attributeCount).associate { p.getAttributeName(it).substringAfter(':') to p.getAttributeValue(it) }
                        val node = XNode(p.name.substringAfter(':'), attrs)
                        stack.lastOrNull()?.children?.add(node) ?: run { root = node }
                        stack.addLast(node)
                    }
                    XmlPullParser.TEXT -> stack.lastOrNull()?.let { it.text += p.text }
                    XmlPullParser.END_TAG -> stack.removeLast()
                    XmlPullParser.END_DOCUMENT -> break
                }
            }
            return root ?: error("empty XML")
        }
    }
}

/** Converts VectorDrawable / adaptive-icon XML to SVG. */
private class SvgWriter(private val res: LauncherIcons.Res) {
    private val defs = StringBuilder()
    private var ids = 0

    private fun id(prefix: String) = "$prefix${ids++}"

    /** An adaptive icon: background + foreground, showing the visible 72dp center. */
    suspend fun adaptive(node: XNode): String? {
        val bg = node.children.firstOrNull { it.name == "background" }?.let { layer(it) }
        val fg = node.children.firstOrNull { it.name == "foreground" }?.let { layer(it) }
        if (bg == null && fg == null) return null
        return document("18 18 72 72", (bg ?: "<rect width=\"108\" height=\"108\" fill=\"#FFFFFF\"/>") + fg.orEmpty())
    }

    /** A single vector (or inset/layer-list) used directly as the icon. */
    suspend fun standalone(node: XNode): String? {
        if (node.name == "vector") {
            val w = node.attrs["viewportWidth"]?.toFloatOrNull() ?: return null
            val h = node.attrs["viewportHeight"]?.toFloatOrNull() ?: return null
            return document("0 0 ${num(w)} ${num(h)}", vector(node, 1f, 1f))
        }
        val body = drawable(node) ?: return null
        return document("0 0 108 108", body)
    }

    private fun document(viewBox: String, body: String) =
        "<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" viewBox=\"$viewBox\">" +
            "<defs>$defs</defs>$body</svg>"

    /** A <background>/<foreground> element: a drawable attribute or an inline child. */
    private suspend fun layer(node: XNode): String? {
        node.attrs["drawable"]?.let { return reference(it) }
        return node.children.firstOrNull()?.let { drawable(it) }
    }

    /** "@drawable/x", "@mipmap/x", "@color/x" or "#hex", drawn into the 108×108 canvas. */
    private suspend fun reference(ref: String): String? {
        if (ref.startsWith("#") || ref.contains("color/")) {
            val c = res.color(ref)?.let(::parseColor) ?: return null
            return "<rect width=\"108\" height=\"108\" fill=\"${c.first}\" fill-opacity=\"${num(c.second)}\"/>"
        }
        res.drawableXml(ref)?.let { xml -> drawable(xml)?.let { return it } }
        val (path, bytes) = res.bitmap(ref) ?: return null
        if (bytes.size > 600_000) return null
        val mime = if (path.endsWith(".webp")) "image/webp" else "image/png"
        val data = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "<image x=\"0\" y=\"0\" width=\"108\" height=\"108\" preserveAspectRatio=\"none\" xlink:href=\"data:$mime;base64,$data\"/>"
    }

    /** A drawable XML element drawn into the 108×108 canvas. */
    private suspend fun drawable(node: XNode): String? = when (node.name) {
        "vector" -> {
            val w = node.attrs["viewportWidth"]?.toFloatOrNull() ?: 108f
            val h = node.attrs["viewportHeight"]?.toFloatOrNull() ?: 108f
            vector(node, 108f / w, 108f / h)
        }
        "inset" -> inset(node)
        "layer-list" -> node.children.filter { it.name == "item" }.mapNotNull { item ->
            item.attrs["drawable"]?.let { reference(it) } ?: item.children.firstOrNull()?.let { drawable(it) }
        }.joinToString("").ifEmpty { null }
        "color" -> node.attrs["color"]?.let { reference(it) }
        "shape" -> node.children.firstOrNull { it.name == "solid" }?.attrs?.get("color")?.let { reference(it) }
        "bitmap" -> node.attrs["src"]?.let { reference(it) }
        else -> null
    }

    private suspend fun inset(node: XNode): String? {
        val inner = node.attrs["drawable"]?.let { reference(it) }
            ?: node.children.firstOrNull()?.let { drawable(it) } ?: return null
        fun dim(key: String): Float {
            val v = node.attrs[key] ?: node.attrs["inset"] ?: return 0f
            return when {
                v.endsWith("%") -> (v.removeSuffix("%").toFloatOrNull() ?: 0f) / 100f * 108f
                v.endsWith("dp") || v.endsWith("dip") || v.endsWith("px") ->
                    v.trimEnd('d', 'i', 'p', 'x').toFloatOrNull() ?: 0f
                else -> (v.toFloatOrNull() ?: 0f).let { if (it <= 1f) it * 108f else it }
            }
        }
        val l = dim("insetLeft"); val t = dim("insetTop"); val r = dim("insetRight"); val b = dim("insetBottom")
        val sx = (108f - l - r) / 108f
        val sy = (108f - t - b) / 108f
        return "<g transform=\"translate(${num(l)},${num(t)}) scale(${num(sx)},${num(sy)})\">$inner</g>"
    }

    private suspend fun vector(node: XNode, sx: Float, sy: Float): String {
        val alpha = node.attrs["alpha"]?.toFloatOrNull() ?: 1f
        val opacity = if (alpha < 1f) " opacity=\"${num(alpha)}\"" else ""
        return "<g transform=\"scale(${num(sx)},${num(sy)})\"$opacity>${children(node)}</g>"
    }

    /** Children of a vector or group. A clip-path clips the siblings that follow it. */
    private suspend fun children(node: XNode): String {
        val out = StringBuilder()
        var open = 0
        for (c in node.children) when (c.name) {
            "group" -> out.append(group(c))
            "path" -> out.append(path(c))
            "clip-path" -> {
                val d = c.attrs["pathData"] ?: continue
                val cid = id("c")
                defs.append("<clipPath id=\"$cid\" clipPathUnits=\"userSpaceOnUse\"><path d=\"${esc(d)}\"/></clipPath>")
                out.append("<g clip-path=\"url(#$cid)\">")
                open++
            }
        }
        repeat(open) { out.append("</g>") }
        return out.toString()
    }

    private suspend fun group(node: XNode): String {
        fun f(key: String, default: Float) = node.attrs[key]?.toFloatOrNull() ?: default
        val px = f("pivotX", 0f); val py = f("pivotY", 0f)
        val tx = f("translateX", 0f); val ty = f("translateY", 0f)
        val rot = f("rotation", 0f); val scx = f("scaleX", 1f); val scy = f("scaleY", 1f)
        // VectorDrawable: translate(-pivot), scale, rotate, translate(pivot + translate).
        val transform = "translate(${num(px + tx)},${num(py + ty)}) rotate(${num(rot)}) " +
            "scale(${num(scx)},${num(scy)}) translate(${num(-px)},${num(-py)})"
        return "<g transform=\"$transform\">${children(node)}</g>"
    }

    private suspend fun path(node: XNode): String {
        val d = node.attrs["pathData"] ?: return ""
        val sb = StringBuilder("<path d=\"${esc(d)}\"")
        val gradients = node.children.filter { it.name == "attr" }.associateBy { it.attrs["name"]?.substringAfter(':') }

        val fillAlpha = node.attrs["fillAlpha"]?.toFloatOrNull() ?: 1f
        val fill = paint(node.attrs["fillColor"], gradients["fillColor"])
        if (fill == null) sb.append(" fill=\"none\"")
        else {
            sb.append(" fill=\"${fill.first}\"")
            val a = fill.second * fillAlpha
            if (a < 1f) sb.append(" fill-opacity=\"${num(a)}\"")
        }
        if (node.attrs["fillType"].equals("evenOdd", true)) sb.append(" fill-rule=\"evenodd\"")

        val strokeWidth = node.attrs["strokeWidth"]?.toFloatOrNull() ?: 0f
        val stroke = if (strokeWidth > 0f) paint(node.attrs["strokeColor"], gradients["strokeColor"]) else null
        if (stroke != null && stroke.second > 0f) {
            val strokeAlpha = node.attrs["strokeAlpha"]?.toFloatOrNull() ?: 1f
            sb.append(" stroke=\"${stroke.first}\" stroke-width=\"${num(strokeWidth)}\"")
            val a = stroke.second * strokeAlpha
            if (a < 1f) sb.append(" stroke-opacity=\"${num(a)}\"")
            node.attrs["strokeLineCap"]?.lowercase(Locale.ROOT)?.takeIf { it in setOf("butt", "round", "square") }
                ?.let { sb.append(" stroke-linecap=\"$it\"") }
            node.attrs["strokeLineJoin"]?.lowercase(Locale.ROOT)?.takeIf { it in setOf("miter", "round", "bevel") }
                ?.let { sb.append(" stroke-linejoin=\"$it\"") }
            node.attrs["strokeMiterLimit"]?.toFloatOrNull()?.let { sb.append(" stroke-miterlimit=\"${num(it)}\"") }
        }
        return sb.append("/>").toString()
    }

    /** A fill/stroke: (svg paint, opacity), or null for none. */
    private suspend fun paint(color: String?, attr: XNode?): Pair<String, Float>? {
        attr?.children?.firstOrNull { it.name == "gradient" }?.let { g -> gradient(g)?.let { return it to 1f } }
        val c = color?.let { res.color(it) }?.let(::parseColor) ?: return null
        return if (c.second <= 0f) null else c
    }

    private suspend fun gradient(g: XNode): String? {
        fun f(key: String) = g.attrs[key]?.toFloatOrNull() ?: 0f
        val stops = mutableListOf<Pair<Float, Pair<String, Float>>>()
        val items = g.children.filter { it.name == "item" }
        if (items.isNotEmpty()) {
            for (item in items) {
                val c = item.attrs["color"]?.let { res.color(it) }?.let(::parseColor) ?: continue
                stops += (item.attrs["offset"]?.toFloatOrNull() ?: 0f) to c
            }
        } else {
            g.attrs["startColor"]?.let { res.color(it) }?.let(::parseColor)?.let { stops += 0f to it }
            g.attrs["centerColor"]?.let { res.color(it) }?.let(::parseColor)?.let { stops += 0.5f to it }
            g.attrs["endColor"]?.let { res.color(it) }?.let(::parseColor)?.let { stops += 1f to it }
        }
        if (stops.isEmpty()) return null
        val spread = when (g.attrs["tileMode"]?.lowercase(Locale.ROOT)) {
            "repeat" -> " spreadMethod=\"repeat\""
            "mirror" -> " spreadMethod=\"reflect\""
            else -> ""
        }
        val stopXml = stops.joinToString("") { (o, c) ->
            "<stop offset=\"${num(o)}\" stop-color=\"${c.first}\" stop-opacity=\"${num(c.second)}\"/>"
        }
        val gid = id("g")
        when (g.attrs["type"]?.lowercase(Locale.ROOT) ?: "linear") {
            "radial" -> defs.append(
                "<radialGradient id=\"$gid\" gradientUnits=\"userSpaceOnUse\" cx=\"${num(f("centerX"))}\" " +
                    "cy=\"${num(f("centerY"))}\" r=\"${num(f("gradientRadius"))}\"$spread>$stopXml</radialGradient>",
            )
            "linear" -> defs.append(
                "<linearGradient id=\"$gid\" gradientUnits=\"userSpaceOnUse\" x1=\"${num(f("startX"))}\" " +
                    "y1=\"${num(f("startY"))}\" x2=\"${num(f("endX"))}\" y2=\"${num(f("endY"))}\"$spread>$stopXml</linearGradient>",
            )
            // Sweep gradients have no SVG equivalent; use the first colour.
            else -> return stops.first().second.first
        }
        return "url(#$gid)"
    }

    /** "#RGB", "#ARGB", "#RRGGBB" or "#AARRGGBB" → ("#RRGGBB", alpha). */
    private fun parseColor(raw: String): Pair<String, Float>? {
        val h = raw.trim().removePrefix("#")
        if (!h.all { it.isLetterOrDigit() }) return null
        val full = when (h.length) {
            3 -> "FF" + h.map { "$it$it" }.joinToString("")
            4 -> h.map { "$it$it" }.joinToString("")
            6 -> "FF$h"
            8 -> h
            else -> return null
        }
        val a = full.substring(0, 2).toIntOrNull(16) ?: return null
        if (full.substring(2).toLongOrNull(16) == null) return null
        return "#${full.substring(2)}" to a / 255f
    }

    private fun num(v: Float): String =
        if (v == v.toLong().toFloat()) v.toLong().toString() else "%.4f".format(Locale.ROOT, v).trimEnd('0').trimEnd('.')

    private fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
}
