package com.mjreader

import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.mjbase.ui.MjAction
import dev.mjbase.ui.MjDefaults
import dev.mjbase.ui.MjTheme
import dev.mjbase.ui.MjThemeMode
import dev.mjbase.ui.R as MjResources
import dev.mjbase.ui.updates.MjRelease
import dev.mjbase.ui.updates.MjUpdatesOverview
import dev.mjbase.ui.updates.MjUpdatesPage
import java.util.function.Consumer

internal class ReaderUpdatePage(
    activity: ComponentActivity,
    theme: ReaderOptions,
    installedVersion: String,
    installedCode: Long,
    check: Runnable,
    primaryAction: Runnable,
    cancelDownload: Runnable,
    downloadAgain: Runnable,
    notifications: Runnable,
    automatic: Consumer<Boolean>,
) {
    data class State(
        val release: AppUpdates.Release?,
        val automatic: Boolean,
        val checking: Boolean,
        val busy: Boolean,
        val hasDownload: Boolean,
        val ready: Boolean,
        val failed: Boolean,
        val progress: Int,
        val bytes: Long,
        val verifying: Boolean,
        val eta: String,
        val message: String,
        val primaryLabel: String?,
        val secondaryLabel: String,
        val needsNotifications: Boolean,
    )

    private var state by mutableStateOf<State?>(null)

    init {
        val light = theme.light()
        val mode = if (light) MjThemeMode.Light else MjThemeMode.Dark
        val defaults = if (light) MjDefaults.lightColorScheme else MjDefaults.darkColorScheme
        val palette = defaults.copy(
            primary = Color(theme.accent()), onPrimary = Color(theme.onAccent()),
            primaryContainer = Color(theme.selection()), onPrimaryContainer = Color(theme.onSelection()),
            background = Color(theme.background()), onBackground = Color(theme.ink()),
            surface = Color(theme.surface()), onSurface = Color(theme.ink()),
            onSurfaceVariant = Color(theme.muted()), surfaceContainerHigh = Color(theme.surfaceHigh()),
            outline = Color(theme.outline()), error = Color(theme.error()),
        )
        val bars = if (light) SystemBarStyle.light(theme.background(), theme.surface())
        else SystemBarStyle.dark(theme.background())
        activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        activity.setContent {
            val current = state ?: return@setContent
            val release = current.release?.let { MjRelease(it.version(), it.versionCode(), it.size()) }
            val overview = MjUpdatesOverview(
                installedVersion, installedCode, release, current.automatic, true, AppUpdates.RELEASES,
            )
            val downloading = current.hasDownload && !current.ready && !current.failed
            MjTheme(mode, lightColors = palette, darkColors = palette) {
                Surface(Modifier.fillMaxSize(), color = palette.background) {
                    MjUpdatesPage(
                        overview = overview,
                        onBack = activity::finish,
                        backLabel = stringResource(R.string.update_back),
                        onAutomaticChange = automatic::accept,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                        notificationAction = { width ->
                            if (current.needsNotifications) {
                                MjAction(stringResource(MjResources.string.mj_update_notifications),
                                    notifications::run, width, secondary = true)
                            }
                        },
                    ) { width ->
                        val checkLabel = stringResource(MjResources.string.mj_update_check)
                        when {
                            current.checking -> AndroidView(
                                factory = { ReaderSkeleton(it, theme, ReaderSkeleton.Layout.TEXT) },
                                modifier = width.fillMaxWidth().height(64.dp),
                            )
                            downloading -> {
                                if (current.progress < 0 || current.verifying) AndroidView(
                                    factory = { ReaderSkeleton(it, theme, ReaderSkeleton.Layout.TRACK) },
                                    modifier = width.height(8.dp),
                                )
                                else {
                                    Text("${current.progress}%", style = MaterialTheme.typography.headlineMedium)
                                    LinearProgressIndicator({ current.progress.coerceIn(0, 100) / 100f }, width.height(8.dp))
                                }
                                if (current.bytes >= 0 && release != null)
                                    Text("${Formatter.formatShortFileSize(activity, current.bytes)} / ${Formatter.formatShortFileSize(activity, release.bytes)}")
                                if (current.eta.isNotBlank()) Text(current.eta, style = MaterialTheme.typography.bodyMedium)
                                Text(stringResource(if (current.verifying) MjResources.string.mj_update_verifying
                                    else MjResources.string.mj_update_will_verify), style = MaterialTheme.typography.bodyMedium)
                            }
                            release == null -> MjAction(checkLabel, check::run, width, enabled = !current.busy)
                            else -> MjAction(current.primaryLabel ?: stringResource(MjResources.string.mj_update_action),
                                primaryAction::run, width, enabled = !current.busy)
                        }
                        if (release != null && !current.checking && !downloading) {
                            MjAction(checkLabel, check::run, width, secondary = true, enabled = !current.busy)
                        }
                        if (current.hasDownload) {
                            val secondaryAction = if (current.ready) downloadAgain else cancelDownload
                            MjAction(current.secondaryLabel, secondaryAction::run, width,
                                secondary = true, enabled = !current.busy)
                        }
                        if (current.message.isNotBlank()) {
                            Text(current.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (current.failed) palette.error else palette.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    fun render(value: State) {
        state = value
    }
}
