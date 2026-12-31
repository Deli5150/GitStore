package com.deltaapps.gitstore.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.deltaapps.gitstore.data.GhRelease
import com.deltaapps.gitstore.data.Screenshot
import com.deltaapps.gitstore.data.StoreApp

@Composable
fun DetailScreen(
    app: StoreApp,
    vm: StoreViewModel,
    backLabel: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onScreenshot: (Int) -> Unit,
) {
    val c = Store.colors
    LaunchedEffect(app.key) { vm.ensureExtras(app) }
    val extrasMap by vm.extras.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val following by vm.following.collectAsState()
    val extras = extrasMap[app.key]
    val name = app.displayName(extras)
    val install = vm.installs.collectAsState().value[app.key]
    val status = app.statusOf(install)
    val installedIcon = install?.icon
    val download = downloads[app.key]
    val isFollowed = remember(following, app.key) { vm.isFollowed(app.key) }
    val isOwnerApp = vm.isOwnerApp(app.key)
    val listState = rememberLazyListState()
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 320 } }

    Column(Modifier.fillMaxSize().background(c.background)) {
        // Navigation bar
        Column(Modifier.background(c.background).statusBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
                BackLabel(backLabel, onBack, Modifier.align(Alignment.CenterStart).width(150.dp))
                Fade(collapsed, Modifier.align(Alignment.Center)) {
                    AppIcon(name, extras?.iconUrl, installedIcon, 30.dp, resolved = extras != null)
                }
                Row(
                    Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Fade(collapsed) {
                        GetButton(status, download, onClick = { vm.primaryAction(app) }, prominent = true)
                    }
                    Fade(!collapsed) {
                        if (!isOwnerApp) {
                            Text(
                                if (isFollowed) "Unfollow" else "Follow",
                                color = c.accent, fontSize = 17.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { if (isFollowed) vm.unfollow(app.key) else vm.followApp(app) }
                                    .padding(8.dp),
                            )
                        }
                    }
                }
            }
            if (collapsed) Hairline()
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)) {
                    AppIcon(name, extras?.iconUrl, installedIcon, 118.dp, resolved = extras != null)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).height(118.dp)) {
                        Text(
                            name, color = c.label, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                            lineHeight = 26.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            app.repo.description ?: app.repo.owner.login,
                            color = c.secondary, fontSize = 15.sp, lineHeight = 19.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GetButton(status, download, onClick = { vm.primaryAction(app) }, prominent = true)
                            Spacer(Modifier.weight(1f))
                            Icon(
                                Icons.Filled.Share, "Share", tint = c.accent,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { vm.share(app, name) }
                                    .padding(6.dp)
                                    .size(22.dp),
                            )
                        }
                    }
                }
            }

            item(key = "info") {
                Hairline(Modifier.padding(horizontal = 20.dp))
                InfoStrip(app, vm)
                Hairline(Modifier.padding(horizontal = 20.dp))
            }

            // Only full releases here, unless the app has nothing but betas. Repos with no releases skip it.
            val release = app.releases.firstOrNull { !it.prerelease } ?: app.latest
            if (!app.hasApk) {
                item(key = "no-apk") {
                    Text(
                        "This repository doesn't have an Android app to install. Tap VIEW to open it on GitHub.",
                        color = c.secondary, fontSize = 13.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                    Hairline(Modifier.padding(horizontal = 20.dp))
                }
            }
            if (release != null) item(key = "whats-new") {
                SectionHeader("What's New", "Version History", onHistory)
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Version ${Fmt.version(release.tag)}", color = c.secondary, fontSize = 15.sp)
                        if (release.prerelease) {
                            Spacer(Modifier.width(8.dp))
                            Pill("Pre-release")
                        }
                        Spacer(Modifier.weight(1f))
                        Text(Fmt.ago(release.publishedAt), color = c.secondary, fontSize = 15.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    val notes = release.body?.takeIf { it.isNotBlank() } ?: "No release notes."
                    ExpandableText(rememberMarkdown(notes), collapsedLines = 4)
                }
                Spacer(Modifier.height(20.dp))
                Hairline(Modifier.padding(horizontal = 20.dp))
            }

            val shots = extras?.screenshots.orEmpty()
            if (shots.isNotEmpty()) {
                item(key = "preview") {
                    SectionHeader("Preview")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        itemsIndexed(shots, key = { _, s -> s.url }) { i, shot ->
                            ScreenshotThumb(shot) { onScreenshot(i) }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Hairline(Modifier.padding(horizontal = 20.dp))
                }
            } else if (extras == null) {
                item(key = "preview-loading") {
                    SectionHeader("Preview")
                    Box(
                        Modifier
                            .padding(horizontal = 20.dp)
                            .size(200.dp, 400.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(c.fill),
                    )
                    Spacer(Modifier.height(20.dp))
                    Hairline(Modifier.padding(horizontal = 20.dp))
                }
            }

            val readme = extras?.readme
            if (readme != null) {
                item(key = "about") {
                    SectionHeader("About")
                    ExpandableText(rememberMarkdown(readme), collapsedLines = 5, modifier = Modifier.padding(horizontal = 20.dp))
                    Spacer(Modifier.height(16.dp))
                }
            }

            item(key = "developer") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { vm.openUrl(app.repo.owner.htmlUrl.ifEmpty { "https://github.com/${app.repo.owner.login}" }) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(app.repo.owner.login, color = c.accent, fontSize = 17.sp)
                        Text("Developer", color = c.secondary, fontSize = 13.sp)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.tertiary)
                }
                Hairline(Modifier.padding(horizontal = 20.dp))
            }

            item(key = "information") {
                SectionHeader("Information")
                Column(Modifier.padding(horizontal = 20.dp)) {
                    InfoRow("Provider", app.repo.owner.login)
                    app.apk?.let { InfoRow("Size", Fmt.size(it.size)) }
                    InfoRow("Language", app.repo.language ?: "—")
                    app.latest?.let { InfoRow("Version", Fmt.version(it.tag)) }
                    InfoRow("Updated", Fmt.date(app.updatedAt))
                    if (app.hasApk) InfoRow("Downloads", "%,d".format(app.totalDownloads))
                    InfoRow("Stars", "%,d".format(app.repo.stars))
                    InfoRow("Open Issues", "%,d".format(app.repo.openIssues))
                    InfoRow("License", app.repo.license?.spdxId?.takeIf { it != "NOASSERTION" } ?: app.repo.license?.name ?: "None")
                    app.apk?.let { InfoRow("File", it.name) }
                    if (app.repo.topics.isNotEmpty()) InfoRow("Topics", app.repo.topics.joinToString(", "))
                }
                Spacer(Modifier.height(8.dp))
                LinkRow("GitHub Repository", Icons.Filled.Code) { vm.openUrl(app.repo.htmlUrl) }
                app.repo.homepage?.takeIf { it.isNotBlank() }?.let { url ->
                    LinkRow("Developer Website", Icons.Filled.Language) {
                        vm.openUrl(if (url.startsWith("http")) url else "https://$url")
                    }
                }
                app.latest?.let { latest ->
                    LinkRow("Release on GitHub", Icons.Filled.NewReleases) { vm.openUrl(latest.htmlUrl.ifEmpty { "${app.repo.htmlUrl}/releases" }) }
                }
                LinkRow("Report an Issue", Icons.Filled.BugReport) { vm.openUrl("${app.repo.htmlUrl}/issues") }
            }
        }
    }
}

