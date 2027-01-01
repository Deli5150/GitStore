package com.deltaapps.gitstore.ui

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deltaapps.gitstore.BuildConfig
import com.deltaapps.gitstore.GitStoreApp
import com.deltaapps.gitstore.data.SELF_REPO
import com.deltaapps.gitstore.data.Versions
import com.deltaapps.gitstore.data.ApkInstaller
import com.deltaapps.gitstore.data.AppExtras
import com.deltaapps.gitstore.data.DlState
import com.deltaapps.gitstore.data.Feeds
import com.deltaapps.gitstore.data.UpdateNotifier
import com.deltaapps.gitstore.data.PackageFinder
import com.deltaapps.gitstore.data.normalizeLabel
import com.deltaapps.gitstore.data.GhAsset
import com.deltaapps.gitstore.data.GhRate
import com.deltaapps.gitstore.data.GhRelease
import com.deltaapps.gitstore.data.GhRepo
import com.deltaapps.gitstore.data.GhUser
import com.deltaapps.gitstore.data.GitHubException
import com.deltaapps.gitstore.data.GoogleAccount
import com.deltaapps.gitstore.data.GoogleSync
import com.deltaapps.gitstore.data.SyncConsentRequired
import com.deltaapps.gitstore.data.SyncData
import com.deltaapps.gitstore.data.IconFinder
import com.deltaapps.gitstore.data.LauncherIcons
import com.deltaapps.gitstore.data.NotFoundException
import com.deltaapps.gitstore.data.ReadmeParser
import com.deltaapps.gitstore.data.SavedApp
import com.deltaapps.gitstore.data.Snapshot
import com.deltaapps.gitstore.data.StoreApp
import com.deltaapps.gitstore.data.StoreBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.Base64

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Error(val message: String) : Load<Nothing>
}

/** A followed repo. app == null && error == null means it is still loading. */
data class FollowEntry(val key: String, val app: StoreApp? = null, val error: String? = null)

sealed interface UiEvent {
    data class Launch(val intent: Intent) : UiEvent
    data class Message(val text: String) : UiEvent
    /** Google needs the user to choose an account or approve access. */
    data class Authorize(val intent: PendingIntent) : UiEvent
    /** Ask Android for permission to post update notifications. */
    data object RequestNotifications : UiEvent
}

data class SyncStatus(val busy: Boolean = false, val error: String? = null, val lastSynced: Long = 0)

/** Unavailable: the repo has no APK to install; its button opens it on GitHub. */
enum class InstallStatus { NotInstalled, Installed, UpdateAvailable, Unavailable }

/** Installed state and icon for one app, worked out off the main thread. */
data class InstallInfo(val status: InstallStatus, val icon: ImageBitmap?)

/** The installed copy was signed with another key; it must be uninstalled first. */
data class SignatureConflict(val appName: String, val pkg: String, val file: File)

private data class PendingInstall(val file: File, val afterUninstallOf: String? = null)

class StoreViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as GitStoreApp
    val prefs = app.prefs
    private val github = app.github
    private val installer = ApkInstaller(application)
    private val gate = Semaphore(6)

    private val _home = MutableStateFlow<Load<List<StoreApp>>>(Load.Loading)
    val home = _home.asStateFlow()

    private val _profile = MutableStateFlow<GhUser?>(null)
    val profile = _profile.asStateFlow()

    private val _following = MutableStateFlow(prefs.followed.map { FollowEntry(it) })
    val following = _following.asStateFlow()

    private val _followBusy = MutableStateFlow(false)
    val followBusy = _followBusy.asStateFlow()

    private val _extras = MutableStateFlow<Map<String, AppExtras>>(emptyMap())
    val extras = _extras.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val downloads = _downloads.asStateFlow()

    /** Bumped whenever installed packages may have changed (on resume). */
    private val _tick = MutableStateFlow(0)
    val tick = _tick.asStateFlow()

    /**
     * GET / OPEN / UPDATE state and installed icon for every listed app. Asking the package
     * manager is slow, so this is computed in the background and list rows only read it;
     * doing it while composing rows made scrolling stutter.
     */
    private val _installs = MutableStateFlow<Map<String, InstallInfo>>(emptyMap())
    val installs = _installs.asStateFlow()

    /** The Delta Apps list includes the owner's repos without an APK. */
    private val _showAllRepos = MutableStateFlow(prefs.showAllRepos)
    val showAllRepos = _showAllRepos.asStateFlow()

    fun setShowAllRepos(value: Boolean) {
        prefs.showAllRepos = value
        _showAllRepos.value = value
    }

    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    private val _rate = MutableStateFlow<Load<GhRate>>(Load.Loading)
    val rate = _rate.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    private val extrasRequested = mutableSetOf<String>()
    private val jobs = mutableMapOf<String, Job>()
    private var pendingInstall: PendingInstall? = null

    /** A newer GitStore release, if there is one. */
    private val _selfUpdate = MutableStateFlow<StoreApp?>(null)
    val selfUpdate = _selfUpdate.asStateFlow()

    /** Status line for Settings: checking, up to date, error. */
    private val _selfStatus = MutableStateFlow<String?>(null)
    val selfStatus = _selfStatus.asStateFlow()

    val currentVersion: String = BuildConfig.VERSION_NAME

    private val _conflict = MutableStateFlow<SignatureConflict?>(null)
    val conflict = _conflict.asStateFlow()

    /** The text in the search field, kept with its results. */
    val searchQuery = MutableStateFlow("")

    /** null = nothing searched yet. */
    private val _search = MutableStateFlow<Load<List<GhRepo>>?>(null)
    val search = _search.asStateFlow()

    /** Repos with a follow or open in progress. */
    private val _busyRepos = MutableStateFlow<Set<String>>(emptySet())
    val busyRepos = _busyRepos.asStateFlow()

    /** Apps opened from search that aren't in either list. */
    private val previews = mutableMapOf<String, StoreApp>()
    private val iconCache = mutableMapOf<String, ImageBitmap?>()
    private val snapshotFile = File(application.filesDir, "snapshot.json")
    private val launcherIcons = LauncherIcons(github, File(application.filesDir, "icons"))
    private val packageFinder = PackageFinder(github)

    /** All of the owner's repos (with or without APKs), from the last repo list. */
    @Volatile private var ownerRepos: List<GhRepo> = emptyList()

    /** Installed apps by normalised label; rebuilt when packages change. */
    @Volatile private var labelIndex: Map<String, String>? = null

    /** Installing, updating or removing any app refreshes the GET / OPEN / UPDATE buttons. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = packagesChanged()
    }

    // Google Sync
    private val googleSync = GoogleSync(application, github.json)

    private val _account = MutableStateFlow(
        prefs.googleAccount?.let { runCatching { github.json.decodeFromString<GoogleAccount>(it) }.getOrNull() },
    )
    val account = _account.asStateFlow()

    private val _sync = MutableStateFlow(SyncStatus(lastSynced = prefs.syncLastSynced))
    val sync = _sync.asStateFlow()

    /** Bumped when synced settings arrive from the cloud, so Settings re-reads them. */
    private val _settingsRev = MutableStateFlow(0)
    val settingsRev = _settingsRev.asStateFlow()

    /** False until the first-launch sign-in screen is finished. */
    private val _onboarded = MutableStateFlow(prefs.onboarded || _account.value != null)
    val onboarded = _onboarded.asStateFlow()

    /** Leaves the welcome screen (after signing in, or "Not Now"). */
    fun finishOnboarding() {
        prefs.onboarded = true
        _onboarded.value = true
    }

    private var pushJob: Job? = null
    private var syncJob: Job? = null

    init {
        ContextCompat.registerReceiver(
            application,
            packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        restoreSnapshot()
        viewModelScope.launch {
            combine(_home, _following, _extras, _tick) { _, _, _, _ -> }
                .collectLatest {
                    delay(80) // coalesce bursts (several READMEs arriving at once)
                    _installs.value = withContext(Dispatchers.Default) { computeInstalls() }
                }
        }
        viewModelScope.launch(Dispatchers.IO) { installer.pruneOld() }
        refreshAll(force = false)
        checkSelfUpdate()
        if (_account.value != null) syncNow(interactive = false)
    }

    // region Google Sync

    fun signIn() {
        if (_sync.value.busy) return
        _sync.update { it.copy(busy = true, error = null) }
        syncJob = viewModelScope.launch {
            try {
                completeSignIn(googleSync.token())
            } catch (e: CancellationException) {
                throw e
            } catch (e: SyncConsentRequired) {
                _events.tryEmit(UiEvent.Authorize(e.intent))
            } catch (e: Exception) {
                _sync.update { it.copy(error = e.message ?: "Couldn't sign in.") }
            } finally {
                _sync.update { it.copy(busy = false) }
            }
        }
    }

    /** Result of the Google account / consent screen. */
    fun onAuthorizationResult(ok: Boolean, data: Intent?) {
        if (!ok) {
            _sync.update { it.copy(busy = false, error = if (_account.value == null) null else it.error) }
            return
        }
        _sync.update { it.copy(busy = true, error = null) }
        syncJob = viewModelScope.launch {
            try {
                val token = googleSync.tokenFrom(data)
                if (_account.value == null) completeSignIn(token) else syncWith(token, first = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _sync.update { it.copy(error = e.message ?: "Couldn't sign in.") }
            } finally {
                _sync.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun completeSignIn(token: String) {
        val account = googleSync.account(token)
        prefs.googleAccount = github.json.encodeToString(GoogleAccount.serializer(), account)
        prefs.syncFileId = null
        _account.value = account
        finishOnboarding()
        syncWith(token, first = true)
        emit("Signed in as ${account.email}.")
    }

    /** Pulls newer settings from Google Drive, or pushes this device's if they're newer. */
    fun syncNow(interactive: Boolean = true) {
        if (_account.value == null || _sync.value.busy) return
        _sync.update { it.copy(busy = true, error = null) }
        syncJob = viewModelScope.launch {
            try {
                syncWith(googleSync.token(), first = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SyncConsentRequired) {
                if (interactive) _events.tryEmit(UiEvent.Authorize(e.intent))
                else _sync.update { it.copy(error = "Sign in again to keep syncing.") }
            } catch (e: Exception) {
                _sync.update { it.copy(error = e.message ?: "Couldn't sync.") }
            } finally {
                _sync.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun syncWith(token: String, first: Boolean) {
        val (fileId, remote) = googleSync.download(token)
        val local = localSyncData()
        val result = when {
            remote == null -> local
            // First sign-in on this device: restore the backup, keeping apps followed here too.
            first -> remote.copy(
                updatedAt = System.currentTimeMillis(),
                githubToken = remote.githubToken ?: local.githubToken,
                followed = (remote.followed + local.followed).distinctBy { it.lowercase() },
            )
            remote.updatedAt > local.updatedAt -> remote
            else -> local
        }
        if (result != local) applySyncData(result)
        if (result != remote) prefs.syncFileId = googleSync.upload(token, fileId ?: prefs.syncFileId, result)
        else if (fileId != null) prefs.syncFileId = fileId
        val now = System.currentTimeMillis()
        prefs.syncLastSynced = now
        _sync.update { it.copy(error = null, lastSynced = now) }
    }

    private fun localSyncData() = SyncData(
        updatedAt = prefs.syncChangedAt,
        owner = prefs.owner,
        githubToken = prefs.token,
        includePrereleases = prefs.includePrereleases,
        selfBetas = prefs.selfBetas,
        followed = prefs.followed,
    )

    private fun applySyncData(data: SyncData) {
        val ownerChanged = data.owner != null && !data.owner.equals(prefs.owner, true)
        val prereleasesChanged = data.includePrereleases != prefs.includePrereleases
        val betasChanged = data.selfBetas != prefs.selfBetas
        val followedChanged = data.followed.map { it.lowercase() } != prefs.followed.map { it.lowercase() }
        data.owner?.let { prefs.owner = it }
        prefs.token = data.githubToken
        prefs.includePrereleases = data.includePrereleases
        prefs.selfBetas = data.selfBetas
        prefs.followed = data.followed.filterNot(::isSelf)
        prefs.syncChangedAt = data.updatedAt
        _settingsRev.update { it + 1 }
        if (ownerChanged) {
            _home.value = Load.Loading
            _profile.value = null
        }
        if (ownerChanged || prereleasesChanged || followedChanged) {
            viewModelScope.launch {
                joinAll(launch { loadHome() }, launch { loadFollowing() })
                saveSnapshot()
            }
        }
        if (betasChanged) checkSelfUpdate()
    }

    /** A synced setting changed here; upload it shortly. */
    private fun markChanged() {
        prefs.syncChangedAt = System.currentTimeMillis()
        if (_account.value == null) return
        pushJob?.cancel()
        pushJob = viewModelScope.launch {
            delay(1500)
            syncJob?.join()
            syncNow(interactive = false)
        }
    }

    fun signOut() {
        pushJob?.cancel()
        syncJob?.cancel()
        viewModelScope.launch {
            val token = runCatching { googleSync.token() }.getOrNull()
            googleSync.signOut(token)
        }
        prefs.googleAccount = null
        prefs.syncFileId = null
        prefs.syncLastSynced = 0
        _account.value = null
        _sync.value = SyncStatus()
        emit("Signed out. Your settings stay on this device.")
    }

    // endregion

    // region Self update

    fun checkSelfUpdate(manual: Boolean = false) {
        viewModelScope.launch {
            _selfStatus.value = "Checking…"
            try {
                val repo = github.repo(SELF_REPO)
                val releases = releasesFor(SELF_REPO, force = manual)
                val latest = StoreBuilder.build(repo, releases, prefs.selfBetas)
                val tag = latest?.latest?.tag
                if (latest != null && tag != null && Versions.compare(tag, currentVersion) > 0) {
                    _selfUpdate.value = latest
                    _selfStatus.value = "Version ${Fmt.version(tag)} is available"
                } else {
                    _selfUpdate.value = null
                    _selfStatus.value = "GitStore is up to date"
                    if (manual) emit("GitStore is up to date.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _selfStatus.value = "Couldn't check for updates"
                if (manual) emit(e.message ?: "Couldn't check for updates.")
            }
        }
    }

    fun setSelfBetas(value: Boolean) {
        prefs.selfBetas = value
        markChanged()
        checkSelfUpdate()
    }

    fun installSelfUpdate() {
        val update = _selfUpdate.value ?: return
        if (_downloads.value[update.key] is DlState.Downloading) cancelDownload(update.key)
        else download(update, update.latest ?: return, update.apk ?: return)
    }

    // endregion

    // region Snapshot

    private fun rebuild(saved: SavedApp): StoreApp? =
        StoreBuilder.build(saved.repo, saved.releases, prefs.includePrereleases, requireApk = false)

    /** Show the last known store immediately, before the network answers. */
    private fun restoreSnapshot() {
        val snap = runCatching {
            if (snapshotFile.exists()) github.json.decodeFromString<Snapshot>(snapshotFile.readText()) else null
        }.getOrNull() ?: return
        if (snap.owner.equals(prefs.owner, true)) {
            _profile.value = snap.profile
            val apps = snap.home.filterNot { isSelf(it.repo.fullName) }.mapNotNull(::rebuild)
            if (apps.isNotEmpty()) _home.value = Load.Ready(apps)
        }
        _extras.value = snap.extras
        val saved = snap.following.associateBy { it.repo.fullName.lowercase() }
        _following.value = prefs.followed.map { key -> FollowEntry(key, saved[key.lowercase()]?.let(::rebuild)) }
    }

    private fun saveSnapshot() {
        val home = (_home.value as? Load.Ready)?.value.orEmpty()
        val snap = Snapshot(
            owner = prefs.owner,
            profile = _profile.value,
            home = home.map { SavedApp(it.repo, it.releases) },
            following = _following.value.mapNotNull { e -> e.app?.let { SavedApp(it.repo, it.releases) } },
            extras = _extras.value.filterValues { it.iconUrl != null || it.readme != null },
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val tmp = File(snapshotFile.parentFile, "snapshot.json.tmp")
                tmp.writeText(github.json.encodeToString(Snapshot.serializer(), snap))
                tmp.renameTo(snapshotFile)
            }
        }
    }

    // endregion

    // region Loading

    /** Pull-to-refresh: asks GitHub for fresh data. */
    fun refresh() = refreshAll(force = true)

    private fun refreshAll(force: Boolean) {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            joinAll(launch { loadHome(force) }, launch { loadFollowing(force) })
            _refreshing.value = false
            saveSnapshot()
        }
    }

    private suspend fun buildApp(repo: GhRepo, force: Boolean = false): StoreApp? =
        StoreBuilder.build(repo, releasesFor(repo.fullName, force), prefs.includePrereleases, requireApk = false)

    /**
     * A repo's releases, spending a GitHub API request only when needed. GitHub's release feed
     * (github.com/owner/repo/releases.atom) is free and changes whenever a release is added or
     * edited; while it's unchanged, the saved copy is used. Saved copies are still refreshed
     * every few hours (every hour on pull-to-refresh) so download counts don't go stale.
     */
    private suspend fun releasesFor(key: String, force: Boolean): List<GhRelease> {
        val sig = github.feed("https://github.com/$key/releases.atom")?.let { Feeds.signature(Feeds.entries(it)) }
        val now = System.currentTimeMillis()
        val fetchedAt = prefs.releasesFetchedAt(key)
        // Never timed (data saved by an older GitStore): trust it while the feed agrees.
        val age = if (fetchedAt == 0L) 0L else now - fetchedAt
        val maxAge = if (force) RELEASES_FORCED_MAX_AGE_MS else RELEASES_MAX_AGE_MS
        if (sig != null && sig == prefs.feedSignature(key) && age in 0 until maxAge) {
            github.releasesCached(key)?.let {
                if (fetchedAt == 0L) prefs.setReleasesFetchedAt(key, now)
                return it
            }
        }
        // Feed changed (or unreadable): ask the API.
        val releases = gate.withPermit { github.releases(key, force = force || sig != null) }
        if (sig != null) prefs.setFeedSignature(key, sig)
        prefs.setReleasesFetchedAt(key, System.currentTimeMillis())
        return releases
    }

    private suspend fun loadHome(force: Boolean = false) {
        val owner = prefs.owner
        try {
            coroutineScope {
                launch { _profile.value = runCatching { github.user(owner) }.getOrNull() ?: _profile.value }
                // GitStore never lists itself; it updates through its own updater.
                val repos = github.userRepos(owner, force).filter { !it.fork && !isSelf(it.fullName) }
                ownerRepos = repos
                var firstError: Exception? = null
                val apps = repos.map { repo ->
                    async {
                        try {
                            buildApp(repo, force)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (firstError == null) firstError = e
                            null
                        }
                    }
                }.awaitAll().filterNotNull()
                    .sortedByDescending { it.updatedAt.orEmpty() }
                val err = firstError
                val previous = (_home.value as? Load.Ready)?.value.orEmpty()
                _home.value = when {
                    err == null -> Load.Ready(apps)
                    // Some repos failed (usually the rate limit): keep what we knew about them.
                    previous.isNotEmpty() -> {
                        if (force) emit(err.message ?: "Couldn't refresh everything.")
                        val fresh = apps.associateBy { it.key }
                        Load.Ready((apps + previous.filter { it.key !in fresh }).sortedByDescending { it.updatedAt.orEmpty() })
                    }
                    apps.isEmpty() -> Load.Error(err.message ?: "Couldn't load apps.")
                    else -> Load.Ready(apps)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotFoundException) {
            _home.value = Load.Error("No GitHub user named \"$owner\". Change the store owner in Settings.")
        } catch (e: Exception) {
            // Keep showing what we had (e.g. from the snapshot); only complain if asked to refresh.
            if (_home.value !is Load.Ready) _home.value = Load.Error(e.message ?: "Couldn't load apps.")
            else if (force) emit(e.message ?: "Couldn't refresh.")
        }
    }

    private suspend fun loadFollowing(force: Boolean = false) = coroutineScope {
        if (prefs.followed.any(::isSelf)) prefs.followed = prefs.followed.filterNot(::isSelf)
        val keys = prefs.followed
        val previous = _following.value.associateBy { it.key }
        _following.value = keys.map { previous[it] ?: FollowEntry(it) }
        val loaded = keys.map { key ->
            async {
                try {
                    // Repo details (stars, description) are cached for hours; releases are what matter.
                    val repo = gate.withPermit { github.repo(key) }
                    val built = buildApp(repo, force)
                    FollowEntry(key, built, if (built == null) "Couldn't load this repo." else null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FollowEntry(key, previous[key]?.app, e.message ?: "Couldn't load.")
                }
            }
        }.awaitAll()
        // Entries may have been added or removed while loading.
        val current = prefs.followed
        val byKey = loaded.associateBy { it.key }
        _following.value = current.map { byKey[it] ?: _following.value.firstOrNull { e -> e.key == it } ?: FollowEntry(it) }
    }

    fun ensureExtras(storeApp: StoreApp) {
        val key = storeApp.key
        synchronized(extrasRequested) { if (!extrasRequested.add(key)) return }
        viewModelScope.launch {
            val result = try {
                loadExtras(storeApp.repo, storeApp.hasApk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("GitStore", "Couldn't load README/icon for $key", e)
                synchronized(extrasRequested) { extrasRequested.remove(key) }
                AppExtras()
            }
            _extras.update { it + (key to result) }
            // Package names may have arrived: re-check installed state.
            if (result.packages.isNotEmpty()) _tick.update { it + 1 }
        }
    }

    /** For repos without an APK, skips the package-name search and the file-tree API call. */
    private suspend fun loadExtras(repo: GhRepo, isApp: Boolean = true): AppExtras = coroutineScope {
        val owner = repo.owner.login
        val branch = repo.defaultBranch
        // The app's own launcher icon, read from its source (raw files, no API calls).
        val launcher = async { runCatching { launcherIcons.find(owner, repo.name, branch) }.getOrNull() }
        val packages = async {
            if (!isApp) emptyList()
            else runCatching { packageFinder.find(owner, repo.name, branch) }.getOrNull().orEmpty()
        }
        // Raw README first (free), then the API (finds READMEs in docs/ or .github/).
        val raw = github.readmeRaw(owner, repo.name, branch)
        val (readmePath, text) = raw ?: gate.withPermit { github.readme(repo.fullName) }?.let { api ->
            api.path to api.content?.let { content ->
                withContext(Dispatchers.Default) { String(Base64.getMimeDecoder().decode(content), Charsets.UTF_8) }
            }
        } ?: (null to null)
        val dir = readmePath?.substringBeforeLast('/', "")?.let { if (it.isEmpty()) "" else "$it/" }.orEmpty()
        val parsed = text?.let {
            withContext(Dispatchers.Default) { ReadmeParser.parse(it, owner, repo.name, branch, dir) }
        }
        var icon = launcher.await() ?: parsed?.iconUrl
        if (icon == null && isApp) {
            // Look through the whole repo: manifests in other folders, then any icon-like image.
            val tree = runCatching { gate.withPermit { github.tree(repo.fullName, branch) } }.getOrNull()
            if (tree != null) {
                val paths = tree.tree.filter { it.type == "blob" }.map { it.path }.toSet()
                icon = runCatching { launcherIcons.find(owner, repo.name, branch, paths) }.getOrNull()
                    ?: IconFinder.find(tree, owner, repo.name, branch)
            }
        }
        AppExtras(
            title = parsed?.title,
            iconUrl = icon,
            screenshots = parsed?.screenshots.orEmpty(),
            readme = parsed?.body?.takeIf { it.isNotBlank() },
            packages = packages.await(),
        )
    }

    fun appByKey(key: String): StoreApp? =
        (home.value as? Load.Ready)?.value?.firstOrNull { it.key.equals(key, true) }
            ?: _following.value.firstNotNullOfOrNull { e -> e.app?.takeIf { it.key.equals(key, true) || e.key.equals(key, true) } }
            ?: synchronized(previews) { previews[key.lowercase()] }

    fun isOwnerApp(key: String) = (home.value as? Load.Ready)?.value?.any { it.key.equals(key, true) } == true

    private fun isSelf(fullName: String) = fullName.equals(SELF_REPO, true)

    fun isFollowed(key: String) = prefs.followed.any { it.equals(key, true) }

    // endregion

    // region Following

    fun follow(input: String, onDone: (Boolean) -> Unit = {}) {
        val target = parseTarget(input)
        if (target == null) {
            emit("Enter owner/repo, a GitHub link or a username.")
            return onDone(false)
        }
        viewModelScope.launch {
            _followBusy.value = true
            try {
                if ('/' in target) {
                    if (isSelf(target)) {
                        emit("You're already using GitStore. It updates itself from Settings.")
                    } else if (isFollowed(target)) {
                        emit("You already follow $target.")
                    } else {
                        val repo = github.repo(target)
                        val built = buildApp(repo)
                        if (built == null) {
                            emit("Couldn't load ${repo.fullName}.")
                        } else {
                            addFollowed(listOf(built))
                            emit("Added ${built.fallbackName}.")
                            onDone(true)
                            return@launch
                        }
                    }
                } else {
                    val repos = github.userRepos(target).filter { !it.fork && !isSelf(it.fullName) && !isFollowed(it.fullName) }
                    val apps = coroutineScope {
                        // A whole account: only the repos that ship an APK, so it isn't flooded.
                        repos.map { r -> async { runCatching { buildApp(r) }.getOrNull() } }.awaitAll()
                            .filterNotNull().filter { it.hasApk }
                    }
                    if (apps.isEmpty()) emit("No new apps with APKs found for $target.")
                    else {
                        addFollowed(apps)
                        emit("Added ${apps.size} app${if (apps.size == 1) "" else "s"} from $target.")
                        onDone(true)
                        return@launch
                    }
                }
                onDone(false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotFoundException) {
                emit("Couldn't find $target on GitHub.")
                onDone(false)
            } catch (e: Exception) {
                emit(e.message ?: "Couldn't add $target.")
                onDone(false)
            } finally {
                _followBusy.value = false
            }
        }
    }

    /** Another app handed over a repository: follow it, unless it's in the store already, and show its page. */
    fun followAndOpen(link: String) {
        val target = looksLikeRepo(link) ?: return emit("That isn't a GitHub repository.")
        if (isSelf(target)) return emit("You're already using GitStore. It updates itself from Settings.")
        if (isFollowed(target) || isOwnerApp(target)) return requestOpen(target)
        viewModelScope.launch {
            _followBusy.value = true
            try {
                // GitStore may have only just started, and not know the owner's apps yet.
                if (target.substringBefore('/').equals(prefs.owner, true)) {
                    withTimeoutOrNull(5_000) { home.first { it is Load.Ready } }
                    if (isOwnerApp(target)) return@launch requestOpen(target)
                }
                // A renamed repository answers with its new name.
                val repo = github.repo(target)
                val key = repo.fullName
                if (!isFollowed(key) && !isOwnerApp(key)) {
                    val built = buildApp(repo) ?: return@launch emit("Couldn't load $key.")
                    addFollowed(listOf(built))
                    emit("Following ${built.fallbackName}.")
                }
                requestOpen(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotFoundException) {
                emit("Couldn't find $target on GitHub.")
            } catch (e: Exception) {
                emit(e.message ?: "Couldn't add $target.")
            } finally {
                _followBusy.value = false
            }
        }
    }

    private fun addFollowed(apps: List<StoreApp>) {
        prefs.followed = prefs.followed + apps.map { it.key }
        // Only releases after this point are announced.
        apps.forEach { a ->
            val tag = a.latest?.tag
            if (a.hasApk && tag != null && prefs.notifiedTag(a.key) == null) prefs.setNotifiedTag(a.key, tag)
        }
        if (prefs.notifyUpdates) askForNotifications()
        _following.update { list -> list + apps.map { FollowEntry(it.key, it) } }
        saveSnapshot()
        markChanged()
    }

    fun followApp(storeApp: StoreApp) {
        if (isFollowed(storeApp.key)) return
        addFollowed(listOf(storeApp))
    }

    fun unfollow(key: String) {
        prefs.followed = prefs.followed.filterNot { it.equals(key, true) }
        _following.update { list -> list.filterNot { it.key.equals(key, true) } }
        saveSnapshot()
        markChanged()
    }

    /** Searches GitHub. Direct owner/repo input and links are handled by the screen. */
    fun searchRepos(query: String) {
        val q = query.trim()
        if (q.isEmpty()) {
            _search.value = null
            return
        }
        viewModelScope.launch {
            _search.value = Load.Loading
            _search.value = try {
                // Bias toward Android projects unless the query already says so.
                // With "all repos" on, search everything.
                val terms = if (_showAllRepos.value || q.contains("android", true) || q.contains(':')) q else "$q android"
                Load.Ready(github.searchRepos(terms).filterNot { isSelf(it.fullName) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubException) {
                Load.Error(
                    if (e.rateLimited) "GitHub's search limit was reached. Wait a minute and try again."
                    else e.message ?: "Search failed.",
                )
            } catch (e: Exception) {
                Load.Error("Search failed.")
            }
        }
    }

    fun clearSearch() {
        searchQuery.value = ""
        _search.value = null
    }

    /** Follows a repo found in search, after checking it ships an APK. */
    fun followRepo(repo: GhRepo) {
        val key = repo.fullName
        if (isFollowed(key) || key in _busyRepos.value) return
        viewModelScope.launch {
            _busyRepos.update { it + key }
            try {
                val built = appByKey(key) ?: buildApp(repo)
                if (built == null) emit("Couldn't load ${repo.fullName}.")
                else {
                    addFollowed(listOf(built))
                    emit("Following ${built.fallbackName}.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(e.message ?: "Couldn't follow ${repo.fullName}.")
            } finally {
                _busyRepos.update { it - key }
            }
        }
    }

    /** Loads a repo's releases so its store page can open, even if it isn't followed. */
    fun openRepo(repo: GhRepo, onReady: (StoreApp) -> Unit) {
        appByKey(repo.fullName)?.let { return onReady(it) }
        val key = repo.fullName
        if (key in _busyRepos.value) return
        viewModelScope.launch {
            _busyRepos.update { it + key }
            try {
                val built = buildApp(repo)
                if (built == null) emit("Couldn't open ${repo.fullName}.")
                else {
                    synchronized(previews) { previews[key.lowercase()] = built }
                    _tick.update { it + 1 }
                    onReady(built)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(e.message ?: "Couldn't open ${repo.fullName}.")
            } finally {
                _busyRepos.update { it - key }
            }
        }
    }

    fun looksLikeRepo(input: String): String? = parseTarget(input)?.takeIf { '/' in it }

    private fun parseTarget(input: String): String? {
        val s = input.trim()
            .removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .removePrefix("github.com/").removePrefix("github.com")
            .substringBefore('?').substringBefore('#')
            .trim('/')
        if (s.isEmpty()) return null
        val parts = s.split('/').filter { it.isNotEmpty() }.take(2).map { it.removeSuffix(".git") }
        val valid = Regex("^[A-Za-z0-9_.-]+$")
        if (parts.isEmpty() || parts.any { !valid.matches(it) }) return null
        return parts.joinToString("/")
    }

    // endregion

    // region Live updates

    private var liveJob: Job? = null
    private var lastRepoList = 0L
    private var ownerFeedIds: Set<String>? = null

    /**
     * While GitStore is on screen, watch for changes every minute so the store never shows
     * stale releases. GitHub's release and activity feeds are free (not API calls); the API is
     * only asked for the repos that actually changed, plus the owner's repo list every 30 minutes.
     */
    fun startLive() {
        if (liveJob?.isActive == true) return
        liveJob = viewModelScope.launch {
            delay(5_000) // let the startup load go first
            while (true) {
                try {
                    checkForChanges()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("GitStore", "Live update check failed", e)
                }
                delay(LIVE_INTERVAL_MS)
            }
        }
    }

    fun stopLive() {
        liveJob?.cancel()
        liveJob = null
    }

    private suspend fun checkForChanges() = coroutineScope {
        if (_refreshing.value) return@coroutineScope
        val owner = prefs.owner
        var changed = false

        // New, renamed, archived or removed repos; descriptions and stars.
        if (System.currentTimeMillis() - lastRepoList > REPO_LIST_INTERVAL_MS) {
            runCatching { github.userRepos(owner, force = true) }.getOrNull()?.let { list ->
                lastRepoList = System.currentTimeMillis()
                val repos = list.filter { !it.fork && !isSelf(it.fullName) }
                ownerRepos = repos
                val byKey = repos.associateBy { it.fullName.lowercase() }
                (_home.value as? Load.Ready)?.value?.let { apps ->
                    val kept = apps.mapNotNull { a -> byKey[a.key.lowercase()]?.let { a.copy(repo = it) } }
                    if (kept != apps) {
                        _home.value = Load.Ready(kept)
                        changed = true
                    }
                }
            }
        }

        // Pushes (README, icon, screenshots) show up in the owner's activity feed.
        val activity = github.feed("https://github.com/$owner.atom")?.let(Feeds::entries)
        if (activity != null) {
            val seen = ownerFeedIds
            ownerFeedIds = activity.map { it.id }.toSet()
            if (seen != null) {
                val fresh = activity.filter { it.id !in seen }
                if (fresh.any { ":CreateEvent/" in it.id || ":create/" in it.id }) lastRepoList = 0
                fresh.mapNotNull { Feeds.repoOf(it.link) }.distinctBy { it.lowercase() }.forEach(::reloadExtras)
            }
        }

        // Releases: one free feed per repo; reload only the ones whose feed changed.
        val homeKeys = ownerRepos.map { it.fullName }
        val keys = (homeKeys + prefs.followed).distinctBy { it.lowercase() }
        val updates = keys.map { key ->
            async {
                gate.withPermit {
                    val entries = github.feed("https://github.com/$key/releases.atom")?.let(Feeds::entries)
                        ?: return@withPermit null
                    val sig = Feeds.signature(entries)
                    val stored = prefs.feedSignature(key)
                    val stale = if (stored != null) stored != sig else {
                        // First look at this repo: compare with what we already show.
                        val known = appByKey(key)?.releases?.map { it.tag }.orEmpty()
                        val top = entries.firstOrNull()?.let { Feeds.tagOf(it.link) }
                        top != null && top !in known
                    }
                    if (!stale) {
                        if (stored == null) prefs.setFeedSignature(key, sig)
                        return@withPermit null
                    }
                    key to sig
                }
            }
        }.awaitAll().filterNotNull()
        for ((key, sig) in updates) {
            if (reloadRepo(key, isHome = homeKeys.any { it.equals(key, true) })) {
                prefs.setFeedSignature(key, sig)
                changed = true
            }
        }
        if (changed) saveSnapshot()
    }

    /** Fetches one repo's info and releases from the API and puts them in the lists. */
    private suspend fun reloadRepo(key: String, isHome: Boolean): Boolean = try {
        val repo = ownerRepos.firstOrNull { it.fullName.equals(key, true) } ?: gate.withPermit { github.repo(key) }
        val built = buildApp(repo, force = true)
        if (isHome) {
            (_home.value as? Load.Ready)?.value?.let { apps ->
                val others = apps.filterNot { it.key.equals(key, true) }
                _home.value = Load.Ready((others + listOfNotNull(built)).sortedByDescending { it.updatedAt.orEmpty() })
            }
        }
        if (prefs.followed.any { it.equals(key, true) }) {
            _following.update { list ->
                list.map { e ->
                    if (!e.key.equals(key, true)) e
                    else FollowEntry(e.key, built ?: e.app, if (built == null && e.app == null) "Couldn't load this repo." else null)
                }
            }
        }
        if (built != null) synchronized(previews) { previews[key.lowercase()]?.let { previews[key.lowercase()] = built } }
        _tick.update { it + 1 }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("GitStore", "Couldn't reload $key", e)
        false
    }

    /** Re-reads README, icon and package name after a push. */
    private fun reloadExtras(key: String) {
        val storeApp = appByKey(key) ?: return
        github.evict(storeApp.key)
        synchronized(extrasRequested) { extrasRequested.remove(storeApp.key) }
        ensureExtras(storeApp)
    }

    // endregion

    // region Install

    /**
     * The installed package for an app, if any: the one GitStore installed, else a package
     * name from the app's source, else an installed app with the same name.
     */
    private fun installedPackage(storeApp: StoreApp): String? {
        val key = storeApp.key
        if (key.equals(SELF_REPO, true)) return getApplication<Application>().packageName
        prefs.packageFor(key)?.takeIf { installer.installed(it) != null }?.let { return it }
        val extras = _extras.value[key]
        extras?.packages?.firstOrNull { installer.installed(it) != null }?.let { return it }
        val labels = labelIndex ?: installer.installedLabels().also { labelIndex = it }
        return listOfNotNull(extras?.title, storeApp.fallbackName, storeApp.repo.name)
            .map(::normalizeLabel).filter { it.length >= 3 }.distinct()
            .firstNotNullOfOrNull { labels[it] }
    }

    private fun installedPackage(key: String): String? =
        appByKey(key)?.let(::installedPackage)
            ?: getApplication<Application>().packageName.takeIf { key.equals(SELF_REPO, true) }

    fun statusOf(storeApp: StoreApp): InstallStatus {
        val latest = storeApp.latest
        if (!storeApp.hasApk || latest == null) return InstallStatus.Unavailable
        val pkg = installedPackage(storeApp) ?: return InstallStatus.NotInstalled
        val info = installer.installed(pkg) ?: return InstallStatus.NotInstalled
        val installedName = info.versionName.orEmpty()
        if (isBetaBuild(storeApp, installedName)) {
            // On a beta: only the newest full release counts as an update, and only if it's newer.
            val stable = storeApp.releases.firstOrNull { !it.prerelease && it.apks.isNotEmpty() }
                ?: return InstallStatus.Installed
            return if (Versions.compare(installedName, stable.tag) < 0) InstallStatus.UpdateAvailable
            else InstallStatus.Installed
        }
        val expected = if (prefs.packageFor(storeApp.key) == pkg) prefs.versionCodeFor(storeApp.key, latest.tag) else -1
        if (expected > 0) {
            return if (PackageInfoCompat.getLongVersionCode(info) >= expected) InstallStatus.Installed
            else InstallStatus.UpdateAvailable
        }
        val upToDate = if (installedName.any(Char::isDigit) && latest.tag.any(Char::isDigit)) {
            // Newer than the latest listed release (say, a beta) also counts as up to date.
            Versions.compare(installedName, latest.tag) >= 0
        } else {
            // Tags that aren't version numbers: installed or updated since the release came out.
            val published = latest.publishedAt?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
            published == null || info.lastUpdateTime >= published
        }
        return if (upToDate) InstallStatus.Installed else InstallStatus.UpdateAvailable
    }

    /** True when the installed build is a beta: a "-beta"-style version name, or one matching a pre-release tag. */
    private fun isBetaBuild(storeApp: StoreApp, installedName: String): Boolean {
        if (installedName.none(Char::isDigit)) return false
        if (Versions.isPrerelease(installedName)) return true
        return storeApp.releases.any { it.prerelease && it.tag.any(Char::isDigit) && Versions.compare(installedName, it.tag) == 0 }
    }

    fun installedIcon(key: String): ImageBitmap? = synchronized(iconCache) {
        iconCache.getOrPut(key) {
            val pkg = installedPackage(key) ?: return@getOrPut null
            installer.appIcon(pkg)?.let { runCatching { it.toBitmap(192, 192).asImageBitmap() }.getOrNull() }
        }
    }

    private fun computeInstalls(): Map<String, InstallInfo> {
        val apps = (home.value as? Load.Ready)?.value.orEmpty() +
            _following.value.mapNotNull { it.app } +
            synchronized(previews) { previews.values.toList() }
        val out = HashMap<String, InstallInfo>()
        for (a in apps) {
            if (a.key in out) continue
            if (!a.hasApk) {
                out[a.key] = InstallInfo(InstallStatus.Unavailable, null)
                continue
            }
            out[a.key] = runCatching { InstallInfo(statusOf(a), installedIcon(a.key)) }
                .getOrDefault(InstallInfo(InstallStatus.NotInstalled, null))
        }
        return out
    }

    private fun packagesChanged() {
        labelIndex = null
        synchronized(iconCache) { iconCache.clear() }
        _tick.update { it + 1 }
    }

    /** The main GET / OPEN / UPDATE button, or cancel while downloading. */
    fun primaryAction(storeApp: StoreApp) {
        if (_downloads.value[storeApp.key] is DlState.Downloading) return cancelDownload(storeApp.key)
        val latest = storeApp.latest
        val apk = storeApp.apk
        if (latest == null || apk == null) return openUrl(storeApp.repo.htmlUrl)
        when (statusOf(storeApp)) {
            InstallStatus.Installed -> open(storeApp)
            InstallStatus.Unavailable -> openUrl(storeApp.repo.htmlUrl)
            else -> download(storeApp, latest, apk)
        }
    }

    fun open(storeApp: StoreApp) {
        if (storeApp.key.equals(SELF_REPO, true)) return emit("You're already in GitStore.")
        val intent = installedPackage(storeApp)?.let { installer.launchIntent(it) }
        if (intent != null) _events.tryEmit(UiEvent.Launch(intent)) else emit("This app can't be opened.")
    }

    fun cancelDownload(key: String) {
        jobs.remove(key)?.cancel()
        _downloads.update { it - key }
    }

    fun download(storeApp: StoreApp, release: GhRelease, asset: GhAsset) {
        val key = storeApp.key
        if (jobs[key]?.isActive == true) return
        jobs[key] = viewModelScope.launch {
            _downloads.update { it + (key to DlState.Downloading(0f)) }
            try {
                val safe = "${storeApp.repo.name}-${release.tag}-${asset.name}".replace(Regex("[^A-Za-z0-9._-]"), "_")
                val file = File(installer.apkDir, safe)
                if (!file.exists() || (asset.size > 0 && file.length() != asset.size)) {
                    installer.download(asset.url, file) { p ->
                        _downloads.update { it + (key to DlState.Downloading(p)) }
                    }
                }
                val info = withContext(Dispatchers.IO) { installer.inspect(file) }
                    ?: run { file.delete(); throw IOException("The downloaded file isn't a valid APK.") }
                prefs.setPackage(key, info.packageName)
                prefs.setVersionCode(key, release.tag, PackageInfoCompat.getLongVersionCode(info))
                synchronized(iconCache) { iconCache.remove(key) }
                val matches = withContext(Dispatchers.IO) { installer.signaturesMatch(file, info.packageName) }
                if (matches) requestInstall(file)
                else _conflict.value = SignatureConflict(
                    appName = info.applicationInfo?.loadLabel(getApplication<Application>().packageManager)?.toString()
                        ?: storeApp.fallbackName,
                    pkg = info.packageName,
                    file = file,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(e.message ?: "Download failed.")
            } finally {
                _downloads.update { it - key }
                jobs.remove(key)
            }
        }
    }

    /** User agreed to remove the differently-signed copy; install once it's gone. */
    fun resolveConflict(uninstall: Boolean) {
        val c = _conflict.value ?: return
        _conflict.value = null
        if (!uninstall) return
        pendingInstall = PendingInstall(c.file, afterUninstallOf = c.pkg)
        _events.tryEmit(UiEvent.Launch(installer.uninstallIntent(c.pkg)))
    }

    private fun requestInstall(file: File) {
        if (installer.canInstall()) {
            _events.tryEmit(UiEvent.Launch(installer.installIntent(file)))
        } else {
            pendingInstall = PendingInstall(file)
            emit("Allow GitStore to install apps, then come back.")
            _events.tryEmit(UiEvent.Launch(installer.permissionIntent()))
        }
    }

    fun onResume() {
        if (_account.value != null && System.currentTimeMillis() - _sync.value.lastSynced > 10 * 60_000) {
            syncNow(interactive = false)
        }
        // Re-check installed versions; icons stay cached (the package receiver clears them on changes).
        labelIndex = null
        _tick.update { it + 1 }
        val pending = pendingInstall ?: return
        val blocker = pending.afterUninstallOf
        if (blocker != null) {
            // Still installed: the user cancelled the uninstall.
            if (installer.installed(blocker) != null) {
                pendingInstall = null
                return
            }
            pendingInstall = null
            requestInstall(pending.file)
            return
        }
        if (installer.canInstall()) {
            pendingInstall = null
            _events.tryEmit(UiEvent.Launch(installer.installIntent(pending.file)))
        }
    }

    // endregion

    // region Settings

    fun setOwner(login: String) {
        val clean = login.trim().removePrefix("@")
        if (clean.isEmpty() || clean.equals(prefs.owner, true)) return
        prefs.owner = clean
        markChanged()
        _home.value = Load.Loading
        _profile.value = null
        viewModelScope.launch { loadHome() }
    }

    fun setToken(token: String) {
        val clean = token.trim().ifEmpty { null }
        if (clean != prefs.token) {
            prefs.token = clean
            markChanged()
        }
        refreshRate()
    }

    fun setNotifyUpdates(value: Boolean) {
        prefs.notifyUpdates = value
        if (value) askForNotifications()
    }

    /** True if update notifications are on in GitStore but blocked by Android. */
    fun notificationsBlocked(): Boolean =
        prefs.notifyUpdates && !UpdateNotifier.canNotify(getApplication())

    /** Once, after the welcome screen: ask so Delta Apps updates can be announced. */
    fun maybeAskForNotifications() {
        if (prefs.notifyUpdates && !prefs.askedNotifications) askForNotifications()
    }

    private fun askForNotifications() {
        if (!UpdateNotifier.canNotify(getApplication())) _events.tryEmit(UiEvent.RequestNotifications)
    }

    /** A notification was tapped: show that app. */
    private val _openRequest = MutableStateFlow<String?>(null)
    val openRequest = _openRequest.asStateFlow()
    fun requestOpen(key: String) { _openRequest.value = key }
    fun consumeOpen() { _openRequest.value = null }

    fun setIncludePrereleases(value: Boolean) {
        prefs.includePrereleases = value
        markChanged()
        refreshAll(force = false)
    }

    fun refreshRate() {
        viewModelScope.launch {
            _rate.value = Load.Loading
            _rate.value = try {
                Load.Ready(github.rateLimit())
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubException) {
                Load.Error(e.message ?: "Couldn't reach GitHub.")
            } catch (e: Exception) {
                Load.Error("Couldn't reach GitHub.")
            }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { github.clearCache() }
                installer.clearDownloads()
            }
            synchronized(extrasRequested) { extrasRequested.clear() }
            _extras.value = emptyMap()
            emit("Cache cleared.")
            refreshAll(force = false)
        }
    }

    fun openUrl(url: String) {
        _events.tryEmit(UiEvent.Launch(Intent(Intent.ACTION_VIEW, Uri.parse(url))))
    }

    fun share(storeApp: StoreApp, name: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .putExtra(Intent.EXTRA_TEXT, "$name on GitHub: ${storeApp.repo.htmlUrl}")
        _events.tryEmit(UiEvent.Launch(Intent.createChooser(send, "Share $name")))
    }

    // endregion

    private fun emit(text: String) {
        _events.tryEmit(UiEvent.Message(text))
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(packageReceiver) }
        super.onCleared()
    }

    private companion object {
        const val LIVE_INTERVAL_MS = 60_000L
        const val REPO_LIST_INTERVAL_MS = 30 * 60_000L
        const val RELEASES_MAX_AGE_MS = 6 * 3600_000L
        const val RELEASES_FORCED_MAX_AGE_MS = 3600_000L
    }
}
