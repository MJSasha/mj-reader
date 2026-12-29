package com.mjreader

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import dev.mjbase.ui.MjAction
import dev.mjbase.ui.MjAppScaffold
import dev.mjbase.ui.MjLoadingLayout
import dev.mjbase.ui.MjSkeleton
import dev.mjbase.ui.MjSkeletonBlock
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
        val needsNotifications: Boolean,
    )

    private var state by mutableStateOf<State?>(null)

    init {
        val bars = if (theme.light()) SystemBarStyle.light(theme.background(), theme.surface())
        else SystemBarStyle.dark(theme.background())
        activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        activity.setContent {
            val current = state ?: return@setContent
            val release = current.release?.let { MjRelease(it.version(), it.versionCode(), it.size()) }
            val overview = MjUpdatesOverview(
                installedVersion, installedCode, release, current.automatic, true, AppUpdates.RELEASES,
            )
            val downloading = current.hasDownload && !current.ready && !current.failed
            ReaderComposeTheme(theme) {
                MjAppScaffold(
                    destinations = emptyList(),
                    active = "updates",
                    onSelect = {},
                    navigationVisible = false,
                ) {
                    SettingsLayout(activity, theme) { pane ->
                        MjUpdatesPage(
                            modifier = pane,
                            overview = overview,
                            onBack = activity::finish,
                            backLabel = stringResource(R.string.update_back),
                            onAutomaticChange = automatic::accept,
                            notificationAction = { width ->
                                if (current.needsNotifications) {
                                    MjAction(stringResource(MjResources.string.mj_update_notifications),
                                        notifications::run, width, secondary = true)
                                }
                            },
                        ) { width ->
                            MjLoadingLayout(
                                loading = current.checking && release == null,
                                placeholder = {
                                    MjSkeleton(stringResource(MjResources.string.mj_update_checking)) {
                                        MjSkeletonBlock(width.height(52.dp))
                                    }
                                },
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    when {
                                        current.checking -> MjAction(
                                            stringResource(MjResources.string.mj_update_checking), check::run, width, loading = true,
                                        )
                                        downloading -> DownloadProgress(current, release, width)
                                        release == null -> MjAction(
                                            stringResource(MjResources.string.mj_update_check), check::run, width, enabled = !current.busy,
                                        )
                                        else -> {
                                            if (current.ready) UpdateNote(stringResource(MjResources.string.mj_update_ready_body, release.name))
                                            MjAction(current.primaryLabel ?: stringResource(MjResources.string.mj_update_action),
                                                primaryAction::run, width, enabled = !current.busy)
                                            UpdateNote(stringResource(MjResources.string.mj_update_android_confirmation))
                                        }
                                    }
                                    if (!current.checking && current.message.isNotBlank()) {
                                        UpdateNote(current.message, error = current.failed)
                                    }
                                    if (current.hasDownload && !current.ready && !current.checking) {
                                        TextButton(cancelDownload::run, width.heightIn(min = 48.dp), enabled = !current.busy) {
                                            Text(stringResource(MjResources.string.mj_update_cancel), fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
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

@Composable
private fun SettingsLayout(activity: ComponentActivity, theme: ReaderOptions, content: @Composable (Modifier) -> Unit) {
    if (activity.callingActivity == null || !SettingsMenu.split(activity)) {
        content(Modifier)
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.widthIn(max = ReaderNavigation.MAX_WIDTH.dp).fillMaxHeight()) {
            AndroidView(
                factory = { SettingsMenu.updatesIndex(activity, theme) },
                modifier = Modifier.weight(1.1f).fillMaxHeight(),
            )
            VerticalDivider()
            content(Modifier.weight(1f))
        }
    }
}

@Composable
private fun DownloadProgress(current: ReaderUpdatePage.State, release: MjRelease?, modifier: Modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (current.progress < 0 || current.verifying) {
            MjSkeleton(stringResource(
                if (current.verifying) MjResources.string.mj_update_verifying
                else MjResources.string.mj_update_will_verify,
            )) {
                MjSkeletonBlock(modifier.height(8.dp))
            }
        } else {
            val percent = current.progress.coerceIn(0, 100)
            Text(stringResource(MjResources.string.mj_update_percent, percent),
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(
                progress = { percent / 100f }, modifier = modifier.height(8.dp).testTag("update-download-progress"),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
            )
        }
        if (current.bytes >= 0 && release != null) {
            val mib = 1024.0 * 1024.0
            Text(stringResource(MjResources.string.mj_update_progress_size, current.bytes / mib, release.bytes / mib))
        }
        if (current.eta.isNotBlank()) Text(current.eta)
        Text(stringResource(if (current.verifying) MjResources.string.mj_update_verifying else MjResources.string.mj_update_will_verify),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun UpdateNote(message: String, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium,
        color = if (error) colors.error else colors.onSurfaceVariant)
}
