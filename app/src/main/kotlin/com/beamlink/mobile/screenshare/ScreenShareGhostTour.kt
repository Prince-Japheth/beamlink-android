package com.beamlink.mobile.screenshare

import android.content.res.Configuration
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Compact Apple-HIG-style onboarding card shown when opening the Mac screen viewer.
 * Adapts to a 2-column grid in landscape so it never fills the full height.
 * Zero gradients, zero glows, zero shadows.
 */
@Composable
fun ScreenShareGhostTour(onDismiss: () -> Unit) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = if (isLandscape) 460.dp else 360.dp)
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF1C1C1E))
                .border(0.5.dp, Color(0xFF3A3A3C), RoundedCornerShape(20.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { }
                )
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Text(
                text = "Control Your Mac",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Touch gestures for navigating your desktop.",
                color = Color(0xFF8E8E93),
                fontSize = 12.sp
            )

            Spacer(Modifier.height(12.dp))

            if (isLandscape) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TourRow(symbol = "1", title = "Tap & Hold", detail = "Click or right-click")
                        TourRow(symbol = "3", title = "Scroll Wheel", detail = "Right-edge strip")
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TourRow(symbol = "2", title = "Zoom & Pan", detail = "Pinch or Pan FAB")
                        TourRow(symbol = "4", title = "Keyboard", detail = "Tap any text field")
                    }
                }
            } else {
                TourRow(symbol = "1", title = "Tap & Hold", detail = "Tap to click, hold for right-click.")
                HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF2C2C2E), modifier = Modifier.padding(vertical = 8.dp))
                TourRow(symbol = "2", title = "Zoom & Pan", detail = "Pinch anytime, or switch the FAB to Pan.")
                HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF2C2C2E), modifier = Modifier.padding(vertical = 8.dp))
                TourRow(symbol = "3", title = "Scroll Wheel", detail = "Slide the right-edge strip to scroll.")
                HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF2C2C2E), modifier = Modifier.padding(vertical = 8.dp))
                TourRow(symbol = "4", title = "Keyboard", detail = "Tap any Mac text field to type.")
            }

            Spacer(Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Color(0xFF0A84FF))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Continue",
                    color = Color.White,
                    fontSize = 15.sp,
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
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(Color(0xFF0A84FF).copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = symbol,
                color = Color(0xFF0A84FF),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = detail,
                color = Color(0xFF8E8E93),
                fontSize = 11.sp,
                lineHeight = 14.sp
            )
        }
    }
}
