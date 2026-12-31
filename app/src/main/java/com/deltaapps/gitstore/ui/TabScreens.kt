package com.deltaapps.gitstore.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import com.deltaapps.gitstore.data.SELF_REPO
import com.deltaapps.gitstore.data.StoreApp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// region Settings

@Composable
fun SettingsScreen(vm: StoreViewModel, contentPadding: PaddingValues) {
    val c = Store.colors
    val rate by vm.rate.collectAsState()
    // Re-read when Google Sync brings settings from another device.
    val rev by vm.settingsRev.collectAsState()
    var owner by rememberSaveable(rev) { mutableStateOf(vm.prefs.owner) }
    var token by rememberSaveable(rev) { mutableStateOf(vm.prefs.token.orEmpty()) }
    var showToken by remember { mutableStateOf(false) }
    var prereleases by remember(rev) { mutableStateOf(vm.prefs.includePrereleases) }
    val focus = LocalFocusManager.current
    val status = WindowInsets.statusBars.asPaddingValues()
    val context = LocalContext.current
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }

    LaunchedEffect(Unit) { vm.refreshRate() }

    LazyColumn(
        contentPadding = PaddingValues(top = status.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding() + 24.dp),
        modifier = Modifier.fillMaxSize().background(c.grouped),
    ) {
        item { LargeTitle("Settings") }

        item {
            GroupLabel("Store")
            Group {
                FieldRow(
                    label = "Delta Apps owner",
                    value = owner,
                    onValueChange = { owner = it },
                    placeholder = "GitHub username",
                    onDone = { focus.clearFocus(); vm.setOwner(owner) },
                )
                GroupDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Include pre-releases", color = c.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = prereleases,
                        onCheckedChange = { prereleases = it; vm.setIncludePrereleases(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White),
                    )
                }
            }
            GroupFooter("The Delta Apps tab lists every repo by this user that has an APK in its releases. Turn on All Repos there to see the rest too.")
        }

        item {
            GroupLabel("GitHub")
            Group {
                FieldRow(
                    label = "Access token",
                    value = token,
                    onValueChange = { token = it },
                    placeholder = "Optional",
                    secret = !showToken,
                    onDone = { focus.clearFocus(); vm.setToken(token) },
                    trailing = {
                        Text(
                            if (showToken) "Hide" else "Show", color = c.accent, fontSize = 15.sp,
                            modifier = Modifier.clickable { showToken = !showToken }.padding(start = 8.dp),
                        )
                    },
                )
                GroupDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { vm.refreshRate() }.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Requests left", color = c.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Text(
                        when (val r = rate) {
                            Load.Loading -> "…"
                            is Load.Error -> r.message
                            is Load.Ready -> {
                                val reset = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
                                    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(r.value.reset))
                                "${r.value.remaining} / ${r.value.limit} · resets $reset"
                            }
                        },
                        color = c.secondary, fontSize = 15.sp, maxLines = 2,
                    )
                }
            }
            GroupFooter(
                "Without a token GitHub allows 60 requests an hour. A personal access token with no scopes " +
                    "raises that to 5,000. Create one at github.com/settings/tokens, then press Done on the keyboard.",
            )
        }

        item {
            var notify by remember(rev) { mutableStateOf(vm.prefs.notifyUpdates) }
            // Re-checked when returning from Android's settings.
            val tick by vm.tick.collectAsState()
            val blocked = remember(notify, tick) { vm.notificationsBlocked() }
            GroupLabel("Notifications")
            Group {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("App updates", color = c.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = notify,
                        onCheckedChange = { notify = it; vm.setNotifyUpdates(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White),
                    )
                }
                if (blocked) {
                    GroupDivider()
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { vm.setNotifyUpdates(true) }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                    ) {
                        Text("Allow Notifications", color = c.accent, fontSize = 17.sp)
                    }
                }
            }
            GroupFooter(
                if (blocked) "Android is blocking GitStore's notifications. Allow them to hear about new releases."
                else "Get a notification when one of the Delta Apps or an app you follow publishes a new release. GitStore checks about every 30 minutes.",
            )
        }

        item {
            val selfStatus by vm.selfStatus.collectAsState()
            val selfUpdate by vm.selfUpdate.collectAsState()
            var betas by remember(rev) { mutableStateOf(vm.prefs.selfBetas) }
            GroupLabel("GitStore Updates")
            Group {
                InfoLine("Installed", vm.currentVersion)
                GroupDivider()
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (selfUpdate != null) vm.installSelfUpdate() else vm.checkSelfUpdate(manual = true) }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (selfUpdate != null) "Install Update" else "Check for Updates",
                        color = c.accent, fontSize = 17.sp, modifier = Modifier.weight(1f),
                    )
                    selfStatus?.let { Text(it, color = c.secondary, fontSize = 15.sp, maxLines = 1) }
                }
                GroupDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Beta updates", color = c.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = betas,
                        onCheckedChange = { betas = it; vm.setSelfBetas(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White),
                    )
                }
            }
            GroupFooter("GitStore checks github.com/$SELF_REPO for new releases each time it opens.")
        }

        item {
            val context = LocalContext.current
            Group {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_SUBJECT, "GitStore")
                                putExtra(
                                    android.content.Intent.EXTRA_TEXT,
                                    "Check out GitStore, an app store for Android apps on GitHub. Download it here: $SHARE_URL",
                                )
                            }
                            context.startActivity(android.content.Intent.createChooser(send, "Share GitStore"))
                        }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Share GitStore", color = c.accent, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.Share, null, tint = c.accent)
                }
            }
            GroupFooter("Send a friend a link to download GitStore.")
        }

        item {
            GroupLabel("Storage")
            Group {
                Text(
                    "Clear Cache",
                    color = c.destructive, fontSize = 17.sp,
                    modifier = Modifier.fillMaxWidth().clickable { vm.clearCache() }.padding(horizontal = 16.dp, vertical = 13.dp),
                )
            }
            GroupFooter("Removes saved GitHub responses and downloaded APKs.")
        }

        item {
            GroupLabel("About")
            Group {
                InfoLine("App", "GitStore")
                GroupDivider()
                InfoLine("Version", appVersion)
                GroupDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openUrl("https://github.com/${vm.prefs.owner}") }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Delta Apps on GitHub", color = c.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.tertiary)
                }
            }
        }
    }
}

@Composable
internal fun GroupLabel(text: String) {
    Text(
        text.uppercase(), color = Store.colors.secondary, fontSize = 13.sp,
        modifier = Modifier.padding(start = 36.dp, top = 24.dp, bottom = 6.dp),
    )
}

@Composable
internal fun GroupFooter(text: String) {
    Text(
        text, color = Store.colors.secondary, fontSize = 13.sp, lineHeight = 17.sp,
        modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 6.dp),
    )
}

@Composable
internal fun Group(content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (Store.colors.dark) Store.colors.card else Color.White),
    ) { content() }
}

@Composable
internal fun GroupDivider() = Hairline(Modifier.padding(start = 16.dp))

@Composable
internal fun InfoLine(label: String, value: String) {
    val c = Store.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
        Text(label, color = c.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Text(value, color = c.secondary, fontSize = 17.sp)
    }
}

@Composable
private fun FieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onDone: () -> Unit,
    secret: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Store.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = c.label, fontSize = 17.sp)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (value.isEmpty()) Text(placeholder, color = c.tertiary, fontSize = 17.sp)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = c.secondary, fontSize = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End),
                cursorBrush = SolidColor(c.accent),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        trailing?.invoke()
    }
}

// endregion

private const val SHARE_URL = "https://github.com/$SELF_REPO/releases"
