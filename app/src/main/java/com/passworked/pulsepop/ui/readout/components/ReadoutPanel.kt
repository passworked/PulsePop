package com.passworked.pulsepop.ui.readout.components

import com.passworked.pulsepop.ui.readout.ReadoutUiState

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text

private val panel = Color(0xF20C1728) // design-style: fixed-figma-color readout preview R1 panel
private val edge = Color(0xFF546379) // design-style: fixed-figma-color readout preview R1 edge
private val rule = Color(0xFF45556B) // design-style: fixed-figma-color readout preview R1 rule
private val label = Color(0xFFE6EEFB) // design-style: fixed-figma-color readout preview R1 label
private val muted = Color(0xFFB2C4DB) // design-style: fixed-figma-color readout preview R1 muted
private val lime = Color(0xFFC4FF53) // design-style: fixed-figma-color readout preview R1 lime
private val ember = Color(0xFFFF9A6B) // design-style: fixed-figma-color readout preview R1 ember
private val outline = RoundedCornerShape(26.dp)

@Composable
internal fun ReadoutPanel(state: ReadoutUiState) {
    val type = PicoTheme.typography
    Column(
        modifier = Modifier.width(508.dp)
            .clip(outline)
            .background(panel)
            .border(1.dp, edge, outline)
            .padding(start = 24.dp, top = 17.dp, end = 24.dp, bottom = 19.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clearAndSetSemantics {
                contentDescription = state.description
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("击破", style = type.titleLarge, color = label)
            Spacer(Modifier.width(10.dp))
            Text(
                state.scoreText,
                modifier = Modifier.widthIn(min = 66.dp),
                style = type.displayMedium,
                color = lime
            )
            Spacer(Modifier.padding(horizontal = 18.dp).size(1.dp, 22.dp).background(rule))
            Text("连击", style = type.titleLarge, color = label)
            Spacer(Modifier.width(10.dp))
            Text(state.streakText, style = type.displaySmall, color = if (state.round.hasCombo) ember else muted)
            Spacer(Modifier.weight(1f))
            if (state.round.practice) {
                Text("练习", style = type.headlineMedium, color = ember)
                Spacer(Modifier.width(14.dp))
            }
            Spacer(Modifier.size(9.dp).background(if (state.gaze) lime else muted, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(state.mode, style = type.titleLarge, color = label)
        }
        Text(
            state.hint, modifier = Modifier.fillMaxWidth(), style = type.titleLarge,
            textAlign = TextAlign.Center, color = Color.White
        )
    }
}