@Composable
private fun Fade(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, modifier, enter = fadeIn(), exit = fadeOut()) { content() }
}

@Composable
private fun InfoStrip(app: StoreApp, vm: StoreViewModel) {
    val c = Store.colors
    val apk = app.apk
    val latest = app.latest
    val value: @Composable (String) -> Unit = { v ->
        Text(
            v, color = c.secondary, fontWeight = FontWeight.Bold,
            fontSize = if (v.length > 7) 15.sp else 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    val cells: List<Triple<String, String, @Composable () -> Unit>> = listOfNotNull(
        Triple("Stars", "Stargazers") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                value(Fmt.compact(app.repo.stars))
                Spacer(Modifier.width(3.dp))
                Icon(Icons.Filled.Star, null, tint = c.secondary, modifier = Modifier.size(16.dp))
            }
        },
        if (apk == null) null else Triple("Downloads", "Total") { value(Fmt.compact(app.totalDownloads)) },
        Triple("Developer", app.repo.owner.login) {
            AsyncImage(
                app.repo.owner.avatarUrl, app.repo.owner.login,
                Modifier.size(26.dp).clip(CircleShape).background(c.fill),
                contentScale = ContentScale.Crop,
            )
        },
        latest?.let { l -> Triple("Version", if (l.prerelease) "Pre-release" else "Latest") { value(Fmt.version(l.tag)) } },
        apk?.let { a -> Fmt.sizeParts(a.size).let { (size, unit) -> Triple("Size", unit) { value(size) } } },
        Triple("Language", app.repo.language ?: "Unknown") {
            Icon(Icons.Filled.Code, null, tint = c.secondary, modifier = Modifier.size(24.dp))
        },
        Triple("Forks", "Forks") { value(Fmt.compact(app.repo.forks)) },
        Triple("Updated", "Ago") { value(Fmt.ageShort(app.updatedAt)) },
    )
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(cells) { i, (caption, footer, content) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) Box(Modifier.width(0.5.dp).height(36.dp).background(c.separator))
                Column(
                    Modifier.width(104.dp).padding(vertical = 12.dp, horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(caption.uppercase(), color = c.secondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) { content() }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        footer, color = c.secondary, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String) {
    val c = Store.colors
    Text(
        text, color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(c.accent.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun ScreenshotThumb(shot: Screenshot, onClick: () -> Unit) {
    val c = Store.colors
    var ratio by remember(shot.url) { mutableFloatStateOf(if (shot.mobile) 0.47f else 1.6f) }
    val shape = RoundedCornerShape(16.dp)
    AsyncImage(
        model = shot.url,
        contentDescription = shot.alt,
        contentScale = ContentScale.Crop,
        onSuccess = { s ->
            val img = s.result.image
            if (img.width > 0 && img.height > 0) ratio = img.width.toFloat() / img.height
        },
        modifier = Modifier
            .height(if (ratio < 1f) 400.dp else 210.dp)
            .aspectRatio(ratio.coerceIn(0.3f, 2.4f))
            .clip(shape)
            .background(c.fill)
            .border(0.5.dp, c.separator, shape)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = Store.colors
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(end = 16.dp))
            Text(
                value, color = c.label, fontSize = 15.sp, textAlign = TextAlign.End,
                modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        Hairline()
    }
}

@Composable
private fun LinkRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    val c = Store.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = c.accent, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(20.dp))
    }
}

// region Version history

@Composable
fun HistoryScreen(
    app: StoreApp,
    vm: StoreViewModel,
    backLabel: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
) {
    val c = Store.colors
    val downloads by vm.downloads.collectAsState()
    val busy = downloads[app.key]
    Column(Modifier.fillMaxSize().background(c.background)) {
        Box(Modifier.statusBarsPadding().fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
            BackLabel(backLabel, onBack, Modifier.align(Alignment.CenterStart).width(200.dp))
        }
        LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp)) {
            item { LargeTitle("Version History") }
            // Full releases only; betas show up only for apps that have no full release yet.
            val releases = app.releases.filter { !it.prerelease }.ifEmpty { app.releases }
            itemsIndexed(releases, key = { _, r -> r.tag }) { _, release ->
                ReleaseItem(release, busy != null) { asset -> vm.download(app, release, asset) }
            }
        }
    }
}

