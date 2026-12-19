package app.cs2lineups.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.cs2lineups.LineupRepository
import app.cs2lineups.core.InstructionCard
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupCards
import app.cs2lineups.core.LineupSteps

/** The optional cards layout: "Location instruction", "Where to aim", "Throw instructions", stacked. */
@Composable
internal fun InstructionCards(
    l: Lineup,
    repo: LineupRepository,
    onCopied: (String) -> Unit,
    onOpenImage: ((ImageBitmap, String) -> Unit)? = null,
) {
    val image = remember(l.image) { l.image?.let(repo::loadImage) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        for (card in LineupCards.of(l, repo.map.radar)) {
            CardPanel(card.kind.title) {
                when (card.kind) {
                    InstructionCard.Kind.LOCATION -> {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SpotRadar(l, repo) }
                        ScreenshotPlaceholder()
                    }
                    InstructionCard.Kind.AIM -> image?.let { img ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Image(
                                img,
                                contentDescription = "Aim point, tap to zoom fullscreen",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable(enabled = onOpenImage != null, onClickLabel = "Open aim screenshot fullscreen") {
                                        onOpenImage?.invoke(img, l.title)
                                    },
                            )
                            if (onOpenImage != null) {
                                Text("Tap image to zoom", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } ?: ScreenshotPlaceholder()
                    InstructionCard.Kind.THROW -> ScreenshotPlaceholder()
                }
                CardText(card.headline, card.lines)
            }
        }
        PracticeDetails(l, onCopied)
    }
}

/** Practice-only coordinates and source notes, kept out of the playing instructions. */
@Composable
internal fun PracticeDetails(l: Lineup, onCopied: (String) -> Unit) {
    val command = LineupSteps.setposCommand(l)
    val notes = LineupSteps.practiceNotes(l)
    if (command == null && notes == null) return
    var expanded by remember(l.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Hide practice details" else "Practice details")
        }
        if (expanded) {
            notes?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            command?.let { cmd ->
                Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { clipboard.setText(AnnotatedString(cmd)); onCopied("Command copied") }) {
                    Text("Copy practice command")
                }
            }
        }
    }
}

/** Holds the place of a step's screenshot until one is recorded. */
@Composable
internal fun ScreenshotPlaceholder() {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        Text("Screenshot not added yet", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One titled panel of the cards layout: the title centred above a rounded box. */
@Composable
internal fun CardPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
internal fun CardText(headline: String, lines: List<String>) {
    Text(headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    for (line in lines) {
        Text(line, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Small inline switch so players can flip layouts right where they read the instructions. */
@Composable
internal fun CardLayoutSwitch(repo: LineupRepository) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { repo.changeCardLayout(!repo.cardLayout) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Card view", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
        )
        Switch(checked = repo.cardLayout, onCheckedChange = null)
    }
}
