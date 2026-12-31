package com.deltaapps.gitstore.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.deltaapps.gitstore.GitStoreApp
import com.deltaapps.gitstore.MainActivity
import com.deltaapps.gitstore.R
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Notifies about new releases of followed apps. Runs in the background every 30 minutes.
 * Each check reads GitHub's free release feeds; the API is only asked about repos whose
 * feed changed, so it barely touches the hourly limit.
 */
object UpdateNotifier {
    const val CHANNEL = "app_updates"
    const val EXTRA_OPEN_APP = "open_app"
    private const val WORK = "followed-app-updates"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Runs one check right away (debug builds use this for testing). */
    fun checkNow(context: Context) {
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<UpdateCheckWorker>().build())
    }

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "New releases of Delta Apps and apps you follow" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** The release we'd show for an app, honouring the pre-release setting. */
    fun latestWithApk(releases: List<GhRelease>, includePrereleases: Boolean): GhRelease? {
        val withApk = releases.filter { !it.draft && it.apks.isNotEmpty() }.sortedByDescending { it.publishedAt.orEmpty() }
        return (if (includePrereleases) withApk.firstOrNull() else withApk.firstOrNull { !it.prerelease })
            ?: withApk.firstOrNull()
    }

    /** The store as last shown in the app (no network needed). */
    private fun snapshot(context: Context, app: GitStoreApp): Snapshot? = runCatching {
        val file = java.io.File(context.filesDir, "snapshot.json")
        if (file.exists()) app.github.json.decodeFromString<Snapshot>(file.readText()) else null
    }.getOrNull()

    /** Checks the Delta Apps and every followed app; returns how many notifications were posted. */
    suspend fun check(context: Context): Int {
        val app = context.applicationContext as GitStoreApp
        val prefs = app.prefs
        val github = app.github
        if (!prefs.notifyUpdates) return 0
        val snap = snapshot(context, app)
        // The owner's apps as listed on the Delta Apps tab (GitStore itself is never listed).
        fun SavedApp.hasApk() = releases.any { r -> !r.draft && r.apks.isNotEmpty() }
        val ownerApps = snap?.takeIf { it.owner.equals(prefs.owner, true) }?.home.orEmpty()
            .filter { it.hasApk() }.map { it.repo.fullName }
        // Followed repos known to have no APK have nothing to install, so skip them (saves API calls).
        val noApk = snap?.following.orEmpty().filterNot { it.hasApk() }.map { it.repo.fullName.lowercase() }.toSet()
        val keys = (ownerApps + prefs.followed.filterNot { it.lowercase() in noApk })
            .filterNot { it.equals(SELF_REPO, true) }.distinctBy { it.lowercase() }
        val titles = snap?.extras.orEmpty().mapValues { it.value.title }
        var posted = 0
        for (key in keys) {
            try {
                val entries = github.feed("https://github.com/$key/releases.atom")?.let(Feeds::entries) ?: continue
                val sig = Feeds.signature(entries)
                val seenTag = prefs.notifiedTag(key)
                if (sig == prefs.notifySignature(key) && seenTag != null) continue
                val latest = latestWithApk(github.releases(key, force = true), prefs.includePrereleases)
                if (latest != null) {
                    if (seenTag != null && seenTag != latest.tag && Versions.compare(latest.tag, seenTag) >= 0) {
                        val name = titles[key] ?: prettifyName(key.substringAfter('/'))
                        if (notify(context, key, name, latest)) posted++
                    }
                    prefs.setNotifiedTag(key, latest.tag)
                }
                prefs.setNotifySignature(key, sig)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("GitStore", "Update check failed for $key", e)
            }
        }
        return posted
    }

    private fun notify(context: Context, key: String, name: String, release: GhRelease): Boolean {
        if (!canNotify(context)) return false
        val version = release.tag.trim().removePrefix("v").removePrefix("V")
        val open = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_OPEN_APP, key)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context, key.lowercase().hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = release.name?.takeIf { it.isNotBlank() && it != release.tag }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle("$name $version is available")
            .setContentText(
                buildString {
                    if (release.prerelease) append("Beta · ")
                    append(title ?: "Tap to see what's new.")
                },
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(key.lowercase().hashCode(), notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        UpdateNotifier.check(applicationContext)
        return Result.success()
    }
}
