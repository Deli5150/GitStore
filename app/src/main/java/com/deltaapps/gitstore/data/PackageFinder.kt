package com.deltaapps.gitstore.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Works out an app's Android package name from its source, so GitStore can tell it's
 * installed even if it wasn't installed through GitStore. Reads raw files only (no API calls).
 */
class PackageFinder(private val github: GitHubClient) {

    /** Likely package names, best first. Empty if the repo doesn't look like an Android app. */
    suspend fun find(owner: String, repo: String, branch: String): List<String> = coroutineScope {
        val texts = FILES.map { path ->
            async { github.raw(owner, repo, branch, path)?.toString(Charsets.UTF_8) }
        }.awaitAll()
        val ids = mutableListOf<String>()
        val fallbacks = mutableListOf<String>()
        for ((path, text) in FILES.zip(texts)) {
            text ?: continue
            if (path.endsWith("AndroidManifest.xml")) {
                MANIFEST_PACKAGE.find(text)?.groupValues?.get(1)?.let(fallbacks::add)
            } else {
                APPLICATION_ID.findAll(text).mapTo(ids) { it.groupValues[1] }
                NAMESPACE.find(text)?.groupValues?.get(1)?.let(fallbacks::add)
            }
        }
        (ids + fallbacks).filter { it.count { c -> c == '.' } >= 1 }.distinct()
    }

    companion object {
        private val FILES = listOf(
            "app/build.gradle.kts", "app/build.gradle",
            "android/app/build.gradle.kts", "android/app/build.gradle",
            "app/src/main/AndroidManifest.xml", "android/app/src/main/AndroidManifest.xml",
        )
        private const val ID = "([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)"
        private val APPLICATION_ID = Regex("""\bapplicationId\s*=?\s*["']$ID["']""")
        private val NAMESPACE = Regex("""\bnamespace\s*=?\s*["']$ID["']""")
        private val MANIFEST_PACKAGE = Regex("""<manifest\b[^>]*\bpackage\s*=\s*"$ID"""")
    }
}

/** Minimal Atom reader for GitHub's free (non-API) feeds, used to notice changes quickly. */
object Feeds {
    data class Entry(val id: String, val updated: String, val link: String)

    private val ENTRY = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val ID = Regex("<id>(.*?)</id>", RegexOption.DOT_MATCHES_ALL)
    private val UPDATED = Regex("<updated>(.*?)</updated>", RegexOption.DOT_MATCHES_ALL)
    private val LINK = Regex("<link[^>]*\\bhref=\"([^\"]*)\"")

    fun entries(xml: String): List<Entry> = ENTRY.findAll(xml).map { m ->
        val body = m.groupValues[1]
        Entry(
            id = ID.find(body)?.groupValues?.get(1)?.trim().orEmpty(),
            updated = UPDATED.find(body)?.groupValues?.get(1)?.trim().orEmpty(),
            link = LINK.find(body)?.groupValues?.get(1)?.replace("&amp;", "&").orEmpty(),
        )
    }.toList()

    /** Changes whenever a release is added, removed or edited. */
    fun signature(entries: List<Entry>): String =
        entries.joinToString("\n") { "${it.id}|${it.updated}" }.hashCode().toString(16)

    /** "v1.2.0" from a release link. */
    fun tagOf(link: String): String? = link.substringAfter("/releases/tag/", "").ifEmpty { null }
        ?.let { java.net.URLDecoder.decode(it, "UTF-8") }

    /** "owner/repo" from any github.com link. */
    fun repoOf(link: String): String? {
        val parts = link.removePrefix("https://github.com/").split('/')
        return if (parts.size >= 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) "${parts[0]}/${parts[1]}" else null
    }
}
