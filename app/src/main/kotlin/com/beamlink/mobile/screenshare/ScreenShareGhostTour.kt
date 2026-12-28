package com.beamlink.mobile.screenshare

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Flat Apple-HIG-style gesture guide shown each time the user opens the Mac screen viewer.
 */
@Composable
fun ScreenShareGhostTour(onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1C1C1E))
                .border(0.5.dp, Color(0xFF38383A), RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { }
                )
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Operate Your Mac",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Quick gestures for controlling the shared desktop",
                    color = Color(0xFF8E8E93),
                    fontSize = 12.sp
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TourRow(badge = "1", badgeColor = Color(0xFF0A84FF), title = "Tap", detail = "Left-click • auto-opens keyboard on text inputs")
                TourRow(badge = "2", badgeColor = Color(0xFF5E5CE6), title = "Press & Hold", detail = "Right-click to open context menus")
                TourRow(badge = "3", badgeColor = Color(0xFF30D158), title = "Zoom & Pan", detail = "Pinch anytime, or tap Fill / Pan mode to drag")
                TourRow(badge = "4", badgeColor = Color(0xFF64D2FF), title = "Portrait / Landscape", detail = "Tap Portrait/Landscape pill to rotate freely")
                TourRow(badge = "5", badgeColor = Color(0xFFFF9F0A), title = "Keys Button", detail = "Type text & press Esc, Tab, Space, ⌫, ↵")
            }

            Text(
                text = "Allow Accessibility on your Mac when prompted to enable input control.",
                color = Color(0xFF8E8E93),
                fontSize = 11.sp
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF0A84FF))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Got It",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun TourRow(badge: String, badgeColor: Color, title: String, detail: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(badgeColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = badge,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(text = title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(text = detail, color = Color(0xFFAEAEB2), fontSize = 12.sp)
        }
    }
}

