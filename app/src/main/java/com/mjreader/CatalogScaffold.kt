package com.mjreader

import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.doOnPreDraw
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.mjbase.foundation.MjDimensions
import dev.mjbase.ui.mjScreenEntrance
import dev.mjbase.ui.rememberMjDestinationSwipeState
import java.util.function.BiConsumer

/** Compact routes use MJ Base's interactive gesture and the same dock as the library. */
internal class CatalogScaffold(
    activity: CatalogActivity,
    theme: ReaderOptions,
    initial: ReaderNavigation.Tab,
    openingMotion: ReaderNavigation.Motion?,
    private val select: BiConsumer<ReaderNavigation.Tab, ReaderNavigation.Motion?>,
) {
    private var arrival = openingMotion?.takeIf { it.swipe() }
    private var content by mutableStateOf<View?>(null)
    private var selected by mutableStateOf(initial)
    private var rootRoute by mutableStateOf(false)
    private var focused by mutableStateOf(activity.hasWindowFocus())
    private val dock = ReaderNavigation.catalogDock(activity, theme, initial) { navigate(it, false) }

    private fun navigate(tab: ReaderNavigation.Tab, swipe: Boolean) {
        if (tab == selected) return
        val motion = dock.begin(selected, tab, swipe, ReaderNavigation.SWIPE_ARRIVAL_MS)
        select.accept(tab, motion)
    }

    val view = ComposeView(activity).apply {
        tag = ReaderNavigation.TAG
        setContent {
            ReaderComposeTheme(theme, primary = theme.onSelection()) {
                val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                val active = selected.name
                val gestures = if (focused && rootRoute && !imeVisible) rememberMjDestinationSwipeState(active) else null
                val input = gestures?.input(
                    active, active, ReaderNavigation.Tab.values().map { it.name },
                    LocalLayoutDirection.current, WindowInsets.systemGestures,
                ) { navigate(ReaderNavigation.Tab.valueOf(it), true) } ?: Modifier
                // Keep this decision through window focus changes and remote list refreshes.
                val horizontal = remember(active) { arrival != null || gestures?.arrivedBySwipe(active) == true }
                val entrance = if (horizontal || !isInTouchMode) Modifier else Modifier.mjScreenEntrance(active)
                val motion = gestures?.motion(active, MaterialTheme.colorScheme.background) ?: Modifier
                Scaffold(
                    bottomBar = {
                        if (!imeVisible) {
                            val bars = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                                .union(WindowInsets(bottom = 8.dp))
                            val preview = gestures?.previewDestination?.let { ReaderNavigation.Tab.valueOf(it) }
                            AndroidView(
                                factory = { dock },
                                modifier = Modifier.fillMaxWidth().windowInsetsPadding(bars).padding(horizontal = 8.dp)
                                    .height(MjDimensions.BOTTOM_NAVIGATION_HEIGHT_DP.dp),
                                update = { it.show(selected, preview) },
                            )
                        }
                    },
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                        .clipToBounds().then(input)) {
                        Box(Modifier.fillMaxSize().then(entrance).then(motion)) {
                            AndroidView(factory = { host(it) }, modifier = Modifier.fillMaxSize(), update = { mount(it) })
                        }
                    }
                }
            }
        }
    }

    private fun host(context: android.content.Context): FrameLayout = object : FrameLayout(context) {
        private val bounds = Rect()

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // Give native text fields and carousels first refusal for their entire gesture.
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                ReaderNavigation.hitsHorizontalControl(this, event.rawX, event.rawY, bounds)) {
                parent.requestDisallowInterceptTouchEvent(true)
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private fun mount(host: FrameLayout) {
        val page = content
        if (host.getChildAt(0) === page) return
        host.removeAllViews()
        if (page == null) return
        host.addView(page, FrameLayout.LayoutParams(-1, -1))
        val motion = arrival ?: return
        arrival = null
        val destination = selected
        page.doOnPreDraw {
            if (page.parent === host && ValueAnimator.areAnimatorsEnabled()) {
                val direction = motion.directionTo(destination, page.layoutDirection)
                page.translationX = -direction * host.width * ReaderNavigation.SWIPE_ARRIVAL_FRACTION
                page.animate().translationX(0f).setDuration(motion.duration().toLong())
                    .setInterpolator(ReaderNavigation.EASE_OUT).start()
            }
        }
    }

    init {
        val bars = if (theme.light()) SystemBarStyle.light(theme.background(), theme.surface())
        else SystemBarStyle.dark(theme.background())
        activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        if (openingMotion != null) dock.travel(openingMotion, initial)
    }

    fun show(page: View, route: ReaderNavigation.Tab, isRootRoute: Boolean) {
        content = page
        selected = route
        rootRoute = isRootRoute
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        focused = hasFocus
    }
}
