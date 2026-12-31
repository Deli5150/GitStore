package com.deltaapps.gitstore.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GhUser(
    val login: String,
    val name: String? = null,
    @SerialName("avatar_url") val avatarUrl: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val bio: String? = null,
)

@Serializable
data class GhLicense(
    val name: String? = null,
    @SerialName("spdx_id") val spdxId: String? = null,
)

@Serializable
data class GhRepo(
    val name: String,
    @SerialName("full_name") val fullName: String,
    val owner: GhUser,
    val description: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    @SerialName("stargazers_count") val stars: Int = 0,
    @SerialName("forks_count") val forks: Int = 0,
    @SerialName("open_issues_count") val openIssues: Int = 0,
    @SerialName("subscribers_count") val watchers: Int = 0,
    val language: String? = null,
    val license: GhLicense? = null,
    val topics: List<String> = emptyList(),
    @SerialName("default_branch") val defaultBranch: String = "main",
    val fork: Boolean = false,
    val archived: Boolean = false,
    @SerialName("pushed_at") val pushedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val homepage: String? = null,
)

@Serializable
data class GhAsset(
    val name: String,
    val size: Long = 0,
    @SerialName("download_count") val downloads: Int = 0,
    @SerialName("browser_download_url") val url: String,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val assets: List<GhAsset> = emptyList(),
) {
    val apks: List<GhAsset> get() = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
}

@Serializable
data class GhContent(
    val path: String = "",
    val content: String? = null,
    val encoding: String? = null,
)

@Serializable
data class GhTreeEntry(val path: String, val type: String)

@Serializable
data class GhTree(val tree: List<GhTreeEntry> = emptyList(), val truncated: Boolean = false)

@Serializable
data class GhSearch(
    @SerialName("total_count") val total: Int = 0,
    val items: List<GhRepo> = emptyList(),
)

@Serializable
data class GhRate(val limit: Int = 0, val remaining: Int = 0, val reset: Long = 0)

@Serializable
data class GhRateLimit(val rate: GhRate = GhRate())

/** What we save to disk so the store shows instantly and survives rate limits. */
@Serializable
data class SavedApp(val repo: GhRepo, val releases: List<GhRelease>)

@Serializable
data class Snapshot(
    val owner: String = "",
    val profile: GhUser? = null,
    val home: List<SavedApp> = emptyList(),
    val following: List<SavedApp> = emptyList(),
    val extras: Map<String, AppExtras> = emptyMap(),
)

/**
 * A GitHub repository in the store. Most ship an APK in their releases; repos without one
 * (apk == null) can still be listed, followed and viewed, and open on GitHub instead.
 * latest is the release shown for the app (the newest with an APK, else the newest at all).
 */
data class StoreApp(
    val repo: GhRepo,
    val releases: List<GhRelease>,
    val latest: GhRelease?,
    val apk: GhAsset?,
    val totalDownloads: Int,
) {
    val key: String get() = repo.fullName
    val fallbackName: String get() = prettifyName(repo.name)
    val hasApk: Boolean get() = apk != null
    /** When this app last changed: its latest release, else the last push. */
    val updatedAt: String? get() = latest?.publishedAt ?: repo.pushedAt
    /** Android app (has an APK), desktop app (releases without an APK), or work in progress (no releases). */
    val kind: RepoKind get() = when {
        hasApk -> RepoKind.Android
        releases.isNotEmpty() -> RepoKind.Desktop
        else -> RepoKind.InProgress
    }
}

enum class RepoKind { Android, Desktop, InProgress }

@Serializable
data class Screenshot(val url: String, val alt: String, val mobile: Boolean)

/** Things that come from the README and file tree, loaded lazily. */
@Serializable
data class AppExtras(
    val title: String? = null,
    val iconUrl: String? = null,
    val screenshots: List<Screenshot> = emptyList(),
    val readme: String? = null,
    /** Likely Android package names, read from the app's source. */
    val packages: List<String> = emptyList(),
)

fun prettifyName(raw: String): String {
    val spaced = raw.replace(Regex("[-_]+"), " ").trim().replace(Regex("\\s+"), " ")
    return if (spaced.any { it.isUpperCase() }) spaced
    else spaced.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}