@Composable
private fun ReleaseItem(release: GhRelease, busy: Boolean, onDownload: (com.deltaapps.gitstore.data.GhAsset) -> Unit) {
    val c = Store.colors
    Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.version(release.tag), color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (release.prerelease) {
                Spacer(Modifier.width(8.dp))
                Pill("Pre-release")
            }
            Spacer(Modifier.weight(1f))
            Text(Fmt.date(release.publishedAt), color = c.secondary, fontSize = 15.sp)
        }
        release.name?.takeIf { it.isNotBlank() && Fmt.version(it) != Fmt.version(release.tag) }?.let {
            Text(it, color = c.secondary, fontSize = 15.sp, modifier = Modifier.padding(top = 2.dp))
        }
        release.body?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(8.dp))
            ExpandableText(rememberMarkdown(it), collapsedLines = 3)
        }
        release.apks.forEach { asset ->
            Row(
                Modifier
                    .padding(top = 10.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.fill)
                    .clickable(enabled = !busy) { onDownload(asset) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(asset.name, color = c.label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${Fmt.size(asset.size)} · ${"%,d".format(asset.downloads)} downloads",
                        color = c.secondary, fontSize = 12.sp,
                    )
                }
                Text(if (busy) "…" else "GET", color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (release.apks.isEmpty()) {
            Text("No APK in this release.", color = c.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
    Hairline(Modifier.padding(start = 20.dp))
}

// endregion

// region Screenshot viewer

@Composable
fun ScreenshotViewer(shots: List<Screenshot>, start: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (shots.size - 1).coerceAtLeast(0))) { shots.size }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
            AsyncImage(
                shots[i].url, shots[i].alt,
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(vertical = 56.dp, horizontal = 12.dp),
                contentScale = ContentScale.Fit,
            )
        }
        Text(
            "Done", color = Color(0xFF0A84FF), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(8.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClose)
                .padding(10.dp),
        )
        if (shots.size > 1) {
            Text(
                "${pager.currentPage + 1} of ${shots.size}",
                color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
            )
        }
        shots.getOrNull(pager.currentPage)?.alt?.takeIf { it.isNotBlank() }?.let {
            Text(
                it, color = Color.White.copy(alpha = 0.9f), fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp, start = 80.dp, end = 80.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// endregion
