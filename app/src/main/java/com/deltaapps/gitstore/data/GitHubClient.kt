package com.deltaapps.gitstore.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

open class GitHubException(message: String, val rateLimited: Boolean = false) : IOException(message)
class NotFoundException(path: String) : GitHubException("Not found on GitHub: $path")

/**
 * Small GitHub REST client. Responses go through OkHttp's HTTP cache, which sends
 * If-None-Match on repeat requests; GitHub answers those with 304s that don't count
 * against the rate limit. When offline or rate limited, the last cached copy is used.
 */
class GitHubClient(cacheDir: File, private val token: () -> String?) {
    private val cache = Cache(File(cacheDir, "github-http"), 50L * 1024 * 1024)

    val http: OkHttpClient = OkHttpClient.Builder()
        .cache(cache)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // Unauthenticated revalidations still count against GitHub's 60/hour limit,
        // so keep responses fresh locally for a while. Pull-to-refresh bypasses this.
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            val resp = chain.proceed(req)
            val ttl = ttlFor(req.url.encodedPath)
            if ((resp.isSuccessful || resp.code == 304) && ttl > 0) {
                resp.newBuilder()
                    .removeHeader("Pragma")
                    .header("Cache-Control", "public, max-age=$ttl")
                    .build()
            } else resp
        }
        .build()

    private fun ttlFor(path: String): Int = when {
        path.endsWith("/rate_limit") || path.endsWith(".atom") -> 0
        path.lowercase().contains("/readme") || path.contains("/git/trees/") -> 6 * 3600
        USER.matches(path) -> 6 * 3600
        // Repo details (stars, description): plenty fresh for a store page.
        REPO.matches(path) -> 6 * 3600
        // Release lists are re-checked against the free release feed, so they can live long.
        path.endsWith("/releases") -> 6 * 3600
        path.endsWith("/repos") -> 30 * 60
        else -> 10 * 60
    }

    /** Requests left this hour and when that resets (epoch seconds), from GitHub's headers. */
    @Volatile var remaining: Int? = null
        private set
    @Volatile private var resetAt: Long = 0

    private fun track(r: Response) {
        val net = r.networkResponse ?: return
        net.header("x-ratelimit-remaining")?.toIntOrNull()?.let { remaining = it }
        net.header("x-ratelimit-reset")?.toLongOrNull()?.let { resetAt = it }
    }

    /** Nearly out of requests: keep the last few for things the user asks for directly. */
    private fun conserving(): Boolean {
        val left = remaining ?: return false
        return left <= RESERVE && System.currentTimeMillis() / 1000 < resetAt
    }

    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }

    private fun request(path: String, cacheControl: CacheControl? = null): Request {
        val url = if (path.startsWith("http")) path else "$API/$path"
        val b = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "GitStore-Android")
        token()?.trim()?.takeIf { it.isNotEmpty() }?.let { b.header("Authorization", "Bearer $it") }
        cacheControl?.let { b.cacheControl(it) }
        return b.build()
    }

    /** [force] revalidates with GitHub instead of using a fresh cached copy. */
    suspend fun get(path: String, force: Boolean = false): String = withContext(Dispatchers.IO) {
        if (conserving() && !force) cached(path)?.let { return@withContext it }
        val response = try {
            http.newCall(request(path, if (force) CacheControl.Builder().noCache().build() else null)).execute()
        } catch (e: IOException) {
            return@withContext cached(path)
                ?: throw GitHubException("You're offline. Check your connection and try again.")
        }
        response.use { r ->
            track(r)
            val body = r.body?.string().orEmpty()
            when {
                r.isSuccessful -> body
                r.code == 404 -> throw NotFoundException(path.substringBefore('?'))
                r.code == 401 -> throw GitHubException("GitHub rejected your access token. Update or remove it in Settings.")
                (r.code == 403 || r.code == 429) &&
                    (r.header("x-ratelimit-remaining") == "0" || body.contains("rate limit", ignoreCase = true)) ->
                    cached(path) ?: throw GitHubException(rateMessage(r), rateLimited = true)
                else -> throw GitHubException("GitHub returned an error (${r.code}).")
            }
        }
    }

    private fun cached(path: String): String? = try {
        http.newCall(request(path, CacheControl.FORCE_CACHE)).execute().use {
            if (it.isSuccessful) it.body?.string() else null
        }
    } catch (_: IOException) {
        null
    }

    private fun rateMessage(r: Response): String {
        val reset = r.header("x-ratelimit-reset")?.toLongOrNull()
        val at = reset?.let {
            DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochSecond(it))
        }
        return buildString {
            append("GitHub's hourly request limit was reached")
            if (at != null) append(" (resets at $at)")
            append(". Add a personal access token in Settings to raise the limit.")
        }
    }

    private inline fun <reified T> decode(s: String): T = json.decodeFromString(s)

    suspend fun user(login: String): GhUser = decode(get("users/$login"))

    suspend fun userRepos(login: String, force: Boolean = false): List<GhRepo> =
        decode(get("users/$login/repos?per_page=100&sort=pushed&type=owner", force))

    suspend fun repo(fullName: String, force: Boolean = false): GhRepo = decode(get("repos/$fullName", force))

    suspend fun releases(fullName: String, force: Boolean = false): List<GhRelease> =
        decode(get("repos/$fullName/releases?per_page=50", force))

    /** The saved release list, without any network request. null if there isn't one. */
    suspend fun releasesCached(fullName: String): List<GhRelease>? = withContext(Dispatchers.IO) {
        cached("repos/$fullName/releases?per_page=50")?.let { runCatching { decode<List<GhRelease>>(it) }.getOrNull() }
    }

    suspend fun readme(fullName: String): GhContent? = try {
        decode(get("repos/$fullName/readme"))
    } catch (_: NotFoundException) {
        null
    }

    /**
     * Fetches the README from raw.githubusercontent.com, which doesn't count against
     * the API rate limit. Returns (path, text) or null if no common README name exists.
     */
    suspend fun readmeRaw(owner: String, repo: String, branch: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            for (name in listOf("README.md", "readme.md", "Readme.md", "README.MD", "README")) {
                val req = Request.Builder()
                    .url(rawUrl(owner, repo, branch, name))
                    .header("User-Agent", "GitStore-Android")
                    .build()
                val text = try {
                    http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
                } catch (_: IOException) {
                    null
                }
                if (text != null) return@withContext name to text
            }
            null
        }

    /** A file from raw.githubusercontent.com (doesn't count against the API limit). null if missing. */
    suspend fun raw(owner: String, repo: String, branch: String, path: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(rawUrl(owner, repo, branch, path))
                .header("User-Agent", "GitStore-Android")
                .build()
            try {
                http.newCall(req).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
            } catch (_: IOException) {
                null
            }
        }

    suspend fun tree(fullName: String, branch: String): GhTree? = try {
        decode(get("repos/$fullName/git/trees/$branch?recursive=1"))
    } catch (_: NotFoundException) {
        null
    }

    /** Repository search. Has its own limit (10/min unauthenticated), separate from the hourly one. */
    suspend fun searchRepos(query: String): List<GhRepo> {
        val q = java.net.URLEncoder.encode("$query fork:false", "UTF-8")
        return decode<GhSearch>(get("search/repositories?q=$q&per_page=25")).items
    }

    /** Calls to /rate_limit don't count against the limit. Bypasses the cache. */
    suspend fun rateLimit(): GhRate = withContext(Dispatchers.IO) {
        http.newCall(request("rate_limit", CacheControl.FORCE_NETWORK)).execute().use { r ->
            if (r.code == 401) throw GitHubException("GitHub rejected this token.")
            if (!r.isSuccessful) throw GitHubException("Couldn't check the limit (${r.code}).")
            decode<GhRateLimit>(r.body?.string().orEmpty()).rate
        }
    }

    /**
     * A github.com Atom feed (releases or activity). These aren't API calls, so they don't
     * count against the rate limit; each request revalidates with the server's ETag.
     * null when offline or missing.
     */
    suspend fun feed(url: String): String? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "GitStore-Android")
            .cacheControl(CacheControl.Builder().noCache().build())
            .build()
        try {
            http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
        } catch (_: IOException) {
            null
        }
    }

    /** Drops cached README, file tree and raw files for a repo so the next load is fresh. */
    fun evict(fullName: String) {
        val name = fullName.lowercase()
        val marks = listOf(
            "raw.githubusercontent.com/$name/",
            "api.github.com/repos/$name/readme",
            "api.github.com/repos/$name/git/trees/",
        )
        runCatching {
            val urls = cache.urls()
            while (urls.hasNext()) {
                val u = urls.next().lowercase()
                if (marks.any { it in u }) urls.remove()
            }
        }
    }

    fun clearCache() = cache.evictAll()

    companion object {
        const val API = "https://api.github.com"
        private const val RESERVE = 8
        private val USER = Regex("^/users/[^/]+$")
        private val REPO = Regex("^/repos/[^/]+/[^/]+$")
    }
}
