package com.velvet.app.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.Job
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.velvet.app.VelvetApp
import com.velvet.app.data.AppUpdater
import com.velvet.app.data.LoadResult
import com.velvet.app.data.YouTube
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = this
            val notifPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
            ) { /* optional: notifications power live download progress */ }
            LaunchedEffect(Unit) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    val prefs = context.getSharedPreferences("velvet_setup", MODE_PRIVATE)
                    val alreadyAsked = prefs.getBoolean("notif_permission_prompted", false)
                    val granted = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (!granted && !alreadyAsked) {
                        prefs.edit().putBoolean("notif_permission_prompted", true).apply()
                        notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            val library = VelvetApp.library
            val initialDark = remember(library) { library.data.value.isDarkTheme }
            val dark by remember(library) {
                library.data.map { it.isDarkTheme }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialDark)
            LaunchedEffect(dark) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            VelvetTheme { AppRoot() }
        }
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.connect(this)
    }

    override fun onResume() {
        super.onResume()
        PlayerConnection.onForeground()
    }

    override fun onStop() {
        PlayerConnection.disconnect()
        super.onStop()
    }

    private var lastShareHandledAtMs: Long = 0L

    /** "Share → VELVET" from the YouTube app plays that video's audio. */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val now = System.currentTimeMillis()
        if (now - lastShareHandledAtMs < 800L) return
        val raw = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.length <= 2048 } ?: return
        val id = YouTube.videoIdFromText(raw) ?: return
        lastShareHandledAtMs = now
        lifecycleScope.launch {
            val song = withContext(Dispatchers.IO) {
                runCatching { YouTube.songFrom(YouTube.streamInfo(id)) }.getOrNull()
            }
            if (song == null) {
                Toast.makeText(this@MainActivity, "Couldn't open that link", Toast.LENGTH_SHORT).show()
            } else {
                PlayerConnection.startRadio(song)
            }
        }
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("Home", Icons.Default.Home),
    Tab("Search", Icons.Default.Search),
    Tab("Library", AppIcons.Library),
)

internal fun resolveRootContentBottomPadding(
    dockHeight: Dp,
    imeBottomPx: Int,
    navBottomPx: Int,
    densityPxPerDp: Float,
): Dp {
    val safeDensity = densityPxPerDp.coerceAtLeast(1f)
    val imeAboveNavDp = (((imeBottomPx - navBottomPx).coerceAtLeast(0)) / safeDensity).dp
    return nonNegativeDpPadding(maxOf(dockHeight, imeAboveNavDp))
}

