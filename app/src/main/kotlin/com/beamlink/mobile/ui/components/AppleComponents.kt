package com.beamlink.mobile.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beamlink.mobile.ui.theme.AppleTheme
import kotlin.math.roundToInt

@Composable
fun AppleLargeTitleHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    val c = AppleTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            color = c.label,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        )
        trailing?.invoke()
    }
}

@Composable
fun AppleSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = AppleTheme.colors.secondaryLabel,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.4.sp,
        modifier = modifier.padding(start = 32.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)
    )
}

@Composable
fun AppleSectionFooter(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = AppleTheme.colors.secondaryLabel,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        modifier = modifier.padding(start = 32.dp, end = 24.dp, top = 6.dp, bottom = 2.dp)
    )
}

private val CardShape12 = RoundedCornerShape(12.dp)
private val BadgeShape7 = RoundedCornerShape(7.dp)
private val DockOuterShape = RoundedCornerShape(30.dp)
private val DockSlotShape = RoundedCornerShape(26.dp)

@Composable
fun AppleGroupedSection(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .background(AppleTheme.colors.card, CardShape12),
        content = content
    )
}

@Composable
fun AppleListDivider(startIndent: Dp = 16.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 0.5.dp,
        color = AppleTheme.colors.separator
    )
}

@Composable
fun AppleIconBadge(
    @DrawableRes iconRes: Int,
    backgroundColor: Color,
    iconTint: Color = Color.White,
    size: Dp = 29.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .background(backgroundColor, BadgeShape7),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(size * 0.6f)
        )
    }
}

@Composable
fun AppleListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    titleColor: Color = AppleTheme.colors.label,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val c = AppleTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = c.secondaryLabel,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun AppleChevron(color: Color = AppleTheme.colors.tertiaryLabel) {
    Canvas(modifier = Modifier.size(width = 7.dp, height = 12.dp)) {
        val strokeWidth = 1.8.dp.toPx()
        drawLine(
            color = color,
            start = Offset(1.dp.toPx(), 1.dp.toPx()),
            end = Offset(size.width - 1.dp.toPx(), size.height / 2f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width - 1.dp.toPx(), size.height / 2f),
            end = Offset(1.dp.toPx(), size.height - 1.dp.toPx()),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun AppleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppleTheme.colors
    val trackColor by animateColorAsState(
        targetValue = if (checked) c.green else c.switchOff,
        animationSpec = tween(durationMillis = 160),
        label = "switchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = tween(durationMillis = 160),
        label = "switchThumb"
    )
    Box(
        modifier = modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(27.dp)
                .clip(CircleShape)
                .background(c.thumb)
        )
    }
}

@Composable
fun ApplePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes iconRes: Int? = null,
    containerColor: Color = AppleTheme.colors.blue,
    contentColor: Color = Color.White,
    enabled: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) containerColor else containerColor.copy(alpha = 0.4f))
            .let { if (enabled) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            color = contentColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun AppleTextFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isPassword: Boolean = false
) {
    val c = AppleTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = c.label,
            fontSize = 15.sp,
            modifier = Modifier.width(86.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = c.tertiaryLabel,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                cursorBrush = SolidColor(c.blue),
                visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = TextStyle(color = c.label, fontSize = 15.sp),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

data class AppleTabItem(
    val label: String,
    @DrawableRes val iconRes: Int
)

/**
 * Floating Liquid Glass navigation dock (iOS 26-inspired translucent capsule with spring-animated
 * active lens). Uses zero Bitmaps, zero AndroidViews, and zero allocations per frame for maximum
 * performance and zero memory leaks, falling back seamlessly to frosted glassmorphism on API < 31.
 */
@Composable
fun AppleTabBar(
    items: List<AppleTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppleTheme.colors
    val isDark = isSystemInDarkTheme()
    val useLiquidGlass = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    // Crisp translucent surface (pure flat solid alpha — no gradients, no glows, no heavy shadows)
    val dockFill = when {
        useLiquidGlass && isDark -> Color(0xFF1E1E22).copy(alpha = 0.78f)
        useLiquidGlass -> Color(0xFFFFFFFF).copy(alpha = 0.78f)
        isDark -> Color(0xFF1C1C1E).copy(alpha = 0.90f)
        else -> Color(0xFFF7F7F9).copy(alpha = 0.92f)
    }
    val rimColor = when {
        isDark -> Color.White.copy(alpha = if (useLiquidGlass) 0.22f else 0.14f)
        else -> Color.White.copy(alpha = if (useLiquidGlass) 0.85f else 0.65f)
    }
    val outerHairline = if (isDark) Color.Black.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.08f)
    val activeLensFill = when {
        useLiquidGlass && isDark -> Color.White.copy(alpha = 0.14f)
        useLiquidGlass -> Color(0xFF007AFF).copy(alpha = 0.12f)
        isDark -> Color.White.copy(alpha = 0.12f)
        else -> Color(0xFF007AFF).copy(alpha = 0.10f)
    }
    val activeLensBorder = when {
        isDark -> Color.White.copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.72f)
    }

    val density = LocalDensity.current
    var innerWidthPx by remember { mutableFloatStateOf(0f) }
    val count = items.size.coerceAtLeast(1)
    val slotWidthPx = if (innerWidthPx > 0f) innerWidthPx / count else 0f
    val slotWidthDp = with(density) { slotWidthPx.toDp() }
    val lensXPx by animateDpAsState(
        targetValue = slotWidthDp * selectedIndex,
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "dockLensX"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(292.dp)
                .height(60.dp)
                .background(dockFill, DockOuterShape)
                .border(1.dp, rimColor, DockOuterShape)
                .border(0.5.dp, outerHairline, DockOuterShape)
                .padding(4.dp)
                .onSizeChanged { innerWidthPx = it.width.toFloat() }
        ) {
            if (slotWidthDp > 0.dp) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(lensXPx.roundToPx(), 0) }
                        .width(slotWidthDp)
                        .fillMaxHeight()
                        .background(activeLensFill, DockSlotShape)
                        .border(0.75.dp, activeLensBorder, DockSlotShape)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, item ->
                    val selected = index == selectedIndex
                    val tint by animateColorAsState(
                        targetValue = if (selected) c.blue else c.secondaryLabel,
                        animationSpec = tween(durationMillis = 160),
                        label = "dockItemTint"
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(index) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                    ) {
                        Icon(
                            painter = painterResource(item.iconRes),
                            contentDescription = item.label,
                            tint = tint,
                            modifier = Modifier.size(21.dp)
                        )
                        Text(
                            text = item.label,
                            color = tint,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

