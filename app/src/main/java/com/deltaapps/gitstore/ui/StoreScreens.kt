package com.deltaapps.gitstore.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.deltaapps.gitstore.data.GhRelease
import com.deltaapps.gitstore.data.SELF_REPO
import com.deltaapps.gitstore.data.GhRepo
import com.deltaapps.gitstore.data.StoreApp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val StoreColors.cardBackground: Color get() = if (dark) card else grouped

@Composable
private fun topPadding() = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

@Composable
private fun ProfileButton(vm: StoreViewModel, onClick: () -> Unit) {
    val account by vm.account.collectAsState()
    AccountAvatar(account, 38.dp, Modifier.clip(CircleShape).clickable(onClick = onClick))
}

@Composable
private fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(64.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Store.colors.accent)
    }
}

// region News

/** Shown when a newer GitStore release is on GitHub. */
@Composable
fun SelfUpdateBanner(vm: StoreViewModel) {
    val c = Store.colors
    val update by vm.selfUpdate.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val app = update ?: return
    val latest = app.latest ?: return
    Row(
        Modifier
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.accent.copy(alpha = 0.12f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("GitStore Update", color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Version ${Fmt.version(latest.tag)}${if (latest.prerelease) " (beta)" else ""} · ${Fmt.size(app.apk?.size ?: 0)}",
                color = c.secondary, fontSize = 13.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        GetButton(InstallStatus.UpdateAvailable, downloads[app.key], onClick = vm::installSelfUpdate, prominent = true)
    }
}

/** A release of one of the store owner's apps or a followed app, for the News feed. */
private data class NewsItem(val app: StoreApp, val release: GhRelease, val isLatest: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewsScreen(
    vm: StoreViewModel,
    listState: LazyListState,
    contentPadding: PaddingValues,
    onOpen: (StoreApp) -> Unit,
    onAccount: () -> Unit,
) {
    val c = Store.colors
    val state by vm.home.collectAsState()
    val following by vm.following.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val today = remember { LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault())) }
    // Built once per data change, not on every pass over the list.
    val feed = remember(state, following) {
        ((state as? Load.Ready)?.value.orEmpty() + following.mapNotNull { it.app })
            .distinctBy { it.key.lowercase() }
            .filterNot { it.key.equals(SELF_REPO, ignoreCase = true) }
            .flatMap { app ->
                app.releases.filter { it.apks.isNotEmpty() }.take(6)
                    .map { NewsItem(app, it, it.tag == app.latest?.tag) }
            }
            .sortedByDescending { it.release.publishedAt.orEmpty() }
            .take(30)
    }

    PullToRefreshBox(
        isRefreshing = refreshing && state is Load.Ready,
        onRefresh = vm::refresh,
        modifier = Modifier.fillMaxSize().background(c.background),
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = topPadding(), bottom = contentPadding.calculateBottomPadding() + 16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                LargeTitle("News", overline = today) { ProfileButton(vm, onAccount) }
            }
            item(key = "self-update") { SelfUpdateBanner(vm) }
            when (val s = state) {
                Load.Loading -> item(key = "loading") { LoadingRow() }
                is Load.Error -> item(key = "error") { CenterMessage("Can't load news", s.message, "Try Again", vm::refresh) }
                is Load.Ready -> {
                    // The featured card is always an installable app.
                    val featured = s.value.firstOrNull { it.hasApk }
                    if (feed.isEmpty()) {
                        item(key = "empty") {
                            CenterMessage("No news yet", "Releases of ${vm.prefs.owner}'s Android apps and the apps you follow will show up here.")
                        }
                    } else {
                        if (featured != null) item(key = "featured") { FeaturedCard(featured, vm) { onOpen(featured) } }
                        item(key = "updates-header") { SectionHeader("Latest Updates") }
                        items(feed, key = { "${it.app.key}@${it.release.tag}" }) { item ->
                            NewsCard(item, vm) { onOpen(item.app) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewsCard(item: NewsItem, vm: StoreViewModel, onOpen: () -> Unit) {
    val c = Store.colors
    val app = item.app
    LaunchedEffect(app.key) { vm.ensureExtras(app) }
    val extrasMap by vm.extras.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val extras = extrasMap[app.key]
    val name = app.displayName(extras)
    val install = vm.installs.collectAsState().value[app.key]
    val status = app.statusOf(install)
    val installedIcon = install?.icon

    Column(
        Modifier
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.cardBackground)
            .clickable(onClick = onOpen)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(name, extras?.iconUrl, installedIcon, 48.dp, resolved = extras != null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name, color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.release.prerelease) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "BETA", color = c.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(c.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
                Text(
                    "Version ${Fmt.version(item.release.tag)} · ${Fmt.ago(item.release.publishedAt)}",
                    color = c.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.isLatest) {
                Spacer(Modifier.width(8.dp))
                GetButton(status, downloads[app.key], onClick = { vm.primaryAction(app) })
            }
        }
        val notes = item.release.body?.takeIf { it.isNotBlank() }
        if (notes != null) {
            Spacer(Modifier.height(12.dp))
            ExpandableText(rememberMarkdown(notes), collapsedLines = 4, fade = c.cardBackground)
        }
    }
}

@Composable
private fun FeaturedCard(app: StoreApp, vm: StoreViewModel, onOpen: () -> Unit) {
    LaunchedEffect(app.key) { vm.ensureExtras(app) }
    val extrasMap by vm.extras.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val extras = extrasMap[app.key]
    val name = app.displayName(extras)
    val shot = extras?.screenshots?.let { s -> s.firstOrNull { it.mobile } ?: s.firstOrNull() }
    val install = vm.installs.collectAsState().value[app.key]
    val status = app.statusOf(install)
    val installedIcon = install?.icon
    val (a, b) = tileColors(name)
    val shape = RoundedCornerShape(20.dp)

    Box(
        Modifier
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(420.dp)
            .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(shape)
            .background(Brush.linearGradient(listOf(a, b)))
            .clickable(onClick = onOpen),
    ) {
        if (shot != null) {
            AsyncImage(shot.url, shot.alt, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        } else {
            AppIcon(name, extras?.iconUrl, installedIcon, 140.dp, modifier = Modifier.align(Alignment.Center), resolved = extras != null)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.3f to Color.Transparent,
                        0.62f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.8f),
                    ),
                ),
        )
        Column(Modifier.align(Alignment.TopStart).padding(20.dp)) {
            Text(
                if (app.latest?.prerelease == true) "NEW BETA" else "NEW RELEASE",
                color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(name, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp, maxLines = 2)
            Text(
                app.releaseLine().removePrefix("v").let { if (app.hasApk) "Version $it" else it },
                color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp,
            )
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(name, extras?.iconUrl, installedIcon, 48.dp, resolved = extras != null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(
                    app.repo.description ?: app.repo.owner.login,
                    color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            GetButton(status, downloads[app.key], onClick = { vm.primaryAction(app) }, onDark = true)
        }
    }
}

// endregion

// region Delta Apps

@Composable
fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Store.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(c.fill)
            .padding(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val isSelected = i == selected
            val bg by animateColorAsState(
                if (isSelected) (if (c.dark) Color(0xFF636366) else Color.White) else Color.Transparent,
                label = "segment",
            )
            Box(
                Modifier
                    .weight(1f)
                    .height(32.dp)
                    .then(if (isSelected) Modifier.shadow(2.dp, RoundedCornerShape(7.dp)) else Modifier)
                    .clip(RoundedCornerShape(7.dp))
                    .background(bg)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, color = c.label, fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    vm: StoreViewModel,
    segment: Int,
    onSegment: (Int) -> Unit,
    deltaList: LazyListState,
    followList: LazyListState,
    contentPadding: PaddingValues,
    onOpen: (StoreApp) -> Unit,
    onSearch: () -> Unit,
) {
    val c = Store.colors
    val home by vm.home.collectAsState()
    val following by vm.following.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val showAll by vm.showAllRepos.collectAsState()

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = vm::refresh,
        modifier = Modifier.fillMaxSize().background(c.background),
    ) {
        LazyColumn(
            state = if (segment == 0) deltaList else followList,
            contentPadding = PaddingValues(top = topPadding(), bottom = contentPadding.calculateBottomPadding() + 16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                LargeTitle(if (segment == 0) "Delta Apps" else "Following") {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(c.fill)
                            .clickable(onClick = onSearch),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Search, "Search", tint = c.accent, modifier = Modifier.size(22.dp))
                    }
                }
                SegmentedControl(
                    listOf("Delta Apps", "Following"), segment, onSegment,
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (segment == 0) AllReposToggle(showAll, vm::setShowAllRepos)
            }
            if (segment == 0) {
                when (val s = home) {
                    Load.Loading -> item(key = "loading") { LoadingRow() }
                    is Load.Error -> item(key = "error") { CenterMessage("Can't load apps", s.message, "Try Again", vm::refresh) }
                    is Load.Ready -> {
                        val apps = if (showAll) s.value else s.value.filter { it.hasApk }
                        if (apps.isEmpty()) {
                            item(key = "empty") {
                                if (showAll) CenterMessage("No repositories", "${vm.prefs.owner} has no public repositories yet.")
                                else CenterMessage(
                                    "No Android apps yet", "None of ${vm.prefs.owner}'s repositories have an APK in their releases.",
                                    "Show All Repos",
                                ) { vm.setShowAllRepos(true) }
                            }
                        } else {
                            item(key = "count") {
                                val noun = if (showAll) "repo" else "app"
                                Text(
                                    "${apps.size} $noun${if (apps.size == 1) "" else "s"} by ${vm.prefs.owner}",
                                    color = c.secondary, fontSize = 13.sp,
                                    modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp),
                                )
                            }
                            itemsIndexed(apps, key = { _, a -> a.key }) { i, app ->
                                AppRow(app, vm, onOpen = { onOpen(app) }, showDivider = i != apps.lastIndex, badge = showAll)
                            }
                        }
                    }
                }
            } else {
                if (following.isEmpty()) {
                    item(key = "follow-empty") {
                        CenterMessage(
                            "Follow apps from anywhere",
                            "Search GitHub for apps and other repositories, or paste a repo link, and follow them to see them here.",
                            "Search GitHub", onSearch,
                        )
                    }
                } else {
                    item(key = "follow-spacer") { Spacer(Modifier.height(4.dp)) }
                    itemsIndexed(following, key = { _, e -> "f:" + e.key }) { i, entry ->
                        FollowRow(entry, vm, i != following.lastIndex, onOpen, badge = showAll)
                    }
                    item(key = "follow-hint") {
                        Text(
                            "Swipe left on an app to unfollow it.",
                            color = c.secondary, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowRow(entry: FollowEntry, vm: StoreViewModel, divider: Boolean, onOpen: (StoreApp) -> Unit, badge: Boolean) {
    val c = Store.colors
    val dismiss = rememberSwipeToDismissBoxState(
        confirmValueChange = {
            if (it == SwipeToDismissBoxValue.EndToStart) {
                vm.unfollow(entry.key); true
            } else false
        },
    )
    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(c.destructive).padding(end = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(Icons.Filled.Delete, "Unfollow", tint = Color.White) }
        },
    ) {
        Box(Modifier.background(c.background)) {
            val app = entry.app
            if (app != null) {
                AppRow(app, vm, onOpen = { onOpen(app) }, showDivider = divider, badge = badge)
            } else {
                Column {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(c.fill),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (entry.error == null) CircularProgressIndicator(Modifier.size(22.dp), color = c.secondary, strokeWidth = 2.dp)
                            else Icon(Icons.Filled.ErrorOutline, null, tint = c.secondary)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.key, color = c.label, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(entry.error ?: "Loading…", color = c.secondary, fontSize = 13.sp, maxLines = 2)
                        }
                    }
                    if (divider) Hairline(Modifier.padding(start = 98.dp))
                }
            }
        }
    }
}

/** Switches the Delta Apps list between Android apps only and every repository. */
@Composable
private fun AllReposToggle(showAll: Boolean, onChange: (Boolean) -> Unit) {
    val c = Store.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!showAll) }
            .padding(start = 20.dp, end = 14.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("All Repos", color = c.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                if (showAll) "Showing repositories without an APK too" else "Showing Android apps only",
                color = c.secondary, fontSize = 12.sp,
            )
        }
        Switch(
            checked = showAll,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White),
        )
    }
}

// endregion

// region Search

@Composable
fun SearchScreen(
    vm: StoreViewModel,
    backLabel: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpen: (StoreApp) -> Unit,
) {
    val c = Store.colors
    val results by vm.search.collectAsState()
    val busy by vm.busyRepos.collectAsState()
    val followBusy by vm.followBusy.collectAsState()
    val following by vm.following.collectAsState()
    val query by vm.searchQuery.collectAsState()
    val setQuery: (String) -> Unit = { vm.searchQuery.value = it }
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val direct = vm.looksLikeRepo(query)
    val looksLikeUser = query.isNotBlank() && direct == null && Regex("^@?[A-Za-z0-9-]{1,39}$").matches(query.trim())

    LaunchedEffect(Unit) { if (query.isEmpty()) focusRequester.requestFocus() }

    fun submit() {
        if (query.isBlank()) return
        focus.clearFocus()
        if (direct != null) vm.follow(query) { ok -> if (ok) setQuery("") } else vm.searchRepos(query)
    }

    Column(Modifier.fillMaxSize().background(c.background)) {
        Box(Modifier.statusBarsPadding().fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
            BackLabel(backLabel, onBack, Modifier.align(Alignment.CenterStart).width(200.dp))
        }
        LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp)) {
            item(key = "title") { LargeTitle("Search") }
            item(key = "field") {
                Row(
                    Modifier
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.fill)
                        .padding(start = 10.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, null, tint = c.secondary, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        if (query.isEmpty()) {
                            Text("Apps, owner/repo or link", color = c.secondary, fontSize = 17.sp, maxLines = 1)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = setQuery,
                            singleLine = true,
                            textStyle = TextStyle(color = c.label, fontSize = 17.sp),
                            cursorBrush = SolidColor(c.accent),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search, autoCorrectEnabled = false,
                            ),
                            keyboardActions = KeyboardActions(onSearch = { submit() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Icon(
                            Icons.Filled.Cancel, "Clear", tint = c.tertiary,
                            modifier = Modifier.size(20.dp).clip(CircleShape).clickable { vm.clearSearch() },
                        )
                    }
                }
            }

            // Direct add: owner/repo or a GitHub link.
            if (direct != null) {
                item(key = "direct") {
                    ActionRow(
                        title = "Follow $direct",
                        subtitle = "Add this repository to your Following list",
                        busy = followBusy,
                        onClick = { submit() },
                    )
                }
            } else if (looksLikeUser) {
                item(key = "user") {
                    val login = query.trim().removePrefix("@")
                    ActionRow(
                        title = "Follow all apps by $login",
                        subtitle = "Adds every repo of theirs that ships an APK",
                        busy = followBusy,
                        onClick = { focus.clearFocus(); vm.follow(login) },
                    )
                }
            }

            when (val r = results) {
                null -> item(key = "hint") {
                    Text(
                        "Search GitHub for Android apps (turn on All Repos on the Delta Apps tab to search everything), " +
                            "paste a repository link, or enter owner/repo. " +
                            "Tap an app to see its store page, or Follow to add it to your Following list.",
                        color = c.secondary, fontSize = 13.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                Load.Loading -> item(key = "loading") { LoadingRow() }
                is Load.Error -> item(key = "error") { CenterMessage("Search failed", r.message, "Try Again") { submit() } }
                is Load.Ready -> {
                    if (r.value.isEmpty()) {
                        item(key = "none") { CenterMessage("No results", "Try different words, or enter owner/repo directly.") }
                    } else {
                        item(key = "results-header") { SectionHeader("Results") }
                        itemsIndexed(r.value, key = { _, repo -> "s:" + repo.fullName }) { i, repo ->
                            val followed = following.any { it.key.equals(repo.fullName, true) }
                            SearchResultRow(
                                repo = repo,
                                followed = followed,
                                busy = repo.fullName in busy,
                                divider = i != r.value.lastIndex,
                                onOpen = { vm.openRepo(repo, onOpen) },
                                onFollow = { if (!followed) vm.followRepo(repo) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, busy: Boolean, onClick: () -> Unit) {
    val c = Store.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(c.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = c.accent, strokeWidth = 2.dp)
            else Icon(Icons.Filled.PersonAdd, null, tint = c.accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.accent, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = c.secondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SearchResultRow(
    repo: GhRepo,
    followed: Boolean,
    busy: Boolean,
    divider: Boolean,
    onOpen: () -> Unit,
    onFollow: () -> Unit,
) {
    val c = Store.colors
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                repo.owner.avatarUrl, repo.owner.login,
                Modifier.size(56.dp).clip(RoundedCornerShape(13.dp)).background(c.fill),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    com.deltaapps.gitstore.data.prettifyName(repo.name), color = c.label, fontSize = 17.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                repo.description?.let {
                    Text(it, color = c.secondary, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(repo.owner.login, color = c.secondary.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1)
                    Text("  ·  ", color = c.secondary, fontSize = 12.sp)
                    Icon(Icons.Filled.Star, null, tint = c.secondary, modifier = Modifier.size(12.dp))
                    Text(" ${Fmt.compact(repo.stars)}", color = c.secondary, fontSize = 12.sp)
                    repo.language?.let { Text("  ·  $it", color = c.secondary, fontSize = 12.sp, maxLines = 1) }
                }
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .defaultMinSize(minWidth = 92.dp)
                    .height(30.dp)
                    .clip(CircleShape)
                    .background(if (followed) Color.Transparent else c.fill)
                    .clickable(enabled = !followed && !busy, onClick = onFollow)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    busy -> CircularProgressIndicator(Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                    followed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, null, tint = c.secondary, modifier = Modifier.size(16.dp))
                        Text(" Following", color = c.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    else -> Text("FOLLOW", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (divider) Hairline(Modifier.padding(start = 88.dp))
    }
}

// endregion
