package com.mjreader

import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.doOnPreDraw
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.viewinterop.AndroidView
import dev.mjbase.ui.MjAppScaffold
import dev.mjbase.ui.MjDestination
import java.util.function.Consumer

internal class CatalogScaffold(
    activity: CatalogActivity,
    theme: ReaderOptions,
    openingMotion: ReaderNavigation.Motion?,
    select: Consumer<ReaderNavigation.Tab>,
) {
    private var arrival = openingMotion?.takeIf { it.swipe() }
    private var content by mutableStateOf<View?>(null)
    private var selected by mutableStateOf(ReaderNavigation.Tab.SEARCH)
    private var rootRoute by mutableStateOf(false)
    private var focused by mutableStateOf(activity.hasWindowFocus())
    private val destinations = ReaderNavigation.Tab.values().map { tab ->
        val icon = when (tab) {
            ReaderNavigation.Tab.HOME -> Icons.Outlined.MenuBook
            ReaderNavigation.Tab.SEARCH -> Icons.Outlined.Search
            ReaderNavigation.Tab.DOWNLOADS -> Icons.Outlined.Download
            ReaderNavigation.Tab.SETTINGS -> Icons.Outlined.Settings
        }
        MjDestination(tab.name, activity.getString(tab.title), icon)
    }
    val view = ComposeView(activity).apply {
        tag = ReaderNavigation.TAG
        setContent {
            ReaderComposeTheme(theme) {
                MjAppScaffold(
                    destinations = destinations,
                    active = selected.name,
                    onSelect = { select.accept(ReaderNavigation.Tab.valueOf(it)) },
                    swipeEnabled = focused && rootRoute,
                ) {
                    AndroidView(
                        factory = { context ->
                            object : FrameLayout(context) {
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
                        },
                        modifier = Modifier.fillMaxSize(),
                        update = { host ->
                            val page = content
                            if (host.getChildAt(0) !== page) {
                                host.removeAllViews()
                                if (page != null) {
                                    host.addView(page, FrameLayout.LayoutParams(-1, -1))
                                    val motion = arrival
                                    arrival = null
                                    if (motion != null && ValueAnimator.areAnimatorsEnabled()) {
                                        val destination = selected
                                        page.doOnPreDraw {
                                            if (page.parent === host && ValueAnimator.areAnimatorsEnabled()) {
                                                val direction = motion.directionTo(destination, page.layoutDirection)
                                                page.translationX = -direction * host.width * ReaderNavigation.SWIPE_ARRIVAL_FRACTION
                                                page.animate().translationX(0f)
                                                    .setDuration(ReaderNavigation.SWIPE_ARRIVAL_MS.toLong())
                                                    .setInterpolator(PathInterpolator(0f, 0f, .2f, 1f))
                                                    .start()
                                            }
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    init {
        val bars = if (theme.light()) SystemBarStyle.light(theme.background(), theme.surface())
        else SystemBarStyle.dark(theme.background())
        activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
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
