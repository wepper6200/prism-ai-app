package ai.prism.ui.components

import ai.prism.resources.Res
import ai.prism.resources.nav_chats
import ai.prism.resources.nav_models
import ai.prism.resources.nav_settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource

@Composable
fun AppNavigation(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val labels = listOf(Res.string.nav_chats, Res.string.nav_models, Res.string.nav_settings)
    val icons = listOf(Icons.Outlined.ChatBubbleOutline, Icons.Outlined.Memory, Icons.Outlined.Settings)
    val tags = listOf("nav_chats", "nav_models", "nav_settings")
    val colors = MaterialTheme.colorScheme
    PrismPanel(modifier.padding(horizontal = 12.dp, vertical = 8.dp), MaterialTheme.shapes.large) {
        Row(Modifier.fillMaxWidth().padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            labels.forEachIndexed { index, label ->
                val active = selected == index
                val ink = if (active) colors.primary else colors.onSurfaceVariant
                Column(
                    Modifier.weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .testTag(tags[index])
                        .selectable(selected = active, onClick = { onSelect(index) }, role = Role.Tab)
                        .heightIn(min = 60.dp)
                        .padding(vertical = 7.dp, horizontal = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Box(
                        Modifier.size(width = 48.dp, height = 28.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(if (active) colors.primaryContainer else colors.surfaceContainerLow),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icons[index], contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                    }
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = ink, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
