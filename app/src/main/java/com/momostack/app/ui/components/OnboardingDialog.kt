package com.momostack.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.momostack.app.ui.theme.IndigoPrimary
import com.momostack.app.ui.theme.Slate400
import com.momostack.app.ui.theme.Slate500

private data class OnboardingStep(
    val icon: ImageVector,
    val title: String,
    val body: String
)

private val ONBOARDING_STEPS = listOf(
    OnboardingStep(
        icon = Icons.Filled.Share,
        title = "Save from any app",
        body = "In Chrome, YouTube, Instagram or anywhere else, tap Share and choose " +
            "\"Save to MomoStack\". The link is filed into a vault automatically, " +
            "tracking parameters are stripped, and you stay in the app you were using."
    ),
    OnboardingStep(
        icon = Icons.Outlined.PhotoLibrary,
        title = "Screenshots you can search",
        body = "Share a screenshot to MomoStack and the text inside it is read on your " +
            "phone, so a recipe, a booking reference or a chat message is findable " +
            "later by searching the words in the picture."
    ),
    OnboardingStep(
        icon = Icons.Outlined.Shield,
        title = "Private, offline, yours",
        body = "There is no account and no MomoStack server: links, notes and " +
            "screenshots live in a vault on this phone. Archive any page as an " +
            "offline PDF, import your browser bookmarks, and back the whole vault " +
            "up to a file whenever you like."
    )
)

/**
 * First-run welcome tour. Shown once (the seen flag lives in UserPreferences)
 * and replayable from Settings > Help & FAQs.
 *
 * [onSaveFirstLink] is null when replayed from Help, where the add-link flow
 * is not reachable; the final step then offers a single Done button.
 */
@Composable
fun OnboardingDialog(
    onDismiss: () -> Unit,
    onSaveFirstLink: (() -> Unit)? = null
) {
    var stepIndex by remember { mutableIntStateOf(0) }
    val step = ONBOARDING_STEPS[stepIndex]
    val isLastStep = stepIndex == ONBOARDING_STEPS.lastIndex

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MomoMascotView(size = 36.dp, animate = true, holdingCard = true)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (stepIndex == 0) "Welcome to MomoStack" else step.title,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(IndigoPrimary.copy(alpha = 0.14f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = step.icon,
                            contentDescription = null,
                            tint = IndigoPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = step.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Slate500
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    ONBOARDING_STEPS.indices.forEach { index ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(if (index == stepIndex) 9.dp else 7.dp)
                                .background(
                                    if (index == stepIndex) IndigoPrimary else Slate400.copy(alpha = 0.5f),
                                    CircleShape
                                )
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (isLastStep) {
                if (onSaveFirstLink != null) {
                    Button(
                        onClick = onSaveFirstLink,
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                    ) {
                        Text("Save my first link", color = Color.White)
                    }
                } else {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                    ) {
                        Text("Done", color = Color.White)
                    }
                }
            } else {
                Button(
                    onClick = { stepIndex++ },
                    colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                ) {
                    Text("Next", color = Color.White)
                }
            }
        },
        dismissButton = {
            when {
                isLastStep && onSaveFirstLink != null -> TextButton(onClick = onDismiss) {
                    Text("Explore the vault")
                }
                stepIndex > 0 -> TextButton(onClick = { stepIndex-- }) {
                    Text("Back")
                }
                else -> TextButton(onClick = onDismiss) {
                    Text("Skip")
                }
            }
        }
    )
}
