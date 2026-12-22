package com.solson.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solson.core.localization.R

@Composable
fun MetallicCard(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalSolSonPalette.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(palette.brushedCardBrush)
            .border(BorderStroke(1.dp, palette.hairlineBorder), shape)
            .padding(16.dp),
        content = content
    )
}

@Composable
fun SolSonTopBar(
    title: String,
    isRootScreen: Boolean,
    onMenuOrBackClick: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalSolSonPalette.current
    Surface(
        color = palette.platePrimary,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(width = 0.5.dp, color = palette.hairlineBorder)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onMenuOrBackClick) {
                Icon(
                    imageVector = if (isRootScreen) SolSonIcons.Menu else SolSonIcons.Back,
                    contentDescription = stringResource(
                        if (isRootScreen) R.string.nav_open_menu else R.string.nav_back
                    ),
                    tint = palette.inkPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            actions()
        }
    }
}

@Composable
fun SolSonEmblem(modifier: Modifier = Modifier) {
    val palette = LocalSolSonPalette.current
    val ringColor = palette.chromeHighlight
    val coreColor = palette.inkPrimary
    val accent = palette.hairlineBorder
    Canvas(modifier = modifier.size(64.dp)) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(ringColor.copy(alpha = 0.25f), Color.Transparent),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
        drawCircle(
            color = accent,
            radius = radius - 3f,
            center = center,
            style = Stroke(width = 2f)
        )
        drawCircle(
            color = ringColor,
            radius = radius * 0.62f,
            center = center,
            style = Stroke(width = 2.5f)
        )
        drawCircle(
            color = coreColor,
            radius = radius * 0.22f,
            center = center
        )
    }
}
