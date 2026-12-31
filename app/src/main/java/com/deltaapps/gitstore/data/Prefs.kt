package com.deltaapps.gitstore.data

import android.content.Context
import androidx.core.content.edit

const val DEFAULT_OWNER = "Deli5150"

/** Where GitStore itself is released; the in-app updater checks this repo. */
const val SELF_REPO = "Deli5150/GitStore"

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("gitstore", Context.MODE_PRIVATE)

    var owner: String
        get() = sp.getString("owner", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_OWNER
        set(value) = sp.edit { putString("owner", value.trim()) }

    var token: String?
        get() = sp.getString("token", null)?.takeIf { it.isNotBlank() }
        set(value) = sp.edit { putString("token", value?.trim()) }

    var includePrereleases: Boolean
        get() = sp.getBoolean("prereleases", true)
        set(value) = sp.edit { putBoolean("prereleases", value) }

    /** The Delta Apps list also shows the owner's repos that have no APK. */
    var showAllRepos: Boolean
        get() = sp.getBoolean("show_all_repos", false)
        set(value) = sp.edit { putBoolean("show_all_repos", value) }

    /** Offer GitStore beta builds as updates. */
    /** The first-launch welcome / Google sign-in screen has been completed or skipped. */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(value) = sp.edit { putBoolean("onboarded", value) }

    /** Notify when followed apps get a new release. */
    var notifyUpdates: Boolean
        get() = sp.getBoolean("notify_updates", true)
        set(value) = sp.edit { putBoolean("notify_updates", value) }

    /** We've shown Android's notification permission prompt before. */
    var askedNotifications: Boolean
        get() = sp.getBoolean("asked_notifications", false)
        set(value) = sp.edit { putBoolean("asked_notifications", value) }

    /** Latest release tag we've told the user about (or seen when they followed it). */
    fun notifiedTag(repo: String): String? = sp.getString("ntag:${repo.lowercase()}", null)
    fun setNotifiedTag(repo: String, tag: String) = sp.edit { putString("ntag:${repo.lowercase()}", tag) }

    /** Release-feed fingerprint at the last background check. */
    fun notifySignature(repo: String): String? = sp.getString("nfeed:${repo.lowercase()}", null)
    fun setNotifySignature(repo: String, sig: String) = sp.edit { putString("nfeed:${repo.lowercase()}", sig) }

    var selfBetas: Boolean
        get() = sp.getBoolean("self_betas", true)
        set(value) = sp.edit { putBoolean("self_betas", value) }

    /** Followed repos as "owner/repo", in the order they were added. */
    var followed: List<String>
        get() = sp.getString("followed", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(value) = sp.edit { putString("followed", value.distinct().joinToString("\n")) }

    /** Package name learned from the last APK downloaded for a repo. */
    fun packageFor(repo: String): String? = sp.getString("pkg:${repo.lowercase()}", null)
    fun setPackage(repo: String, pkg: String) = sp.edit { putString("pkg:${repo.lowercase()}", pkg) }

    /** When a repo's releases were last fetched from the API. */
    fun releasesFetchedAt(repo: String): Long = sp.getLong("rfetch:${repo.lowercase()}", 0)
    fun setReleasesFetchedAt(repo: String, at: Long) = sp.edit { putLong("rfetch:${repo.lowercase()}", at) }

    /** Fingerprint of a repo's releases feed when we last loaded its releases. */
    fun feedSignature(repo: String): String? = sp.getString("feed:${repo.lowercase()}", null)
    fun setFeedSignature(repo: String, sig: String) = sp.edit { putString("feed:${repo.lowercase()}", sig) }

    /** versionCode of the APK attached to a given release tag, once downloaded. */
    fun versionCodeFor(repo: String, tag: String): Long = sp.getLong("vc:${repo.lowercase()}:$tag", -1)
    fun setVersionCode(repo: String, tag: String, code: Long) =
        sp.edit { putLong("vc:${repo.lowercase()}:$tag", code) }

    // Google Sync

    /** The signed-in Google account as JSON, or null when signed out. */
    var googleAccount: String?
        get() = sp.getString("google_account", null)
        set(value) = sp.edit { putString("google_account", value) }

    /** When a synced setting last changed on this device (or was taken from the cloud). */
    var syncChangedAt: Long
        get() = sp.getLong("sync_changed_at", 0)
        set(value) = sp.edit { putLong("sync_changed_at", value) }

    /** Last successful sync, for display. */
    var syncLastSynced: Long
        get() = sp.getLong("sync_last", 0)
        set(value) = sp.edit { putLong("sync_last", value) }

    var syncFileId: String?
        get() = sp.getString("sync_file", null)
        set(value) = sp.edit { putString("sync_file", value) }
}