@Composable
private fun AppRoot() {
    // survives rotation and the app being recreated
    val nav = rememberSaveable(saver = Navigator.Saver) { Navigator() }
    var menu by remember { mutableStateOf<SongMenuRequest?>(null) }
    val homeVm: HomeViewModel = viewModel(key = "home")
    val searchVm: SearchViewModel = viewModel(key = "search")
    val entryStores: EntryStores = viewModel(key = "entry-stores")
    val snackbarHostState = remember { androidx.compose.material3.SnackbarHostState() }
    val context = LocalContext.current

    // Keep Search tab fresh after leaving it when no search detail page is open (history is preserved).
    var lastTab by remember { mutableIntStateOf(nav.tab) }
    LaunchedEffect(nav.tab) {
        if (lastTab == 1 && nav.tab != 1 && nav.entriesForTab(1).isEmpty()) {
            searchVm.resetToHome()
        }
        lastTab = nav.tab
    }
    val hasPlayer = PlayerConnection.current != null
    val activeSongForLyrics = PlayerConnection.current
    val autoLyricsEnabled = remember(activeSongForLyrics?.id) { VelvetApp.library.data.value.autoLyrics }
    LaunchedEffect(activeSongForLyrics?.id, autoLyricsEnabled) {
        if (activeSongForLyrics != null) {
            com.velvet.app.data.LyricsController.ensureLoaded(activeSongForLyrics, autoLyricsEnabled)
        }
    }
    // Apply dock/IME bottom room purely during the layout pass so IME animations never recompose AppRoot.
    var dockHeightPx by remember { mutableIntStateOf(0) }
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars

    // tell the user once if their library file had to be recovered
    LaunchedEffect(Unit) {
        when (val result = VelvetApp.library.loadResult) {
            is LoadResult.Loaded -> if (result.fromBackup) {
                Toast.makeText(context, "Your library file was damaged, so the last good copy was restored", Toast.LENGTH_LONG).show()
            }
            is LoadResult.Failed -> Toast.makeText(
                context, "Your library couldn't be read. A copy was kept and your downloads are untouched", Toast.LENGTH_LONG,
            ).show()
            else -> Unit
        }
    }
    val saveError by VelvetApp.library.saveError.collectAsStateWithLifecycle()
    LaunchedEffect(saveError) {
        saveError?.let { Toast.makeText(context, "Couldn't save your library: $it", Toast.LENGTH_LONG).show() }
    }

    // Raw "Playback error: Source error" toast disabled: PlaybackService self-heals transient 403s silently
    // and records full details in DiagnosticsLogger / LastErrorTracker (Developer Options).
    LaunchedEffect(PlayerConnection.error) {
        if (PlayerConnection.error != null) {
            PlayerConnection.error = null
        }
    }

    val originRegistry = remember { OriginRegistry() }
    LaunchedEffect(nav, originRegistry) { nav.originProvider = originRegistry::consumeBestOrigin }

    BackHandler(enabled = nav.canGoBack) { nav.back() }

    // no Scaffold/Surface any more, so set the default text and icon color for every screen here
    CompositionLocalProvider(
        LocalNav provides nav,
        LocalOriginRegistry provides originRegistry,
        LocalSongMenu provides { menu = it },
        LocalSwipeSnackbar provides snackbarHostState,
        LocalContentColor provides velvetColors.text,
    ) {
        val initialOnboardingVisible = remember { !VelvetApp.library.data.value.onboardingCompleted }
        val onboardingVisible by remember {
            VelvetApp.library.data.map { !it.onboardingCompleted }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = initialOnboardingVisible)
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        val isPlayerOpen = nav.nowPlayingOpen && hasPlayer
        val focusSnapshot = FocusClearSnapshot(
            nowPlayingOpen = isPlayerOpen,
            routeDepth = nav.currentEntries.size,
            topEntryUid = nav.currentEntries.lastOrNull()?.uid,
            tab = nav.tab,
        )
        var prevFocusSnapshot by remember { mutableStateOf<FocusClearSnapshot?>(null) }
        LaunchedEffect(focusSnapshot) {
            if (FocusClearPolicy.shouldClearFocusOnTransition(prevFocusSnapshot, focusSnapshot)) {
                keyboardController?.hide()
                focusManager.clearFocus(force = true)
            }
            prevFocusSnapshot = focusSnapshot
        }
        val playerOpenAnim = remember { Animatable(if (isPlayerOpen) 1f else 0f) }
        var renderNowPlaying by remember { mutableStateOf(isPlayerOpen) }
        var interactiveMinimize by remember { mutableFloatStateOf(0f) }
        var rootWidthPx by remember { mutableFloatStateOf(0f) }
        var rootHeightPx by remember { mutableFloatStateOf(0f) }
        var miniPlayerOrigin by remember { mutableStateOf<NavOrigin?>(null) }

        val reduceAnimations = LocalReduceAnimations.current
        LaunchedEffect(isPlayerOpen, reduceAnimations) {
            if (isPlayerOpen) {
                renderNowPlaying = true
                interactiveMinimize = 0f
                if (reduceAnimations) playerOpenAnim.snapTo(1f)
                else playerOpenAnim.animateTo(1f, OriginTransformCalculator.windowOpenSpring)
            } else {
                if (interactiveMinimize > 0f) {
                    val remaining = (1f - interactiveMinimize).coerceIn(0f, 1f)
                    playerOpenAnim.snapTo(remaining * playerOpenAnim.value)
                    interactiveMinimize = 0f
                }
                if (reduceAnimations) playerOpenAnim.snapTo(0f)
                else playerOpenAnim.animateTo(0f, OriginTransformCalculator.windowCloseSpring)
                renderNowPlaying = false
            }
        }

        fun currentExpandFraction(): Float = (playerOpenAnim.value * (1f - interactiveMinimize)).coerceIn(0f, 1f)

        fun computePlayerSpec(): OriginTransformSpec = OriginTransformCalculator.compute(
            origin = miniPlayerOrigin,
            containerWidth = rootWidthPx,
            containerHeight = rootHeightPx,
            progress = currentExpandFraction(),
            isExiting = !isPlayerOpen,
            minStartScale = 0.86f,
            maxStartScale = 0.94f,
            targetCornerDp = 0f,
            targetScrimAlpha = 0.44f,
            fallbackOffsetYPx = (if (rootHeightPx > 0f) rootHeightPx * 0.85f else 1200f),
        )

        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged {
                    rootWidthPx = it.width.toFloat()
                    rootHeightPx = it.height.toFloat()
                }
                .pointerInput(originRegistry) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) {
                                event.changes.firstOrNull()?.position?.let(originRegistry::recordPointerDown)
                            }
                        }
                    }
                },
        ) {
            PaperBackground()

            Column(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val depthScale = 1f - 0.025f * currentExpandFraction()
                        scaleX = depthScale
                        scaleY = depthScale
                    }
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .layout { measurable, constraints ->
                        val imeAboveNavPx = (imeInsets.getBottom(this) - navInsets.getBottom(this)).coerceAtLeast(0)
                        val bottomPadPx = maxOf(dockHeightPx, imeAboveNavPx).coerceIn(0, constraints.maxHeight)
                        val childConstraints = constraints.copy(
                            minHeight = (constraints.minHeight - bottomPadPx).coerceAtLeast(0),
                            maxHeight = (constraints.maxHeight - bottomPadPx).coerceAtLeast(0),
                        )
                        val placeable = measurable.measure(childConstraints)
                        layout(placeable.width, (placeable.height + bottomPadPx).coerceAtMost(constraints.maxHeight)) {
                            placeable.placeRelative(0, 0)
                        }
                    },
            ) {
                PlayerConnection.brokenStreamingBanner?.let { bannerText ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    PlayerConnection.dismissStreamingBrokenBanner()
                                    nav.open(Route.Developer)
                                },
                            ) {
                                Text("Developer options")
                            }
                        }
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    RouteOverlayHost(
                        activeTab = nav.tab,
                        entries = nav.currentEntries,
                        nav = nav,
                        homeVm = homeVm,
                        searchVm = searchVm,
                        entryStores = entryStores,
                        isPlayerOpen = isPlayerOpen,
                        onboardingVisible = onboardingVisible,
                    )
                    androidx.compose.material3.SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }

            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .focusProperties {
                        canFocus = FocusClearPolicy.canBackgroundReceiveFocus(
                            isRootCovered = false,
                            isPlayerOpen = isPlayerOpen,
                            onboardingVisible = onboardingVisible,
                        )
                    }
                    .graphicsLayer {
                        val p = currentExpandFraction()
                        val scale = 1f - 0.04f * p
                        scaleX = scale
                        scaleY = scale
                        translationY = -10.dp.toPx() * p
                        alpha = (1f - p * 1.35f).coerceIn(0f, 1f)
                    }
                    .background(velvetColors.surface)
                    .navigationBarsPadding(),
            ) {
                Column(
                    Modifier.onSizeChanged { size -> dockHeightPx = size.height },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MiniPlayer(
                        onOpen = { nav.nowPlayingOpen = true },
                        onBoundsInRoot = { bounds ->
                            if (!renderNowPlaying) {
                                miniPlayerOrigin = bounds
                            }
                        },
                    )
                    BottomTabs(
                        selected = nav.tab,
                        onSelect = { i ->
                            if (i == 1 && nav.tab == 1) searchVm.resetToHome()
                            nav.selectTab(i)
                        },
                    )
                }
            }

            if (renderNowPlaying && hasPlayer) {
                val playerSpec by remember(miniPlayerOrigin, rootWidthPx, rootHeightPx) {
                    derivedStateOf { computePlayerSpec() }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .absorbUnhandledMainPointers(isPlayerOpen)
                        .graphicsLayer { alpha = playerSpec.scrimAlpha }
                        .background(Color.Black),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .focusGroup()
                        .graphicsLayer {
                            translationX = playerSpec.translationX
                            translationY = playerSpec.translationY
                            scaleX = playerSpec.scale
                            scaleY = playerSpec.scale
                            alpha = playerSpec.shellAlpha
                            if (playerSpec.cornerDp >= 1f) {
                                shape = RoundedCornerShape(kotlin.math.round(playerSpec.cornerDp).dp)
                                clip = true
                            }
                        },
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = currentExpandFraction()
                                alpha = (p / 0.25f).coerceIn(0f, 1f).let { t -> t * t * (3f - 2f * t) }
                            },
                    ) {
                        NowPlayingScreen(
                            onMinimizeDrag = { fraction -> interactiveMinimize = fraction },
                            onClose = { nav.nowPlayingOpen = false },
                        )
                    }
                }
            }

            RadioNotificationBanner(
                bannerState = PlayerConnection.radioBannerState,
                modifier = Modifier.align(Alignment.TopCenter),
                onDismiss = { PlayerConnection.dismissRadioBanner() },
            )

            AnimatedVisibility(
                visible = onboardingVisible,
                enter = VelvetMotion.modalFadeEnter(),
                exit = VelvetMotion.modalFadeExit(),
            ) {
                val onboardingInitialData = remember { VelvetApp.library.data.value }
                Box(Modifier.fillMaxSize()) {
                    if (onboardingVisible) {
                        Box(Modifier.fillMaxSize().absorbUnhandledMainPointers(true))
                    }
                    OnboardingSurveyScreen(
                        initialData = onboardingInitialData,
                        onAnalyzeStart = { languages, artists, genres ->
                            homeVm.refreshForTaste(
                                VelvetApp.library.data.value.copy(
                                    musicLanguages = languages,
                                    preferredArtists = artists.map { it.name },
                                    preferredGenres = genres,
                                    onboardingCompleted = true,
                                ),
                                forceRefresh = true,
                            )
                        },
                        onComplete = { languages, artists, genres ->
                            VelvetApp.library.completeOnboarding(languages, artists, genres)
                            homeVm.refreshAfterOnboarding()
                        },
                    )
                }
            }
        }

        menu?.let { request -> SongActionsSheet(request) { menu = null } }
    }
}

