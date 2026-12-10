package io.github.louscmh.senrigan.panel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * OCR found no text, or failed, or the screen can't be captured (design/panel.md › Panel states,
 * 3): a centred card on the frozen screen with the reason, Retry (left out when null) and Exit.
 */
@Composable
fun OcrResultCard(title: String, message: String?, onRetry: (() -> Unit)?, onExit: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(270.dp)
            .background(PanelColors.Background.copy(alpha = PanelColors.BackgroundAlpha), RoundedCornerShape(14.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = PanelFonts.ui(15, FontWeight.SemiBold))
        if (message != null) Text(message, style = PanelFonts.ui(12, color = PanelColors.TextMuted).copy(lineHeight = 18.sp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onRetry?.let { WideButton("Retry", Modifier.weight(1f), primary = true, onClick = it) }
            WideButton("Exit", Modifier.weight(1f), onClick = onExit)
        }
    }
}

/**
 * Read with offline OCR (Panel states, 4): a small chip at the top that fades after ~3 s. Only
 * shown when Lens failed or was skipped (not when ML Kit was forced in a debug build).
 */
@Composable
fun OfflineChip(key: Any, modifier: Modifier = Modifier, visibleMillis: Long = 3_000) {
    var visible by remember(key) { mutableStateOf(true) }
    LaunchedEffect(key) {
        delay(visibleMillis)
        visible = false
    }
    AnimatedVisibility(visible, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.background(PanelColors.Background.copy(alpha = 0.92f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PanelIcon(PanelIcons.Offline, PanelColors.TextSecondary, 14)
            Text("Offline OCR · may be less accurate", style = PanelFonts.ui(12, color = PanelColors.TextSecondary))
        }
    }
}
