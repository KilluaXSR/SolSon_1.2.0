package com.solson.experience.fiber.primitives

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.solson.experience.fiber.theme.FiberMotion
import com.solson.experience.fiber.theme.FiberRenderTier
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberRenderTier
import com.solson.experience.fiber.theme.LocalFiberTypography
import kotlin.math.roundToInt

@Composable
fun FiberAnchorButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    destructive: Boolean = false
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val bg = when {
        destructive -> palette.statusDanger
        else -> palette.anchorSurface
    }
    val fg = when {
        destructive -> Color.White
        else -> palette.inkOnAnchor
    }
    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 46.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(shape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = text,
                style = typography.labelControl,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun FiberSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
    leadingIcon: ImageVector? = null
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val contentColor = tint ?: palette.inkPrimary
    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(shape)
            .fiberPlate(cornerRadius = 12.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = text,
                style = typography.labelControl,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun FiberOrbIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    enabled: Boolean = true,
    tint: Color? = null,
    accentRim: Color? = null
) {
    val palette = LocalFiberPalette.current
    val iconColor = tint ?: palette.inkPrimary

    Box(
        modifier = modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .fiberPlate(cornerRadius = size / 2, accentRim = accentRim)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun FiberTitaniumSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    val palette = LocalFiberPalette.current
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = FiberMotion.snapSpring(),
        label = "fiberSwitchThumb"
    )
    val trackColor = if (checked) palette.anchorSurface else palette.m1Inset
    val borderColor = if (checked) palette.anchorSurface else palette.dividerHairline
    val thumbColor = if (checked) palette.inkOnAnchor else palette.inkSecondary

    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(trackColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
fun <T> FiberSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .fiberRecessedWell(cornerRadius = 11.dp)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (isSelected) {
                            Modifier.background(palette.m4ElevatedSheet)
                                .border(1.dp, palette.specularTopEdge, RoundedCornerShape(8.dp))
                        } else {
                            Modifier
                        }
                    )
                    .clickable(role = Role.Tab) { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = typography.labelControl,
                    color = if (isSelected) palette.inkPrimary else palette.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun FiberVernierSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    tickCount: Int = 11
) {
    val palette = LocalFiberPalette.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var widthPx by remember { mutableStateOf(1f) }
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    fun updateFromX(x: Float) {
        val raw = (x / widthPx).coerceIn(0f, 1f)
        val directed = if (isRtl) 1f - raw else raw
        onValueChange(valueRange.start + directed * span)
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(valueRange, isRtl) {
                detectTapGestures { offset -> updateFromX(offset.x) }
            }
            .pointerInput(valueRange, isRtl) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    updateFromX(change.position.x)
                }
            }
    ) {
        val pad = 10.dp.toPx()
        val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
        val centerY = size.height / 2f
        val thumbX = if (isRtl) {
            size.width - pad - fraction * trackW
        } else {
            pad + fraction * trackW
        }

        // Precision scale ticks
        val safeTicks = tickCount.coerceAtLeast(3)
        for (i in 0 until safeTicks) {
            val t = i.toFloat() / (safeTicks - 1)
            val tx = pad + t * trackW
            val tickH = if (i == 0 || i == safeTicks - 1 || i == safeTicks / 2) 7.dp.toPx() else 4.dp.toPx()
            drawLine(
                color = palette.inkTertiary.copy(alpha = 0.55f),
                start = Offset(tx, centerY - tickH - 4.dp.toPx()),
                end = Offset(tx, centerY - 4.dp.toPx()),
                strokeWidth = 1.dp.toPx()
            )
        }

        // Track rail
        drawRoundRect(
            color = palette.m1Inset,
            topLeft = Offset(pad, centerY - 2.dp.toPx()),
            size = Size(trackW, 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )

        // Active segment
        val activeStart = if (isRtl) thumbX else pad
        val activeEnd = if (isRtl) size.width - pad else thumbX
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(palette.dispersionCyan, palette.dispersionPearl)
            ),
            topLeft = Offset(activeStart, centerY - 2.dp.toPx()),
            size = Size((activeEnd - activeStart).coerceAtLeast(0f), 4.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )

        // Machined capstan thumb
        drawCircle(
            color = palette.anchorSurface,
            radius = 8.5.dp.toPx(),
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = palette.inkOnAnchor,
            radius = 2.5.dp.toPx(),
            center = Offset(thumbX, centerY)
        )
    }
}

@Composable
fun FiberGaugeBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    height: Dp = 6.dp
) {
    val palette = LocalFiberPalette.current
    val clamped = fraction.coerceIn(0f, 1f)
    val fillBrush = if (accent != null) {
        SolidColor(accent)
    } else {
        Brush.horizontalGradient(
            colors = listOf(palette.dispersionCyan, palette.dispersionPearl, palette.dispersionAmber)
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(palette.m1Inset)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(RoundedCornerShape(height / 2))
                .background(fillBrush)
        )
    }
}

/**
 * Optical Phase Beam shown during active generation or SHA-256 verification.
 * Automatically freezes to a crisp static sheen in CONSERVATIVE/SUSPENDED render tiers.
 */
@Composable
fun FiberPhaseBeam(
    modifier: Modifier = Modifier,
    height: Dp = 2.5.dp
) {
    val palette = LocalFiberPalette.current
    val renderTier = LocalFiberRenderTier.current
    val animate = renderTier == FiberRenderTier.FULL || renderTier == FiberRenderTier.BALANCED

    val offset = if (animate) {
        val transition = rememberInfiniteTransition(label = "fiberPhaseBeam")
        val value by transition.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = FiberMotion.PHASE_BEAM_PERIOD_MS,
                    easing = LinearEasing
                ),
                repeatMode = RepeatMode.Restart
            ),
            label = "beamPos"
        )
        value
    } else {
        0.5f
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        drawRect(color = palette.dividerHairline)
        val bandWidth = size.width * 0.42f
        val centerX = offset * size.width
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    palette.dispersionCyan,
                    palette.dispersionPearl,
                    palette.dispersionAmber,
                    Color.Transparent
                ),
                startX = centerX - bandWidth / 2f,
                endX = centerX + bandWidth / 2f
            )
        )
    }
}

@Composable
fun FiberRecessedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    var focused by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = typography.captionMicro,
                color = palette.inkSecondary
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fiberRecessedWell(cornerRadius = 11.dp, focused = focused)
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = typography.bodyCompact,
                    color = palette.inkTertiary,
                    maxLines = if (singleLine) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = typography.bodyCompact.copy(color = palette.inkPrimary),
                singleLine = singleLine,
                minLines = minLines,
                maxLines = maxLines,
                cursorBrush = SolidColor(palette.m5FocusRim),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
            )
        }
    }
}

@Composable
fun FiberDialog(
    title: String,
    onDismiss: () -> Unit,
    body: @Composable () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String,
    destructive: Boolean = false
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fiberPlate(cornerRadius = 18.dp, elevated = true)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title,
                style = typography.titlePage,
                color = palette.inkPrimary
            )
            body()
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FiberSecondaryButton(
                    text = dismissText,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(8.dp))
                FiberAnchorButton(
                    text = confirmText,
                    onClick = onConfirm,
                    destructive = destructive
                )
            }
        }
    }
}

fun formatRoundedFloat(value: Float): String = ((value * 100f).roundToInt() / 100f).toString()
