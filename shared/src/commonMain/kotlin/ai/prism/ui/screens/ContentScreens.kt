package ai.prism.ui.screens

import ai.prism.resources.Res
import ai.prism.resources.action_new_chat
import ai.prism.resources.app_name
import ai.prism.resources.home_subtitle
import ai.prism.resources.welcome_text
import ai.prism.ui.components.PrismBadge
import ai.prism.ui.components.PrismMark
import ai.prism.ui.components.PrismPrimaryButton
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource

@Composable
fun WelcomePane(onNewChat: () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().testTag("welcome")) {
        val wide = maxWidth >= 680.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (wide) 40.dp else 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (wide) {
                Row(
                    Modifier.widthIn(max = 920.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    WelcomeIntro(onNewChat, compact = false, modifier = Modifier.weight(1f))
                    WelcomeArtwork(Modifier.weight(0.9f).aspectRatio(1f))
                }
            } else {
                WelcomeIntro(onNewChat, compact = true, modifier = Modifier.widthIn(max = 460.dp))
            }
        }
    }
}

@Composable
private fun WelcomeIntro(onNewChat: () -> Unit, compact: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier,
        horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val alignment = if (compact) TextAlign.Center else TextAlign.Start
        if (compact) PrismBadge()
        Text(
            text = stringResource(Res.string.home_subtitle),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium,
            textAlign = alignment,
        )
        Text(
            text = stringResource(Res.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.semantics { heading() },
            textAlign = alignment,
        )
        Text(
            text = stringResource(Res.string.welcome_text),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = alignment,
        )
        PrismPrimaryButton(onClick = onNewChat, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.action_new_chat))
        }
    }
}

@Composable
private fun WelcomeArtwork(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val radius = size.minDimension / 2f
            drawCircle(
                Brush.radialGradient(
                    listOf(colors.primaryContainer, Color.Transparent),
                    radius = radius,
                ),
                radius = radius,
            )
            for (scale in listOf(0.56f, 0.77f, 0.97f)) {
                drawCircle(
                    color = colors.primary.copy(alpha = 0.18f),
                    radius = radius * scale,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            drawCircle(colors.tertiary, radius = 4.dp.toPx(), center = center + Offset(radius * 0.77f, 0f))
        }
        PrismMark(Modifier.fillMaxSize(0.61f))
    }
}
