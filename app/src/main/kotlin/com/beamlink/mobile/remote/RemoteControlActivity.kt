package com.beamlink.mobile.remote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.ui.theme.AppleTheme
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import com.beamlink.protocol.model.RemoteControlEvent

/**
 * Dedicated flat Apple-HIG remote controller for Mac:
 * Touchpad (cursor, clicks, drag-lock, scroll), Media keys, and Keyboard.
 * Sends encrypted events directly over BeamLink LAN/relay (no screen share required).
 */
class RemoteControlActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as BeamLinkApplication).appGraph

        setContent {
            BeamLinkTheme {
                RemoteControlContent(
                    onSend = { event -> graph.sendRemoteControl(event) },
                    onClose = { finish() }
                )
            }
        }
    }
}

@Composable
private fun RemoteControlContent(
    onSend: (RemoteControlEvent) -> Unit,
    onClose: () -> Unit
) {
    val c = AppleTheme.colors
    var dragLocked by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    val latestSend by rememberUpdatedState(onSend)
    val latestDragLocked by rememberUpdatedState(dragLocked)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Remote Control",
                color = c.label,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.secondaryFill)
                    .clickable(onClick = onClose)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("Done", color = c.blue, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // Media Controller
        Text(
            text = "MEDIA",
            color = c.secondaryLabel,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(c.card)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RemoteButton("Prev", c.secondaryFill, c.label, Modifier.weight(1f)) {
                    latestSend(RemoteControlEvent(kind = "media", key = "previous"))
                }
                RemoteButton("Play / Pause", c.blue, Color.White, Modifier.weight(1.3f)) {
                    latestSend(RemoteControlEvent(kind = "media", key = "play_pause"))
                }
                RemoteButton("Next", c.secondaryFill, c.label, Modifier.weight(1f)) {
                    latestSend(RemoteControlEvent(kind = "media", key = "next"))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RemoteButton("Vol -", c.secondaryFill, c.label, Modifier.weight(1f)) {
                    latestSend(RemoteControlEvent(kind = "media", key = "volume_down"))
                }
                RemoteButton("Mute", c.secondaryFill, c.label, Modifier.weight(1f)) {
                    latestSend(RemoteControlEvent(kind = "media", key = "mute"))
                }
                RemoteButton("Vol +", c.secondaryFill, c.label, Modifier.weight(1f)) {
                    latestSend(RemoteControlEvent(kind = "media", key = "volume_up"))
                }
            }
        }

        // Touchpad + right-edge scroll strip
        Text(
            text = "TRACKPAD",
            color = c.secondaryLabel,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.card)
                    .border(
                        width = if (dragLocked) 1.5.dp else 0.5.dp,
                        color = if (dragLocked) c.blue else c.separator,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { latestSend(RemoteControlEvent(kind = "left_click")) },
                            onDoubleTap = { latestSend(RemoteControlEvent(kind = "double_click")) },
                            onLongPress = { latestSend(RemoteControlEvent(kind = "right_click_here")) }
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val kind = if (latestDragLocked) "drag_delta" else "cursor_delta"
                            latestSend(
                                RemoteControlEvent(
                                    kind = kind,
                                    dx = (dragAmount.x * 1.45).toDouble(),
                                    dy = (dragAmount.y * 1.45).toDouble()
                                )
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (dragLocked) "Dragging (release Drag to stop)" else "Slide to move • Tap to click\nDouble-tap • Hold for right click",
                    color = c.tertiaryLabel,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }

            // Vertical scroll strip
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.card)
                    .border(0.5.dp, c.separator, RoundedCornerShape(14.dp))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            var lastY = down.position.y
                            var lastTime = down.uptimeMillis
                            val scaler = TravelScaler.forScroll()
                            while (true) {
                                val event = awaitPointerEvent()
                                val active = event.changes.firstOrNull { it.pressed } ?: break
                                val deltaY = active.position.y - lastY
                                lastY = active.position.y
                                val elapsed = active.uptimeMillis - lastTime
                                lastTime = active.uptimeMillis
                                active.consume()
                                val points = scaler.step(0f, deltaY / density, elapsed).second
                                if (points != 0) {
                                    latestSend(
                                        RemoteControlEvent(
                                            kind = "scroll",
                                            dy = TravelScaler.scrollDelta(points)
                                        )
                                    )
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("⇅", color = c.secondaryLabel, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Mouse buttons row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RemoteButton("Left", c.card, c.label, Modifier.weight(1f)) {
                latestSend(RemoteControlEvent(kind = "left_click"))
            }
            RemoteButton(
                label = if (dragLocked) "Dragging" else "Drag",
                bg = if (dragLocked) c.blue else c.card,
                fg = if (dragLocked) Color.White else c.label,
                modifier = Modifier.weight(1f)
            ) {
                dragLocked = !dragLocked
                latestSend(RemoteControlEvent(kind = if (dragLocked) "down_here" else "up_here"))
            }
            RemoteButton("Right", c.card, c.label, Modifier.weight(1f)) {
                latestSend(RemoteControlEvent(kind = "right_click_here"))
            }
        }

        // Keyboard
        Text(
            text = "KEYBOARD",
            color = c.secondaryLabel,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(c.card)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.secondaryFill)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    if (textDraft.isEmpty()) {
                        Text("Type text to send to Mac...", color = c.tertiaryLabel, fontSize = 14.sp)
                    }
                    BasicTextField(
                        value = textDraft,
                        onValueChange = { textDraft = it },
                        singleLine = true,
                        cursorBrush = SolidColor(c.blue),
                        textStyle = TextStyle(color = c.label, fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.blue)
                        .clickable {
                            if (textDraft.isNotEmpty()) {
                                latestSend(RemoteControlEvent(kind = "text", text = textDraft))
                                textDraft = ""
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("Send", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "Esc" to "escape",
                    "Tab" to "tab",
                    "Space" to "space",
                    "⌫" to "backspace",
                    "↵" to "return",
                    "←" to "left",
                    "↑" to "up",
                    "↓" to "down",
                    "→" to "right"
                ).forEach { (label, key) ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.secondaryFill)
                            .clickable { latestSend(RemoteControlEvent(kind = "key", key = key)) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(label, color = c.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.width(2.dp))
            }
        }
    }
}

@Composable
private fun RemoteButton(
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

