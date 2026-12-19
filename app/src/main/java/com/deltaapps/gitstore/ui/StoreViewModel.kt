package com.deltaapps.gitstore.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import com.deltaapps.gitstore.data.GhAsset
import com.deltaapps.gitstore.data.GhRate
import com.deltaapps.gitstore.data.GhRelease
import com.deltaapps.gitstore.data.GhRepo
import com.deltaapps.gitstore.data.GhUser
import com.deltaapps.gitstore.data.GitHubException
import com.deltaapps.gitstore.data.IconFinder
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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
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
}

enum class InstallStatus { NotInstalled, Installed, UpdateAvailable }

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

    init {
        restoreSnapshot()
        viewModelScope.launch(Dispatchers.IO) { installer.pruneOld() }
        refreshAll(force = false)
        checkSelfUpdate()
    }

    // region Self update

    fun checkSelfUpdate(manual: Boolean = false) {
        viewModelScope.launch {
            _selfStatus.value = "Checking…"
            try {
                val repo = github.repo(SELF_REPO, force = manual)
                val releases = github.releases(SELF_REPO, force = manual)
                val latest = StoreBuilder.build(repo, releases, prefs.selfBetas)
                if (latest != null && Versions.compare(latest.latest.tag, currentVersion) > 0) {
                    _selfUpdate.value = latest
                    _selfStatus.value = "Version ${Fmt.version(latest.latest.tag)} is available"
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
        checkSelfUpdate()
    }

    fun installSelfUpdate() {
        val update = _selfUpdate.value ?: return
        if (_downloads.value[update.key] is DlState.Downloading) cancelDownload(update.key)
        else download(update, update.latest, update.apk)
    }

    // endregion

    // region Snapshot

    private fun rebuild(saved: SavedApp): StoreApp? =
        StoreBuilder.build(saved.repo, saved.releases, prefs.includePrereleases)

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

    private suspend fun buildApp(repo: GhRepo, force: Boolean = false): StoreApp? {
        val releases = gate.withPermit { github.releases(repo.fullName, force) }
        return StoreBuilder.build(repo, releases, prefs.includePrereleases)
    }

    private suspend fun loadHome(force: Boolean = false) {
        val owner = prefs.owner
        try {
            coroutineScope {
                launch { _profile.value = runCatching { github.user(owner) }.getOrNull() ?: _profile.value }
                // GitStore never lists itself; it updates through its own updater.
                val repos = github.userRepos(owner, force).filter { !it.fork && !isSelf(it.fullName) }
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
                    .sortedByDescending { it.latest.publishedAt.orEmpty() }
                val err = firstError
                val previous = (_home.value as? Load.Ready)?.value.orEmpty()
                _home.value = when {
                    err == null -> Load.Ready(apps)
                    // Some repos failed (usually the rate limit): keep what we knew about them.
                    previous.isNotEmpty() -> {
                        if (force) emit(err.message ?: "Couldn't refresh everything.")
                        val fresh = apps.associateBy { it.key }
                        Load.Ready((apps + previous.filter { it.key !in fresh }).sortedByDescending { it.latest.publishedAt.orEmpty() })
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
                    val repo = gate.withPermit { github.repo(key, force) }
                    val built = buildApp(repo, force)
                    FollowEntry(key, built, if (built == null) "No APK in this repo's releases." else null)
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
                loadExtras(storeApp.repo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("GitStore", "Couldn't load README/icon for $key", e)
                synchronized(extrasRequested) { extrasRequested.remove(key) }
                AppExtras()
            }
            _extras.update { it + (key to result) }
        }
    }

    private suspend fun loadExtras(repo: GhRepo): AppExtras {
        val owner = repo.owner.login
        val branch = repo.defaultBranch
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
        var icon = parsed?.iconUrl
        if (icon == null) {
            val tree = runCatching { gate.withPermit { github.tree(repo.fullName, branch) } }.getOrNull()
            icon = tree?.let { IconFinder.find(it, owner, repo.name, branch) }
        }
        return AppExtras(
            title = parsed?.title,
            iconUrl = icon,
            screenshots = parsed?.screenshots.orEmpty(),
            readme = parsed?.body?.takeIf { it.isNotBlank() },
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
                            emit("${repo.fullName} has no APK in its releases.")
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
                        repos.map { r -> async { runCatching { buildApp(r) }.getOrNull() } }.awaitAll().filterNotNull()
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

    private fun addFollowed(apps: List<StoreApp>) {
        prefs.followed = prefs.followed + apps.map { it.key }
        _following.update { list -> list + apps.map { FollowEntry(it.key, it) } }
        saveSnapshot()
    }

    fun followApp(storeApp: StoreApp) {
        if (isFollowed(storeApp.key)) return
        addFollowed(listOf(storeApp))
    }

    fun unfollow(key: String) {
        prefs.followed = prefs.followed.filterNot { it.equals(key, true) }
        _following.update { list -> list.filterNot { it.key.equals(key, true) } }
        saveSnapshot()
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
                val terms = if (q.contains("android", true) || q.contains(':')) q else "$q android"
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
                if (built == null) emit("${repo.fullName} has no APK in its releases.")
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
                if (built == null) emit("${repo.fullName} has no APK in its releases.")
                else {
                    synchronized(previews) { previews[key.lowercase()] = built }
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

    // region Install

    fun statusOf(storeApp: StoreApp): InstallStatus {
        val pkg = prefs.packageFor(storeApp.key)
            ?: getApplication<Application>().packageName.takeIf { storeApp.key.equals(SELF_REPO, true) }
            ?: return InstallStatus.NotInstalled
        val info = installer.installed(pkg) ?: return InstallStatus.NotInstalled
        val expected = prefs.versionCodeFor(storeApp.key, storeApp.latest.tag)
        if (expected > 0) {
            return if (PackageInfoCompat.getLongVersionCode(info) >= expected) InstallStatus.Installed
            else InstallStatus.UpdateAvailable
        }
        return if (Fmt.version(info.versionName.orEmpty()) == Fmt.version(storeApp.latest.tag)) InstallStatus.Installed
        else InstallStatus.UpdateAvailable
    }

    fun installedIcon(key: String): ImageBitmap? = synchronized(iconCache) {
        iconCache.getOrPut(key) {
            val pkg = prefs.packageFor(key)
                ?: getApplication<Application>().packageName.takeIf { key.equals(SELF_REPO, true) }
                ?: return@getOrPut null
            installer.appIcon(pkg)?.let { runCatching { it.toBitmap(192, 192).asImageBitmap() }.getOrNull() }
        }
    }

    /** The main GET / OPEN / UPDATE button, or cancel while downloading. */
    fun primaryAction(storeApp: StoreApp) {
        if (_downloads.value[storeApp.key] is DlState.Downloading) return cancelDownload(storeApp.key)
        when (statusOf(storeApp)) {
            InstallStatus.Installed -> open(storeApp)
            else -> download(storeApp, storeApp.latest, storeApp.apk)
        }
    }

    fun open(storeApp: StoreApp) {
        if (storeApp.key.equals(SELF_REPO, true)) return emit("You're already in GitStore.")
        val intent = prefs.packageFor(storeApp.key)?.let { installer.launchIntent(it) }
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
        synchronized(iconCache) { iconCache.clear() }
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
        _home.value = Load.Loading
        _profile.value = null
        viewModelScope.launch { loadHome() }
    }

    fun setToken(token: String) {
        prefs.token = token.trim().ifEmpty { null }
        refreshRate()
    }

    fun setIncludePrereleases(value: Boolean) {
        prefs.includePrereleases = value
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
}
