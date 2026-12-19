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

    /** Offer GitStore beta builds as updates. */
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

    /** versionCode of the APK attached to a given release tag, once downloaded. */
    fun versionCodeFor(repo: String, tag: String): Long = sp.getLong("vc:${repo.lowercase()}:$tag", -1)
    fun setVersionCode(repo: String, tag: String, code: Long) =
        sp.edit { putLong("vc:${repo.lowercase()}:$tag", code) }
}
