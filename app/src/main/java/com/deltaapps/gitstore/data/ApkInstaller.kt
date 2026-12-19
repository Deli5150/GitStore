package com.deltaapps.gitstore.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface DlState {
    /** progress is 0..1, or a negative number when the size is unknown. */
    data class Downloading(val progress: Float) : DlState
}

class ApkInstaller(private val context: Context) {
    private val pm get() = context.packageManager
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val apkDir: File get() = File(context.cacheDir, "apks").apply { mkdirs() }

    suspend fun download(url: String, dest: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        http.newCall(Request.Builder().url(url).header("User-Agent", "GitStore-Android").build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Download failed (${resp.code}).")
            val body = resp.body ?: throw IOException("Download failed: empty response.")
            val total = body.contentLength()
            var read = 0L
            var lastPct = -1
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct / 100f) }
                        }
                    }
                }
            }
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) throw IOException("Couldn't save the download.")
    }

    fun inspect(file: File): PackageInfo? = pm.getPackageArchiveInfo(file.path, 0)

    fun installed(pkg: String): PackageInfo? = try {
        pm.getPackageInfo(pkg, 0)
    } catch (_: Exception) {
        null
    }

    /**
     * False when the app is installed and the download is signed with a different key,
     * which Android would refuse to install as an update.
     */
    fun signaturesMatch(archive: File, pkg: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return true
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installedInfo = try {
            pm.getPackageInfo(pkg, flags)
        } catch (_: Exception) {
            return true
        }
        fun certs(info: PackageInfo?): Set<String>? {
            val si = info?.signingInfo ?: return null
            val sigs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            return sigs?.map { it.toCharsString() }?.toSet()
        }
        val mine = certs(installedInfo) ?: return true
        val theirs = certs(pm.getPackageArchiveInfo(archive.path, flags)) ?: return true
        return mine.any { it in theirs }
    }

    fun uninstallIntent(pkg: String): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun canInstall(): Boolean = pm.canRequestPackageInstalls()

    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun installIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun launchIntent(pkg: String): Intent? = pm.getLaunchIntentForPackage(pkg)

    /**
     * User-installed apps with a launcher icon, keyed by a normalised label
     * (lowercase letters and digits only). Used to recognise apps installed outside GitStore.
     */
    fun installedLabels(): Map<String, String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val out = mutableMapOf<String, String>()
        runCatching { pm.queryIntentActivities(intent, 0) }.getOrNull().orEmpty().forEach { ri ->
            val ai = ri.activityInfo?.applicationInfo ?: return@forEach
            if (ai.packageName == context.packageName) return@forEach
            if (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) return@forEach
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrNull() ?: return@forEach
            val key = normalizeLabel(label)
            if (key.isNotEmpty()) out.putIfAbsent(key, ai.packageName)
        }
        return out
    }

    fun appIcon(pkg: String) = try {
        pm.getApplicationIcon(pkg)
    } catch (_: Exception) {
        null
    }

    /** Remove downloads older than a week. */
    fun pruneOld() {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        apkDir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    fun clearDownloads() {
        apkDir.listFiles()?.forEach { it.delete() }
    }
}

fun normalizeLabel(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }
