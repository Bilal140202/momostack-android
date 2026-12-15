package com.momostack.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.momostack.app.feature.insights.VaultInsights
import com.momostack.app.ui.theme.IndigoPrimary
import com.momostack.app.ui.theme.Slate500
import com.momostack.app.ui.viewmodel.VaultViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Vault Insights: real statistics computed on-device from the user's own
 * saved links, notes, screenshots and offline PDFs.
 */
@Composable
fun InsightsSubscreen(
    viewModel: VaultViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var insights by remember { mutableStateOf<VaultInsights?>(null) }

    LaunchedEffect(Unit) {
        insights = viewModel.loadVaultInsights(context)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SubscreenHeader(title = "Vault Insights", onBack = onBack)

        val data = insights
        if (data == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = IndigoPrimary, modifier = Modifier.size(32.dp))
            }
            return@Column
        }

        if (data.totalItems == 0 && data.screenshots == 0) {
            InsightsCard(title = "Your vault is empty") {
                Text(
                    text = "Save a link from any app with Share > \"Save to MomoStack\", " +
                        "write a note, or import your browser bookmarks from " +
                        "Settings > Backup & Restore. Insights about what you keep " +
                        "will appear here, computed on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Slate500
                )
            }
            Spacer(modifier = Modifier.height(40.dp))
            return@Column
        }

        // Headline counts, two per row.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Links saved", data.totalLinks.toString(), Modifier.weight(1f))
            StatCard("Notes", data.totalNotes.toString(), Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Screenshots", data.screenshots.toString(), Modifier.weight(1f))
            StatCard("Favourites", data.favorites.toString(), Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Archived", data.archived.toString(), Modifier.weight(1f))
            StatCard(
                "Offline PDFs",
                if (data.offlinePdfCount == 0) "0"
                else "${data.offlinePdfCount} (${formatBytes(data.offlinePdfBytes)})",
                Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        InsightsCard(title = "Duplicates") {
            Text(
                text = if (data.duplicateGroupCount == 0) {
                    "No duplicate links. Every saved address is unique once tracking " +
                        "parameters are stripped."
                } else {
                    "${data.duplicateItemCount} saved items share ${data.duplicateGroupCount} " +
                        "address${if (data.duplicateGroupCount == 1) "" else "es"} between them. " +
                        "Saving a link again merges into the existing copy instead of " +
                        "adding another, so these arrived by import or restore."
                },
                style = MaterialTheme.typography.bodySmall,
                color = Slate500
            )
        }

        if (data.topDomains.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            InsightsCard(title = "Most saved sites") {
                RankedBars(data.topDomains)
            }
        }

        if (data.topCategories.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            InsightsCard(title = "Biggest vaults") {
                RankedBars(data.topCategories)
            }
        }

        if (data.oldestCreatedAt != null && data.newestCreatedAt != null) {
            Spacer(modifier = Modifier.height(16.dp))
            InsightsCard(title = "Your collecting history") {
                Text(
                    text = "First saved ${formatDate(data.oldestCreatedAt)} · " +
                        "most recent ${formatDate(data.newestCreatedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Slate500
                )
            }
        }

        Spacer(modifier = Modifier.height(40.dp))
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = Slate500
            )
        }
    }
}

@Composable
private fun InsightsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun RankedBars(rows: List<Pair<String, Int>>) {
    val max = rows.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { (name, count) ->
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Slate500
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction = count.toFloat() / max.toFloat())
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(IndigoPrimary)
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

private fun formatDate(millis: Long): String =
    SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(millis))
