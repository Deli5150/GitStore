package com.deltaapps.gitstore.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.deltaapps.gitstore.data.DlState
import com.deltaapps.gitstore.data.StoreApp
import com.deltaapps.gitstore.data.RepoKind
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Android

private val TilePalette = listOf(
    Color(0xFF5AC8FA) to Color(0xFF007AFF),
    Color(0xFFFF9F0A) to Color(0xFFFF375F),
    Color(0xFF30D158) to Color(0xFF00A86B),
    Color(0xFFBF5AF2) to Color(0xFF5E5CE6),
    Color(0xFFFF6B6B) to Color(0xFFC2185B),
    Color(0xFF64D2FF) to Color(0xFF30B0C7),
)

fun tileColors(name: String): Pair<Color, Color> = TilePalette[(name.hashCode() and 0x7fffffff) % TilePalette.size]

/**
 * App icon with iOS-like rounded-square mask. Shows the remote icon when there is one,
 * otherwise the icon of the installed app, otherwise a colored letter tile.
 * [resolved] is false while we're still looking for an icon URL.
 */
@Composable
fun AppIcon(
    name: String,
    url: String?,
    installed: ImageBitmap?,
    size: Dp,
    modifier: Modifier = Modifier,
    resolved: Boolean = true,
) {
    val c = Store.colors
    val shape = RoundedCornerShape(size * 0.225f)
    var failed by remember(url) { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(c.fill)
            .border(0.5.dp, c.separator.copy(alpha = 0.6f), shape),
    ) {
        when {
            url != null && !failed -> AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { failed = true },
            )
            installed != null -> Image(installed, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            resolved || failed -> LetterTile(name, size)
        }
    }
}

@Composable
private fun LetterTile(name: String, size: Dp) {
    val (a, b) = tileColors(name)
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(a, b))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

/** GET / OPEN / UPDATE pill, or a progress ring with a stop square while downloading. */
@Composable
fun GetButton(
    status: InstallStatus,
    download: DlState?,
    onClick: () -> Unit,
    prominent: Boolean = false,
    onDark: Boolean = false,
) {
    val c = Store.colors
    if (download is DlState.Downloading) {
        val ring = if (onDark) Color.White else c.accent
        val track = if (onDark) Color.White.copy(alpha = 0.3f) else c.fill
        Box(
            Modifier
                .defaultMinSize(minWidth = 76.dp)
                .height(32.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (download.progress <= 0f) {
                CircularProgressIndicator(Modifier.size(28.dp), color = ring, strokeWidth = 2.5.dp, trackColor = track)
            } else {
                CircularProgressIndicator(
                    progress = { download.progress },
                    modifier = Modifier.size(28.dp),
                    color = ring,
                    strokeWidth = 2.5.dp,
                    trackColor = track,
                )
            }
            Box(Modifier.size(9.dp).background(ring, RoundedCornerShape(2.dp)))
        }
        return
    }
    val label = when (status) {
        InstallStatus.Installed -> "OPEN"
        InstallStatus.UpdateAvailable -> "UPDATE"
        InstallStatus.NotInstalled -> "GET"
        InstallStatus.Unavailable -> "VIEW"
    }
    val bg = when {
        onDark -> Color.White.copy(alpha = 0.28f)
        prominent -> c.accent
        else -> c.fill
    }
    val fg = if (prominent || onDark) Color.White else c.accent
    Box(
        Modifier
            .defaultMinSize(minWidth = 76.dp)
            .height(if (prominent) 32.dp else 30.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, thickness = 0.5.dp, color = Store.colors.separator)
}

@Composable
fun LargeTitle(
    title: String,
    overline: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Store.colors
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            if (overline != null) {
                Text(overline.uppercase(), color = c.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(title, color = c.label, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
        }
        trailing?.invoke()
    }
}

@Composable
fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val c = Store.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = c.label, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(action, color = c.accent, fontSize = 17.sp, modifier = Modifier.clickable(onClick = onAction))
        }
    }
}

/** Back button in iOS style: "‹ Previous". */
@Composable
fun BackLabel(label: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val c = Store.colors
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onBack)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBackIos, null, tint = c.accent, modifier = Modifier.size(20.dp))
        Text(label, color = c.accent, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Text that collapses to [collapsedLines] with an iOS-style "more" link. */
@Composable
fun ExpandableText(
    text: AnnotatedString,
    collapsedLines: Int,
    modifier: Modifier = Modifier,
    fade: Color = Store.colors.background,
) {
    val c = Store.colors
    var expanded by remember(text) { mutableStateOf(false) }
    // While collapsed, lay out only the start: long notes would otherwise be measured in full
    // every time the card scrolls into view.
    val preview = remember(text, collapsedLines) {
        val limit = collapsedLines * 160
        if (text.length <= limit) text
        else text.subSequence(0, text.lastIndexOf('\n', limit).takeIf { it > limit / 2 } ?: limit)
    }
    val truncated = preview.length < text.length
    var overflows by remember(text) { mutableStateOf(truncated) }
    Box(modifier.fillMaxWidth().animateContentSize()) {
        Text(
            if (expanded) text else preview,
            style = TextStyle(color = c.label, fontSize = 15.sp, lineHeight = 21.sp),
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Clip,
            onTextLayout = { if (!expanded) overflows = truncated || it.hasVisualOverflow },
        )
        if (overflows && !expanded) {
            Text(
                "more",
                color = c.accent,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .background(
                        Brush.horizontalGradient(0f to fade.copy(alpha = 0f), 0.35f to fade),
                    )
                    .padding(start = 36.dp)
                    .clickable { expanded = true },
            )
        }
    }
}

/** GET / OPEN / UPDATE state for a row, before the background check has finished. */
fun StoreApp.statusOf(install: InstallInfo?): InstallStatus =
    if (!hasApk) InstallStatus.Unavailable else install?.status ?: InstallStatus.NotInstalled

/** "v1.2 · 3 days ago", or for repos without an APK what kind of repo it is and when it changed. */
fun StoreApp.releaseLine(): String {
    val l = latest
    if (hasApk && l != null) return "v${Fmt.version(l.tag)} · ${Fmt.ago(l.publishedAt)}"
    val kind = listOfNotNull(repo.language, if (l != null) "v${Fmt.version(l.tag)}" else null)
        .joinToString(" · ").ifEmpty { "No APK" }
    return "$kind · Updated ${Fmt.ago(updatedAt)}"
}

/** Corner badge on an app icon: Android app, desktop app, or work in progress. */
@Composable
fun KindBadge(kind: RepoKind, modifier: Modifier = Modifier) {
    val c = Store.colors
    val (icon, color, label) = when (kind) {
        RepoKind.Android -> Triple(Icons.Filled.Android, Color(0xFF3DDC84), "Android app")
        RepoKind.Desktop -> Triple(Icons.Filled.DesktopWindows, Color(0xFF0A84FF), "Desktop app")
        RepoKind.InProgress -> Triple(Icons.Filled.Construction, Color(0xFFFF9F0A), "Work in progress")
    }
    Box(
        modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(c.background)
            .padding(2.dp)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(14.dp))
    }
}

/** A row in an app list: icon, name, subtitle and GET button. */
@Composable
fun AppRow(app: StoreApp, vm: StoreViewModel, onOpen: () -> Unit, showDivider: Boolean = true, badge: Boolean = false) {
    val c = Store.colors
    LaunchedEffect(app.key) { vm.ensureExtras(app) }
    val extrasMap by vm.extras.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val extras = extrasMap[app.key]
    val install = vm.installs.collectAsState().value[app.key]
    val status = app.statusOf(install)
    val installedIcon = install?.icon
    val name = app.displayName(extras)

    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                AppIcon(name, extras?.iconUrl, installedIcon, 64.dp, resolved = extras != null)
                if (badge) KindBadge(app.kind, Modifier.align(Alignment.BottomEnd).offset(5.dp, 5.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    name, color = c.label, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    app.repo.description ?: app.repo.owner.login,
                    color = c.secondary, fontSize = 13.sp, lineHeight = 17.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    app.releaseLine(),
                    color = c.secondary.copy(alpha = 0.8f), fontSize = 12.sp, maxLines = 1,
                )
            }
            Spacer(Modifier.width(12.dp))
            GetButton(status, downloads[app.key], onClick = { vm.primaryAction(app) })
        }
        if (showDivider) Hairline(Modifier.padding(start = 98.dp))
    }
}

@Composable
fun CenterMessage(title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    val c = Store.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = c.label, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = c.secondary, fontSize = 15.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                action, color = c.accent, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(8.dp),
            )
        }
    }
}
