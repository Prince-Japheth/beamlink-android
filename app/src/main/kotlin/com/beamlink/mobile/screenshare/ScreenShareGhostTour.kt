package com.beamlink.mobile.screenshare

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
 * Refined Apple-HIG-style onboarding sheet shown when opening the Mac screen viewer.
 * Zero gradients, zero glows, zero shadows.
 */
@Composable
fun ScreenShareGhostTour(onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 390.dp)
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF1C1C1E))
                .border(0.5.dp, Color(0xFF3A3A3C), RoundedCornerShape(24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { }
                )
                .padding(horizontal = 24.dp, vertical = 22.dp)
        ) {
            Text(
                text = "Control Your Mac",
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Use touch gestures to navigate your desktop.",
                color = Color(0xFF8E8E93),
                fontSize = 13.sp,
                lineHeight = 18.sp
            )

            Spacer(Modifier.height(18.dp))

            TourRow(symbol = "1", title = "Tap & Hold", detail = "Tap to click, press and hold for right-click.")
            HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF2C2C2E), modifier = Modifier.padding(vertical = 10.dp))
            TourRow(symbol = "2", title = "Zoom & Pan", detail = "Pinch anytime, or switch the floating button to Pan.")
            HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF2C2C2E), modifier = Modifier.padding(vertical = 10.dp))
            TourRow(symbol = "3", title = "Scroll Wheel", detail = "Slide the vertical strip on the right edge to scroll.")
            HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF2C2C2E), modifier = Modifier.padding(vertical = 10.dp))
            TourRow(symbol = "4", title = "Keyboard", detail = "Tap any Mac text field to open your keyboard.")

            Spacer(Modifier.height(22.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color(0xFF0A84FF))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Continue",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun TourRow(symbol: String, title: String, detail: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0xFF0A84FF).copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = symbol,
                color = Color(0xFF0A84FF),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = detail,
                color = Color(0xFF8E8E93),
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}
