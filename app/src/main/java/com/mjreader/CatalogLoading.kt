package com.mjreader

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import dev.mjbase.ui.MjBoundedPane
import dev.mjbase.ui.MjSkeleton
import dev.mjbase.ui.MjSkeletonBlock

internal object CatalogLoading {
    @JvmStatic
    fun create(context: Context, theme: ReaderOptions, label: String, editions: Boolean) =
        ComposeView(context).apply {
            tag = "catalog-loading-skeleton"
            setContent {
                ReaderComposeTheme(theme) {
                    MjBoundedPane {
                        MjSkeleton(label, gap = 8.dp) {
                            repeat(3) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (!editions) MjSkeletonBlock(Modifier.width(42.dp).height(60.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        MjSkeletonBlock(Modifier.fillMaxWidth(.8f).height(18.dp))
                                        MjSkeletonBlock(Modifier.fillMaxWidth(.55f).height(14.dp))
                                        MjSkeletonBlock(Modifier.fillMaxWidth(.65f).height(12.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
}
