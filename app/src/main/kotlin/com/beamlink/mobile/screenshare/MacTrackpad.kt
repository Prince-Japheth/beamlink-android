package com.beamlink.mobile.screenshare

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beamlink.mobile.remote.TravelScaler
import com.beamlink.protocol.model.RemoteControlEvent
import kotlin.math.hypot

internal val MacTrackpadSize = DpSize(252.dp, 176.dp)

private const val HOLD_TO_DRAG_MS = 350L
private val Line = Color.White.copy(alpha = 0.18f)

/**
 * A trackpad that floats over the Mac screen. Slide to move the pointer, tap to click, two-finger tap to
 * right-click, two-finger slide to scroll, hold then slide to drag. The grip at the top moves the pad itself.
 */
@Composable
internal fun MacTrackpad(
    onSend: (RemoteControlEvent) -> Unit,
    onMove: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val send by rememberUpdatedState(onSend)
    val move by rememberUpdatedState(onMove)
    val haptics = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)

    Column(
        modifier = modifier
            .size(MacTrackpadSize)
            .clip(shape)
            .background(Color(0xFF1C1C1E).copy(alpha = 0.62f))
            .border(
                width = if (dragging) 1.5.dp else 0.5.dp,
                color = if (dragging) Color(0xFF0A84FF) else Color.White.copy(alpha = 0.28f),
                shape = shape
            )
            // Touches on the pad must not also reach the Mac screen underneath.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, amount ->
                        change.consume()
                        move(amount)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(36.dp, 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.5f))
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(Unit) {
                    val pointer = TravelScaler.forPointer()
                    val scroll = TravelScaler.forScroll()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pointer.reset()
                        scroll.reset()
                        var fingers = 1
                        var moved = false
                        var travel = Offset.Zero
                        var lastTime = down.uptimeMillis
                        try {
                            while (true) {
                                val waitingToDrag = !moved && !dragging && fingers == 1
                                val event = if (waitingToDrag) {
                                    val left = (HOLD_TO_DRAG_MS - (lastTime - down.uptimeMillis)).coerceAtLeast(1)
                                    withTimeoutOrNull(left) { awaitPointerEvent() }
                                } else {
                                    awaitPointerEvent()
                                }
                                if (event == null) {
                                    dragging = true
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    send(RemoteControlEvent(kind = "down_here"))
                                    continue
                                }
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    event.changes.forEach { it.consume() }
                                    break
                                }
                                fingers = maxOf(fingers, pressed.size)
                                val change = pressed.fold(Offset.Zero) { sum, c -> sum + c.positionChange() } /
                                    pressed.size.toFloat()
                                val now = pressed.first().uptimeMillis
                                val elapsed = now - lastTime
                                lastTime = now
                                event.changes.forEach { it.consume() }

                                travel += change
                                if (!moved && !dragging) {
                                    if (hypot(travel.x, travel.y) <= viewConfiguration.touchSlop) continue
                                    moved = true
                                }
                                val dx = change.x / density
                                val dy = change.y / density
                                if (dragging || fingers == 1) {
                                    val (x, y) = pointer.step(dx, dy, elapsed)
                                    if (x != 0 || y != 0) {
                                        val kind = if (dragging) "drag_delta" else "cursor_delta"
                                        send(RemoteControlEvent(kind = kind, dx = x.toDouble(), dy = y.toDouble()))
                                    }
                                } else if (pressed.size >= 2) {
                                    // A finger lifting at the end of a scroll must not nudge the pointer.
                                    val (x, y) = scroll.step(dx, dy, elapsed)
                                    if (x != 0 || y != 0) {
                                        send(
                                            RemoteControlEvent(
                                                kind = "scroll",
                                                dx = TravelScaler.scrollDelta(x),
                                                dy = TravelScaler.scrollDelta(y)
                                            )
                                        )
                                    }
                                }
                            }
                            if (!moved && !dragging) {
                                send(RemoteControlEvent(kind = if (fingers >= 2) "right_click_here" else "left_click"))
                            }
                        } finally {
                            // Also runs if the pad disappears mid-drag, so the Mac's button never stays held down.
                            if (dragging) {
                                dragging = false
                                send(RemoteControlEvent(kind = "up_here"))
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (dragging) "Dragging" else "Tap to click • Two fingers to scroll\nHold, then slide to drag",
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                textAlign = TextAlign.Center
            )
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Line))
        Row(Modifier.fillMaxWidth().height(38.dp)) {
            ClickButton("Left", Modifier.weight(1f)) { send(RemoteControlEvent(kind = "left_click")) }
            Box(Modifier.width(0.5.dp).fillMaxHeight().background(Line))
            ClickButton("Right", Modifier.weight(1f)) { send(RemoteControlEvent(kind = "right_click_here")) }
        }
    }
}

@Composable
private fun ClickButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    val click by rememberUpdatedState(onClick)
    var held by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxHeight()
            .background(if (held) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        held = true
                        tryAwaitRelease()
                        held = false
                    },
                    onTap = { click() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
