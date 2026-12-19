package com.deltaapps.gitstore.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deltaapps.gitstore.R

/** Shown on first launch: what GitStore does, and an invitation to sign in with Google. */
@Composable
fun WelcomeScreen(vm: StoreViewModel) {
    val c = Store.colors
    val sync by vm.sync.collectAsState()

    Column(
        Modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(56.dp))
            Image(
                painterResource(R.drawable.gitstore_icon), "GitStore",
                Modifier.size(112.dp),
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "Welcome to GitStore", color = c.label, fontSize = 32.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, letterSpacing = (-0.4).sp,
            )
            Spacer(Modifier.height(36.dp))
            Feature(Icons.Filled.Download, "Apps from GitHub", "Install Android apps straight from their GitHub releases, and keep them up to date.")
            Feature(Icons.Filled.Favorite, "Follow any app", "Search GitHub and follow the apps you like, alongside the Delta Apps.")
            Feature(Icons.Filled.CloudSync, "Google Sync", "Sign in with Google to back up your settings and followed apps, and restore them on any device.")
        }

        if (sync.error != null) {
            Text(
                sync.error!!, color = c.destructive, fontSize = 13.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.accent)
                .clickable(enabled = !sync.busy) { vm.signIn() },
            contentAlignment = Alignment.Center,
        ) {
            if (sync.busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.5.dp)
            else Text("Sign in with Google", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "Not Now", color = c.accent, fontSize = 17.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !sync.busy) { vm.finishOnboarding() }
                .padding(horizontal = 16.dp, vertical = 14.dp),
        )
        Text(
            "You can sign in later from the profile picture on the News tab.",
            color = c.secondary, fontSize = 13.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    val c = Store.colors
    Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = c.accent, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(body, color = c.secondary, fontSize = 15.sp, lineHeight = 20.sp)
        }
    }
}
