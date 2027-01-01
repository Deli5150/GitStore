package com.deltaapps.gitstore

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.deltaapps.gitstore.data.UpdateNotifier
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.deltaapps.gitstore.ui.AccountScreen
import com.deltaapps.gitstore.ui.WelcomeScreen
import com.deltaapps.gitstore.ui.CenterMessage
import com.deltaapps.gitstore.ui.DetailScreen
import com.deltaapps.gitstore.ui.AppsScreen
import com.deltaapps.gitstore.ui.NewsScreen
import com.deltaapps.gitstore.ui.SearchScreen
import com.deltaapps.gitstore.ui.GitStoreTheme
import com.deltaapps.gitstore.ui.Hairline
import com.deltaapps.gitstore.ui.HistoryScreen
import com.deltaapps.gitstore.ui.ScreenshotViewer
import com.deltaapps.gitstore.ui.SettingsScreen
import com.deltaapps.gitstore.ui.Store
import com.deltaapps.gitstore.ui.StoreViewModel
import com.deltaapps.gitstore.ui.UiEvent
import com.deltaapps.gitstore.ui.displayName
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: StoreViewModel by viewModels()

    /** Google's account picker / consent screen for Google Sync. */
    private val authorize = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.onAuthorizationResult(r.resultCode == RESULT_OK, r.data)
    }

    /** Android 13+ asks before an app may post notifications. */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, "Update notifications are off. You can allow them in Android Settings.", Toast.LENGTH_LONG).show()
    }

    private fun handleIntent(intent: Intent?) {
        // adb shell am start -n com.deltaapps.gitstore/.MainActivity --ez debug_check_updates true
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("debug_check_updates", false) == true) {
            UpdateNotifier.checkNow(this)
        }
        intent?.getStringExtra(UpdateNotifier.EXTRA_OPEN_APP)?.let { key ->
            intent.removeExtra(UpdateNotifier.EXTRA_OPEN_APP)
            vm.requestOpen(key)
        }
        if (intent?.action == ACTION_FOLLOW) {
            val link = intent.dataString
            // Handled once, not again when Android recreates the screen.
            intent.action = Intent.ACTION_MAIN
            intent.data = null
            if (link != null) vm.followAndOpen(link)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        enableEdgeToEdge()
        setContent {
            GitStoreTheme {
                val onboarded by vm.onboarded.collectAsState()
                Crossfade(onboarded, label = "onboarding") { done ->
                    if (done) StoreRoot(vm) else WelcomeScreen(vm)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.events.collect { event ->
                    when (event) {
                        is UiEvent.Message -> Toast.makeText(this@MainActivity, event.text, Toast.LENGTH_LONG).show()
                        is UiEvent.Authorize -> authorize.launch(IntentSenderRequest.Builder(event.intent).build())
                        UiEvent.RequestNotifications -> when {
                            Build.VERSION.SDK_INT >= 33 &&
                                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) &&
                                vm.prefs.askedNotifications ->
                                // Android won't show the prompt again; open GitStore's notification settings.
                                startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                                )
                            Build.VERSION.SDK_INT >= 33 -> {
                                vm.prefs.askedNotifications = true
                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            else -> startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                            )
                        }
                        is UiEvent.Launch -> try {
                            startActivity(event.intent)
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(this@MainActivity, "No app can open this.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    override fun onStart() {
        super.onStart()
        vm.startLive()
    }

    override fun onStop() {
        vm.stopLive()
        super.onStop()
    }
}

/** Sent by other apps, with the link of a GitHub repository. */
private const val ACTION_FOLLOW = "com.deltaapps.gitstore.action.FOLLOW"

private sealed interface Route {
    data class Detail(val key: String) : Route
    data class History(val key: String) : Route
    data object Search : Route
    data object Account : Route
}

private data class Tab(val title: String, val icon: ImageVector)

private val Tabs = listOf(
    Tab("News", Icons.Filled.Newspaper),
    Tab("Delta Apps", Icons.Filled.Apps),
    Tab("Settings", Icons.Filled.Settings),
)

private data class NavState(val tab: Int, val route: Route?, val depth: Int)

@Composable
private fun StoreRoot(vm: StoreViewModel) {
    val c = Store.colors
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val stack = remember { mutableStateListOf<Route>() }
    var viewer by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val newsList = rememberLazyListState()
    val deltaList = rememberLazyListState()
    val followList = rememberLazyListState()
    var appsSegment by rememberSaveable { mutableIntStateOf(0) }
    val conflict by vm.conflict.collectAsState()
    val scope = rememberCoroutineScope()
    val extras by vm.extras.collectAsState()
    // Recompose when the app lists change so detail pages find their app.
    vm.home.collectAsState().value
    vm.following.collectAsState().value

    LaunchedEffect(Unit) {
        delay(1500) // let the store appear first
        vm.maybeAskForNotifications()
    }

    // Tapped an update notification: open that app's page.
    val openRequest by vm.openRequest.collectAsState()
    LaunchedEffect(openRequest) {
        val key = openRequest ?: return@LaunchedEffect
        repeat(50) { if (vm.appByKey(key) == null) delay(100) }
        viewer = null
        stack.clear()
        tab = 1
        stack.add(Route.Detail(key))
        vm.consumeOpen()
    }

    BackHandler(enabled = viewer != null || stack.isNotEmpty() || tab != 0) {
        when {
            viewer != null -> viewer = null
            stack.isNotEmpty() -> stack.removeAt(stack.lastIndex)
            else -> tab = 0
        }
    }

    val focus = LocalFocusManager.current

    fun selectTab(i: Int) {
        focus.clearFocus()
        if (i == tab) {
            if (stack.isNotEmpty()) stack.clear()
            else scope.launch {
                when (i) {
                    0 -> newsList.animateScrollToItem(0)
                    1 -> (if (appsSegment == 0) deltaList else followList).animateScrollToItem(0)
                }
            }
        } else {
            stack.clear()
            tab = i
        }
    }

    fun nameOf(key: String) = vm.appByKey(key)?.displayName(extras[key]) ?: key.substringAfter('/')

    Box(Modifier.fillMaxSize().background(c.background)) {
        Scaffold(
            containerColor = c.background,
            bottomBar = { TabBar(tab, ::selectTab) },
        ) { padding ->
            val bottomOnly = PaddingValues(bottom = padding.calculateBottomPadding())
            AnimatedContent(
                targetState = NavState(tab, stack.lastOrNull(), stack.size),
                transitionSpec = {
                    when {
                        targetState.depth > initialState.depth ->
                            slideInHorizontally { it } togetherWith slideOutHorizontally { -it / 3 } + fadeOut()
                        targetState.depth < initialState.depth ->
                            slideInHorizontally { -it / 3 } + fadeIn() togetherWith slideOutHorizontally { it }
                        else -> fadeIn() togetherWith fadeOut()
                    }
                },
                contentKey = { it.tab to it.route },
                label = "nav",
            ) { nav ->
                val backLabel = if (nav.depth <= 1) {
                    if (nav.tab == 1 && appsSegment == 1) "Following" else Tabs[nav.tab].title
                } else when (val prev = stack.getOrNull(nav.depth - 2)) {
                    is Route.Detail -> nameOf(prev.key)
                    Route.Search -> "Search"
                    else -> "Back"
                }
                val pop: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
                when (val route = nav.route) {
                    null -> when (nav.tab) {
                        0 -> NewsScreen(vm, newsList, bottomOnly, onOpen = { stack.add(Route.Detail(it.key)) }, onAccount = { stack.add(Route.Account) })
                        1 -> AppsScreen(
                            vm, appsSegment, { appsSegment = it }, deltaList, followList, bottomOnly,
                            onOpen = { stack.add(Route.Detail(it.key)) },
                            onSearch = { stack.add(Route.Search) },
                        )
                        else -> SettingsScreen(vm, bottomOnly)
                    }
                    is Route.Detail -> {
                        val app = vm.appByKey(route.key)
                        if (app == null) {
                            MissingApp(pop)
                        } else {
                            DetailScreen(
                                app, vm, backLabel, bottomOnly,
                                onBack = pop,
                                onHistory = { stack.add(Route.History(route.key)) },
                                onScreenshot = { viewer = route.key to it },
                            )
                        }
                    }
                    Route.Search -> SearchScreen(
                        vm, backLabel, bottomOnly, onBack = pop,
                        onOpen = { stack.add(Route.Detail(it.key)) },
                    )
                    Route.Account -> AccountScreen(vm, backLabel, bottomOnly, onBack = pop)
                    is Route.History -> {
                        val app = vm.appByKey(route.key)
                        if (app == null) MissingApp(pop)
                        else HistoryScreen(app, vm, backLabel, bottomOnly, onBack = pop)
                    }
                }
            }
        }

        // Opaque status bar behind scrolled content.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(c.background))

        conflict?.let { cf ->
            AlertDialog(
                onDismissRequest = { vm.resolveConflict(false) },
                title = { Text("Can't update ${cf.appName}") },
                text = {
                    Text(
                        "The ${cf.appName} on this phone was signed with a different key than the GitHub release, " +
                            "so Android won't install it as an update. Uninstall it first, and GitStore will install " +
                            "the new version when you come back. The app's data will be removed.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = { vm.resolveConflict(true) }) { Text("Uninstall", color = c.destructive) }
                },
                dismissButton = { TextButton(onClick = { vm.resolveConflict(false) }) { Text("Cancel") } },
                containerColor = if (c.dark) c.card else c.background,
            )
        }

        AnimatedVisibility(viewer != null, enter = fadeIn(), exit = fadeOut()) {
            val v = viewer
            val shots = v?.let { extras[it.first]?.screenshots }.orEmpty()
            if (v != null && shots.isNotEmpty()) ScreenshotViewer(shots, v.second) { viewer = null }
        }
    }
}

@Composable
private fun MissingApp(onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Store.colors.background), contentAlignment = Alignment.Center) {
        CenterMessage("App unavailable", "This app is no longer in your store.", "Go Back", onBack)
    }
}

@Composable
private fun TabBar(selected: Int, onSelect: (Int) -> Unit) {
    val c = Store.colors
    Column(Modifier.background(c.background)) {
        Hairline()
        Row(Modifier.navigationBarsPadding().fillMaxWidth().height(56.dp)) {
            Tabs.forEachIndexed { i, t ->
                val tint = if (i == selected) c.accent else c.secondary
                Column(
                    Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(i) }
                        .padding(top = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(t.icon, t.title, tint = tint, modifier = Modifier.size(26.dp))
                    Text(t.title, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