private class DisplayedRouteEntry(
    val entry: RouteStackEntry,
    val anim: Animatable<Float, AnimationVector1D>,
) {
    var isExiting by mutableStateOf(false)
    var job: Job? = null
}

@Composable
private fun RouteOverlayHost(
    activeTab: Int,
    entries: List<RouteStackEntry>,
    nav: Navigator,
    homeVm: HomeViewModel,
    searchVm: SearchViewModel,
    entryStores: EntryStores,
    isPlayerOpen: Boolean,
    onboardingVisible: Boolean,
) {
    val scope = rememberCoroutineScope()
    val displayed = remember { mutableStateListOf<DisplayedRouteEntry>() }
    var renderedTab by remember { mutableIntStateOf(activeTab) }
    val entryUids = entries.map { it.uid }

    val reduceAnimations = LocalReduceAnimations.current
    LaunchedEffect(activeTab, entryUids, reduceAnimations) {
        if (activeTab != renderedTab) {
            renderedTab = activeTab
            displayed.forEach { it.job?.cancel() }
            displayed.clear()
            entries.forEach { e ->
                displayed.add(DisplayedRouteEntry(e, Animatable(1f)))
            }
            return@LaunchedEffect
        }

        val targetUidSet = entryUids.toSet()
        // 1. Submerge routes that were popped cleanly back into their origin anchors
        displayed.forEach { item ->
            if (item.entry.uid !in targetUidSet && !item.isExiting) {
                item.isExiting = true
                item.job?.cancel()
                if (reduceAnimations) {
                    item.anim.snapTo(0f)
                    displayed.removeAll { it.entry.uid == item.entry.uid }
                } else {
                    item.job = scope.launch {
                        try {
                            item.anim.animateTo(0f, OriginTransformCalculator.windowCloseSpring)
                        } finally {
                            displayed.removeAll { it.entry.uid == item.entry.uid }
                        }
                    }
                }
            }
        }

        // 2. Bloom newly pushed routes directly out of their source button/card origin
        val existingUids = displayed.mapTo(HashSet()) { it.entry.uid }
        entries.forEach { entry ->
            if (entry.uid !in existingUids) {
                val created = DisplayedRouteEntry(entry, Animatable(if (reduceAnimations) 1f else 0f))
                val insertAt = displayed.indexOfFirst { it.isExiting }.let { idx ->
                    if (idx >= 0) idx else displayed.size
                }
                displayed.add(insertAt, created)
                if (!reduceAnimations) {
                    created.job = scope.launch {
                        created.anim.animateTo(1f, OriginTransformCalculator.windowOpenSpring)
                    }
                }
            }
        }
    }

    val isRootCovered by remember {
        derivedStateOf {
            displayed.any { !it.isExiting && it.anim.value >= 0.995f }
        }
    }

    val rootFocusAllowed = FocusClearPolicy.canBackgroundReceiveFocus(
        isRootCovered = isRootCovered,
        isPlayerOpen = isPlayerOpen,
        onboardingVisible = onboardingVisible,
    )

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .focusProperties { canFocus = rootFocusAllowed }
                .graphicsLayer {
                    val topActiveProgress = displayed.lastOrNull()?.anim?.value ?: 0f
                    val depthScale = if (VelvetMotion.reduced) 1f else 1f - 0.03f * topActiveProgress.coerceIn(0f, 1f)
                    scaleX = depthScale
                    scaleY = depthScale
                    alpha = if (isRootCovered) 0f else 1f
                },
        ) {
            PersistentRootTabs(
                activeTab = activeTab,
                homeVm = homeVm,
                searchVm = searchVm,
            )
        }

        val saveableStateHolder = rememberSaveableStateHolder()
        val aliveAllUids = nav.allAliveUids()
        val displayedUids = displayed.map { it.entry.uid }
        LaunchedEffect(aliveAllUids, displayedUids) {
            val alive = aliveAllUids + displayedUids
            entryStores.retain(alive).forEach { removedUid ->
                saveableStateHolder.removeState(removedUid)
            }
        }

        displayed.forEachIndexed { index, item ->
            key(item.entry.uid) {
                val coveredByAbove by remember(item.entry.uid, index, displayed.size) {
                    derivedStateOf {
                        (index + 1 until displayed.size).any { aboveIdx ->
                            val above = displayed.getOrNull(aboveIdx)
                            above != null && !above.isExiting && above.anim.value >= 0.995f
                        }
                    }
                }
                val entryInteractive = !item.isExiting && !coveredByAbove && !isPlayerOpen && !onboardingVisible
                if (!item.isExiting && !coveredByAbove && item.anim.value >= 0.995f) {
                    Box(Modifier.fillMaxSize().absorbUnhandledMainPointers(true))
                }
                OriginTransformBox(
                    origin = item.entry.origin,
                    progressProvider = { item.anim.value },
                    isExiting = item.isExiting,
                    containerBackground = velvetColors.background,
                    showScrim = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusGroup()
                        .focusProperties { canFocus = entryInteractive }
                        .graphicsLayer { alpha = if (coveredByAbove) 0f else 1f },
                ) {
                    saveableStateHolder.SaveableStateProvider(key = item.entry.uid) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides entryStores.ownerFor(item.entry.uid),
                        ) {
                            FrozenOnExit(frozen = item.isExiting) {
                                RenderDetailRoute(item.entry.route, nav)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderDetailRoute(route: Route, nav: Navigator) {
    when (route) {
        Route.Liked -> LikedScreen(onBack = nav::back)
        Route.Recent -> RecentScreen(onBack = nav::back)
        Route.History -> HistoryScreen(onBack = nav::back)
        Route.Downloads -> DownloadsScreen(onBack = nav::back)
        Route.Settings -> SettingsScreen(onBack = nav::back)
        Route.AccentColor -> ThemePickerScreen(onBack = nav::back)
        Route.ListeningLanguages -> ListeningLanguagesScreen(onBack = nav::back)
        Route.ChartRegion -> ChartRegionScreen(onBack = nav::back)
        Route.Equalizer -> EqualizerScreen(onBack = nav::back)
        Route.Import -> ImportScreen(onBack = nav::back)
        Route.Developer -> DeveloperScreen(onBack = nav::back)
        Route.QueueHealth -> QueueHealthScreen(onBack = nav::back)
        is Route.LocalPlaylist -> LocalPlaylistScreen(route.id, onBack = nav::back)
        is Route.Album -> AlbumScreen(route.album, onBack = nav::back)
        is Route.Artist -> ArtistScreen(route.artist, onBack = nav::back)
        is Route.Genre -> GenreScreen(route.name, onBack = nav::back)
        is Route.Mood -> MoodCategoryScreen(title = route.title, params = route.params, onBack = nav::back)
    }
}

@Composable
private fun PersistentRootTabs(
    activeTab: Int,
    homeVm: HomeViewModel,
    searchVm: SearchViewModel,
) {
    var settledTab by remember { mutableIntStateOf(activeTab) }
    var outgoingTab by remember { mutableIntStateOf(activeTab) }
    val glideAnim = remember { Animatable(1f) }
    var directionSign by remember { mutableIntStateOf(1) }

    val reduceAnimations = LocalReduceAnimations.current
    LaunchedEffect(activeTab, reduceAnimations) {
        if (activeTab != settledTab) {
            outgoingTab = settledTab
            directionSign = if (activeTab > settledTab) 1 else -1
            settledTab = activeTab
            if (reduceAnimations) {
                glideAnim.snapTo(1f)
                outgoingTab = activeTab
            } else {
                glideAnim.snapTo(0f)
                glideAnim.animateTo(
                    targetValue = 1f,
                    // Fast, crisp 120Hz critically-damped glide driven by VelvetMotion
                    animationSpec = VelvetMotion.Springs.WindowOpen,
                )
                outgoingTab = activeTab
            }
        }
    }

    val isTransitioning by remember {
        derivedStateOf { outgoingTab != settledTab && glideAnim.value < 0.999f }
    }

    Layout(
        content = {
            @Composable
            fun tabSlot(tabIndex: Int, content: @Composable () -> Unit) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = glideAnim.value
                            val transitioning = outgoingTab != settledTab && p < 0.999f
                            val isIncoming = tabIndex == settledTab
                            val isOutgoing = transitioning && tabIndex == outgoingTab
                            val travelPx = size.width * 0.20f
                            translationX = when {
                                isIncoming && transitioning -> directionSign * travelPx * (1f - p)
                                isOutgoing -> -directionSign * travelPx * 0.55f * p
                                else -> 0f
                            }
                            val s = when {
                                isIncoming && transitioning -> 0.976f + 0.024f * p
                                isOutgoing -> 1f - 0.024f * p
                                else -> 1f
                            }
                            scaleX = s
                            scaleY = s
                            alpha = when {
                                isIncoming && transitioning -> p.coerceIn(0f, 1f)
                                isIncoming -> 1f
                                isOutgoing -> (1f - p * 1.15f).coerceIn(0f, 1f)
                                else -> 0f
                            }
                        },
                ) {
                    content()
                }
            }

            tabSlot(0) { HomeScreen(homeVm) }
            tabSlot(1) { SearchScreen(searchVm) }
            tabSlot(2) { LibraryScreen() }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        // Keep active & transitioning tabs laid out cleanly so closing overlaid routes incurs zero Frame-1 layout hitches
        val placeables = measurables.mapIndexed { idx, measurable ->
            val shouldPlace = (idx == settledTab || (isTransitioning && idx == outgoingTab))
            if (shouldPlace) measurable.measure(constraints) else null
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            // Draw outgoing first so incoming tab glides cleanly over it
            if (isTransitioning) {
                placeables.getOrNull(outgoingTab)?.placeRelative(0, 0)
            }
            placeables.getOrNull(settledTab)?.placeRelative(0, 0)
        }
    }
}

@Composable
private fun BottomTabs(selected: Int, onSelect: (Int) -> Unit) {
    HorizontalDivider(color = velvetColors.rule)
    val barModifier = Modifier
        .fillMaxWidth()
        .background(velvetColors.background)
        .selectableGroup()
        .padding(horizontal = 16.dp, vertical = 5.dp)
    Row(
        barModifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, tab ->
            val active = i == selected
            val background by animateColorAsState(
                if (active) velvetColors.surface else velvetColors.background,
                VelvetMotion.fastTween(),
                label = "tabBackground",
            )
            val tint by animateColorAsState(
                if (active) velvetColors.accentText else velvetColors.muted,
                VelvetMotion.fastTween(),
                label = "tabContent",
            )
            val tabShape = RoundedCornerShape(12.dp)
            Column(
                Modifier
                    .weight(1f)
                    .clip(tabShape)
                    .background(background)
                    .selectable(selected = active, role = Role.Tab) { onSelect(i) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(tab.icon, null, tint = tint, modifier = Modifier.size(22.dp))
                Text(tab.label, style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
    }
}

private fun Modifier.absorbUnhandledMainPointers(enabled: Boolean): Modifier =
    if (!enabled) {
        this
    } else {
        pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }

