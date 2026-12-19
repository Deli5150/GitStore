package com.deltaapps.gitstore.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.deltaapps.gitstore.data.GoogleAccount

/** The account button at the top right of News: the Google photo, or a person icon. */
@Composable
fun AccountAvatar(account: GoogleAccount?, size: Dp, modifier: Modifier = Modifier) {
    val c = Store.colors
    Box(modifier.size(size).clip(CircleShape), contentAlignment = Alignment.Center) {
        if (account?.photo != null) {
            AsyncImage(account.photo, "Account", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (account != null) {
            val (a, _) = tileColors(account.email)
            Box(Modifier.fillMaxSize().background(a), contentAlignment = Alignment.Center) {
                Text(
                    (account.name ?: account.email).take(1).uppercase(),
                    color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.45f).sp,
                )
            }
        } else {
            Icon(Icons.Filled.AccountCircle, "Account", tint = c.accent, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
fun AccountScreen(vm: StoreViewModel, backLabel: String, contentPadding: PaddingValues, onBack: () -> Unit) {
    val c = Store.colors
    val account by vm.account.collectAsState()
    val sync by vm.sync.collectAsState()
    val following by vm.following.collectAsState()
    vm.settingsRev.collectAsState().value

    Column(Modifier.fillMaxSize().background(c.grouped)) {
        Box(Modifier.statusBarsPadding().fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
            BackLabel(backLabel, onBack, Modifier.align(Alignment.CenterStart).width(140.dp))
            Text(
                "Account", color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val acct = account
            if (acct == null) {
                item { SignedOut(vm, sync) }
            } else {
                item {
                    Spacer(Modifier.height(12.dp))
                    Group {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AccountAvatar(acct, 60.dp)
                            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                                Text(
                                    acct.name ?: acct.email, color = c.label, fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (acct.name != null) {
                                    Text(acct.email, color = c.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text("Google Account", color = c.secondary, fontSize = 13.sp)
                            }
                        }
                    }
                }
                item {
                    GroupLabel("Google Sync")
                    Group {
                        InfoLine(
                            "Last synced",
                            if (sync.lastSynced == 0L) "Never"
                            else DateUtils.getRelativeTimeSpanString(
                                sync.lastSynced, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
                            ).toString(),
                        )
                        GroupDivider()
                        ActionLine("Sync Now", busy = sync.busy) { vm.syncNow() }
                    }
                    if (sync.error != null) ErrorFooter(sync.error!!)
                    else GroupFooter("Changes to your settings and followed apps are saved to Google Drive automatically.")
                }
                item {
                    GroupLabel("Synced to Google Drive")
                    Group {
                        InfoLine("Followed apps", following.size.toString())
                        GroupDivider()
                        InfoLine("Delta Apps owner", vm.prefs.owner)
                        GroupDivider()
                        InfoLine("GitHub token", if (vm.prefs.token != null) "Saved" else "Not set")
                        GroupDivider()
                        InfoLine("Include pre-releases", if (vm.prefs.includePrereleases) "On" else "Off")
                        GroupDivider()
                        InfoLine("GitStore beta updates", if (vm.prefs.selfBetas) "On" else "Off")
                    }
                    GroupFooter("Stored in a private GitStore folder in your Drive that only GitStore can read.")
                }
                item {
                    Spacer(Modifier.height(24.dp))
                    Group {
                        Text(
                            "Sign Out", color = c.destructive, fontSize = 17.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().clickable { vm.signOut() }.padding(vertical = 13.dp),
                        )
                    }
                    GroupFooter("Signing out keeps your settings on this phone and your backup in Google Drive.")
                }
            }
        }
    }
}

@Composable
private fun SignedOut(vm: StoreViewModel, sync: SyncStatus) {
    val c = Store.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(c.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.CloudSync, null, tint = Color.White, modifier = Modifier.size(46.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text("Google Sync", color = c.label, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            "Sign in with Google to back up your settings and followed apps, and restore them on any device.",
            color = c.secondary, fontSize = 16.sp, lineHeight = 21.sp, textAlign = TextAlign.Center,
        )
    }
    Group { ActionLine("Sign in with Google", busy = sync.busy, centered = true) { vm.signIn() } }
    if (sync.error != null) ErrorFooter(sync.error)
    else GroupFooter(
        "GitStore saves one private file in a hidden app folder in your Google Drive. It can't see your other files.",
    )
}

@Composable
private fun ActionLine(text: String, busy: Boolean, centered: Boolean = false, onClick: () -> Unit) {
    val c = Store.colors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !busy, onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
    ) {
        Text(text, color = if (busy) c.secondary else c.accent, fontSize = 17.sp)
        if (busy) {
            Spacer(Modifier.width(10.dp))
            CircularProgressIndicator(Modifier.size(16.dp), color = c.secondary, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun ErrorFooter(text: String) {
    Text(
        text, color = Store.colors.destructive, fontSize = 13.sp, lineHeight = 17.sp,
        modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 6.dp),
    )
}
