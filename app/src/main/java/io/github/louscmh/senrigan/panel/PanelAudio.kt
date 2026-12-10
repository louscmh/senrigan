package io.github.louscmh.senrigan.panel

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.layout
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.louscmh.senrigan.core.present.EntryView

/** Where a word's audio stands in this capture (unknown = not asked yet: absent). */
enum class AudioState {
    /** Fetching. */
    LOADING,

    /** A clip is in the session cache. */
    READY,

    /** Playing now. */
    PLAYING,

    /** The source has no clip for this word (definitive). */
    NONE,

    /** Couldn't fetch (offline, timeout): tapping again retries. */
    FAILED,
}

/** The panel's word-audio hooks (milestone 3): the entry's state and the speaker's tap. */
class PanelAudio(
    val state: (EntryView) -> AudioState? = { null },
    val onPlay: (EntryView) -> Unit = {},
)

/** What the speaker looks like and says for [state]: shared by the button and the chip. */
private class SpeakerLook(val description: String, val color: androidx.compose.ui.graphics.Color, val alpha: Float, val enabled: Boolean, val none: Boolean)

@Composable
private fun speakerLook(state: AudioState?, idle: androidx.compose.ui.graphics.Color): SpeakerLook {
    val none = state == AudioState.NONE
    val pulse = if (state == AudioState.LOADING) {
        val t = rememberInfiniteTransition(label = "audio")
        val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "pulse")
        a
    } else 1f
    val description = when (state) {
        AudioState.LOADING -> "Loading word audio"
        AudioState.PLAYING -> "Stop word audio"
        AudioState.NONE -> "No word audio"
        AudioState.FAILED -> "Word audio failed, tap to retry"
        else -> "Play word audio"
    }
    val color = when (state) {
        AudioState.PLAYING -> PanelColors.Link
        AudioState.NONE -> PanelColors.TextMuted
        else -> idle
    }
    return SpeakerLook(description, color, if (none) 0.5f else pulse, enabled = !none && state != AudioState.LOADING, none = none)
}

/**
 * The word-audio speaker as a bare 36 dp icon (review page): tap to play (or stop). Pulses while
 * the clip loads, highlights while it plays, and is crossed out and dimmed when the source has no
 * clip.
 */
@Composable
fun SpeakerButton(state: AudioState?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = speakerLook(state, PanelColors.Reading)
    Box(
        modifier.size(36.dp).clip(CircleShape)
            .clickable(enabled = look.enabled, role = Role.Button, onClickLabel = look.description, onClick = onClick)
            .semantics { contentDescription = look.description },
        contentAlignment = Alignment.Center,
    ) {
        PanelIcon(if (look.none) PanelIcons.SpeakerOff else PanelIcons.Speaker, look.color, 18, Modifier.alpha(look.alpha))
    }
}

/**
 * The speaker as a chip at the start of the panel's tag row: the size and look of a tag chip,
 * icon only, with the same states as [SpeakerButton].
 *
 * The chip is small, but the area that takes the tap is about 44 dp. That area is a second box
 * laid out larger than the chip and centred on it: `layout` lets a modifier measure its content
 * at one size and report another to its parent, so the row is spaced by the chip's size while
 * touches around it still land here (Compose delivers touches outside a parent's bounds unless
 * the parent clips).
 */
@Composable
fun SpeakerChip(state: AudioState?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = speakerLook(state, PanelColors.Text)
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize()
                .layout { measurable, constraints ->
                    val touch = SPEAKER_CHIP_TOUCH.roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(maxOf(touch, constraints.maxWidth), maxOf(touch, constraints.maxHeight)))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place((constraints.maxWidth - placeable.width) / 2, (constraints.maxHeight - placeable.height) / 2)
                    }
                }
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = look.enabled, role = Role.Button, onClickLabel = look.description, onClick = onClick)
                .semantics { contentDescription = look.description },
        )
        Box(
            Modifier.background(PanelColors.Tag, RoundedCornerShape(5.dp)).padding(horizontal = 9.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            // An empty text in the tag chips' style gives this chip exactly their height.
            Text("", style = PanelFonts.ui(11, FontWeight.SemiBold))
            PanelIcon(if (look.none) PanelIcons.SpeakerOff else PanelIcons.Speaker, look.color, 14, Modifier.alpha(look.alpha))
        }
    }
}

private val SPEAKER_CHIP_TOUCH = 44.dp
