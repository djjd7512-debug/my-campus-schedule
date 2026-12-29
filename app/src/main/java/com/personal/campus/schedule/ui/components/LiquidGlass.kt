package com.personal.campus.schedule.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig

enum class GlassSurfaceStyle {
    CARD,
    ELEVATED,
    CHIP,
    NAV_CAPSULE,
    TINTED_ACCENT,
    ERROR_SOFT
}

/**
 * Ambient luminous mesh canvas placed behind all screens so translucent glass controls
 * exhibit genuine depth and soft color refraction without running continuous animations.
 */
@Composable
fun LiquidGlassBackdrop(modifier: Modifier = Modifier) {
    val colors = LocalLiquidGlassColors.current
    val config = LocalLiquidGlassConfig.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.canvasTop, colors.canvasMid, colors.canvasBottom)
                )
            )
    ) {
        val orbModifier = if (config.liveBlurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier
                .fillMaxSize()
                .blur(42.dp)
        } else {
            Modifier.fillMaxSize()
        }

        Canvas(modifier = orbModifier) {
            val w = size.width
            val h = size.height
            // Top-left glacial azure ambient light pool
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.orbPrimary, Color.Transparent),
                    center = Offset(w * 0.14f, h * 0.08f),
                    radius = w * 0.72f
                ),
                center = Offset(w * 0.14f, h * 0.08f),
                radius = w * 0.72f
            )
            // Mid-right aurora teal ambient pool
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.orbSecondary, Color.Transparent),
                    center = Offset(w * 0.90f, h * 0.38f),
                    radius = w * 0.66f
                ),
                center = Offset(w * 0.90f, h * 0.38f),
                radius = w * 0.66f
            )
            // Bottom-left soft iris/lavender refraction pool (illuminates floating nav bar)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.orbTertiary, Color.Transparent),
                    center = Offset(w * 0.28f, h * 0.90f),
                    radius = w * 0.75f
                ),
                center = Offset(w * 0.28f, h * 0.90f),
                radius = w * 0.75f
            )
        }
    }
}

/**
 * Records a content layer into [backdropLayer] when real-time hardware blur is enabled,
 * allowing sibling floating glass surfaces (navigation bar, top capsules) to blur live content underneath.
 */
fun Modifier.captureGlassBackdrop(
    backdropLayer: GraphicsLayer?,
    enabled: Boolean
): Modifier {
    if (!enabled || backdropLayer == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return this
    }
    return this.drawWithContent {
        backdropLayer.record {
            this@drawWithContent.drawContent()
        }
        drawLayer(backdropLayer)
    }
}

/**
 * Core Liquid Glass container combining:
 * 1. Optional live hardware-blurred backdrop slice (Android 12+ when [backdropLayer] is provided)
 * 2. Multi-stop translucent frosted fill
 * 3. Subtle optical refraction & top specular sheen
 * 4. Directional luminous rim border (top-left bright specular -> bottom-right cool edge)
 * 5. Soft tinted ambient elevation shadow
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    style: GlassSurfaceStyle = GlassSurfaceStyle.CARD,
    elevation: Dp = 8.dp,
    borderWidth: Dp = 0.9.dp,
    backdropLayer: GraphicsLayer? = null,
    blurRadius: Dp = 18.dp,
    customTint: Color? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val colors = LocalLiquidGlassColors.current
    val config = LocalLiquidGlassConfig.current
    val density = LocalDensity.current

    val useLiveBlur = config.liveBlurEnabled &&
        backdropLayer != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        blurRadius > 0.dp

    val (fillTop, fillBottom) = when {
        customTint != null -> {
            if (colors.isDark) {
                customTint.copy(alpha = 0.42f) to customTint.copy(alpha = 0.28f)
            } else {
                customTint.copy(alpha = 0.82f) to customTint.copy(alpha = 0.66f)
            }
        }
        style == GlassSurfaceStyle.ELEVATED -> colors.elevatedFillTop to colors.elevatedFillBottom
        style == GlassSurfaceStyle.CHIP -> colors.chipFillTop to colors.chipFillBottom
        style == GlassSurfaceStyle.NAV_CAPSULE -> {
            // Slightly more translucent when live backdrop blur is active so blurred colors shine through
            if (useLiveBlur) {
                colors.navPillFillTop.copy(alpha = if (colors.isDark) 0.62f else 0.72f) to
                    colors.navPillFillBottom.copy(alpha = if (colors.isDark) 0.48f else 0.56f)
            } else {
                colors.navPillFillTop to colors.navPillFillBottom
            }
        }
        style == GlassSurfaceStyle.TINTED_ACCENT -> {
            if (colors.isDark) {
                colors.accent.copy(alpha = 0.28f) to colors.accentSecondary.copy(alpha = 0.16f)
            } else {
                colors.accent.copy(alpha = 0.16f) to colors.accentSecondary.copy(alpha = 0.09f)
            }
        }
        style == GlassSurfaceStyle.ERROR_SOFT -> {
            colors.errorSoft to colors.errorSoft.copy(alpha = colors.errorSoft.alpha * 0.7f)
        }
        else -> colors.cardFillTop to colors.cardFillBottom
    }

    val borderBrush = remember(colors, style) {
        if (style == GlassSurfaceStyle.TINTED_ACCENT) {
            Brush.linearGradient(
                colors = listOf(
                    colors.borderTopLeft,
                    colors.accent.copy(alpha = if (colors.isDark) 0.45f else 0.32f),
                    colors.borderBottomRight
                )
            )
        } else if (style == GlassSurfaceStyle.ERROR_SOFT) {
            Brush.linearGradient(
                colors = listOf(
                    colors.error.copy(alpha = 0.45f),
                    colors.error.copy(alpha = 0.22f)
                )
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    colors.borderTopLeft,
                    colors.borderMiddle,
                    colors.borderBottomRight
                )
            )
        }
    }

    var posInRoot by remember { mutableStateOf(Offset.Zero) }
    val blurPx = with(density) { blurRadius.toPx() }

    val baseModifier = modifier
        .then(
            if (elevation > 0.dp) {
                Modifier.shadow(
                    elevation = elevation,
                    shape = shape,
                    ambientColor = colors.shadowColor,
                    spotColor = colors.shadowColor,
                    clip = false
                )
            } else {
                Modifier
            }
        )
        .clip(shape)
        .then(
            if (useLiveBlur) {
                Modifier.onGloballyPositioned { coords ->
                    posInRoot = coords.positionInRoot()
                }
            } else {
                Modifier
            }
        )

    Box(modifier = baseModifier) {
        // Layer 1: Live blurred backdrop slice (API 31+ sibling graphicsLayer capture)
        val liveBackdrop = if (useLiveBlur) backdropLayer else null
        if (liveBackdrop != null) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        clip = true
                        renderEffect = BlurEffect(
                            radiusX = blurPx,
                            radiusY = blurPx,
                            edgeTreatment = TileMode.Clamp
                        )
                    }
            ) {
                if (liveBackdrop.size.width > 0 && liveBackdrop.size.height > 0) {
                    translate(left = -posInRoot.x, top = -posInRoot.y) {
                        drawLayer(liveBackdrop)
                    }
                }
            }
        }

        // Layer 2: Multi-stop frosted tint + top specular sheen + subtle diagonal refraction
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val fillBrush = Brush.linearGradient(
                        colors = listOf(fillTop, fillBottom),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.65f, size.height)
                    )
                    val topSpecularBrush = Brush.verticalGradient(
                        colors = listOf(colors.topSheen, Color.Transparent),
                        startY = 0f,
                        endY = (size.height * 0.36f).coerceAtLeast(18f)
                    )
                    val diagonalRefraction = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            colors.refractionGlow,
                            Color.Transparent
                        ),
                        start = Offset(0f, size.height * 0.8f),
                        end = Offset(size.width, size.height * 0.1f)
                    )
                    onDrawBehind {
                        drawRect(brush = fillBrush)
                        drawRect(brush = diagonalRefraction)
                        drawRect(brush = topSpecularBrush)
                    }
                }
                .border(width = borderWidth, brush = borderBrush, shape = shape)
        )

        // Layer 3: Interactive foreground content
        Box(
            modifier = Modifier
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClick = onClick)
                    } else {
                        Modifier
                    }
                )
                .padding(contentPadding),
            content = content
        )
    }
}

/**
 * Floating capsule pill button — primary filled luminous glass or secondary frosted glass.
 */
@Composable
fun LiquidGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = true,
    destructive: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 44.dp
) {
    val colors = LocalLiquidGlassColors.current
    val shape = CircleShape

    val bgBrush = when {
        !enabled -> Brush.linearGradient(
            listOf(colors.textTertiary.copy(alpha = 0.25f), colors.textTertiary.copy(alpha = 0.18f))
        )
        destructive && primary -> Brush.linearGradient(
            listOf(colors.error, colors.error.copy(alpha = 0.84f))
        )
        destructive -> Brush.linearGradient(
            listOf(colors.errorSoft, colors.errorSoft.copy(alpha = 0.12f))
        )
        primary -> Brush.linearGradient(
            listOf(colors.accentFillStart, colors.accentFillEnd)
        )
        else -> Brush.linearGradient(
            listOf(colors.chipFillTop, colors.chipFillBottom)
        )
    }

    val contentColor = when {
        !enabled -> colors.textTertiary
        destructive && primary -> Color.White
        destructive -> colors.error
        primary -> Color.White
        else -> colors.textPrimary
    }

    val borderBrush = if (primary && enabled) {
        Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.15f))
        )
    } else if (destructive) {
        Brush.linearGradient(
            listOf(colors.error.copy(alpha = 0.45f), colors.error.copy(alpha = 0.18f))
        )
    } else {
        Brush.linearGradient(
            listOf(colors.borderTopLeft, colors.borderBottomRight)
        )
    }

    Box(
        modifier = modifier
            .height(height)
            .then(
                if (primary && enabled) {
                    Modifier.shadow(
                        elevation = 8.dp,
                        shape = shape,
                        ambientColor = (if (destructive) colors.error else colors.accent).copy(alpha = 0.32f),
                        spotColor = (if (destructive) colors.error else colors.accent).copy(alpha = 0.32f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(bgBrush)
            .drawBehind {
                if (primary && enabled) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.White.copy(alpha = 0.24f), Color.Transparent),
                            endY = size.height * 0.5f
                        )
                    )
                }
            }
            .border(0.9.dp, borderBrush, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Compact circular frosted icon button used inside floating toolbars & detail headers.
 */
@Composable
fun LiquidGlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 38.dp,
    iconSize: Dp = 19.dp,
    tint: Color? = null
) {
    val colors = LocalLiquidGlassColors.current
    val resolvedTint = when {
        !enabled -> colors.textTertiary.copy(alpha = 0.5f)
        tint != null -> tint
        else -> colors.textPrimary
    }
    LiquidGlassSurface(
        modifier = modifier.size(size),
        shape = CircleShape,
        style = GlassSurfaceStyle.ELEVATED,
        elevation = 4.dp,
        onClick = if (enabled) onClick else null
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = resolvedTint,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

/**
 * Small frosted glass capsule pill for badges, tags, and quick chips.
 */
@Composable
fun LiquidGlassChip(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tint: Color? = null,
    leadingIcon: ImageVector? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalLiquidGlassColors.current
    val accentColor = tint ?: colors.accent
    val bgColor = when {
        selected -> accentColor.copy(alpha = if (colors.isDark) 0.34f else 0.16f)
        else -> if (colors.isDark) colors.chipFillTop else colors.chipFillTop
    }
    val textColor = when {
        selected -> if (colors.isDark) Color.White else accentColor
        else -> colors.textSecondary
    }
    val borderColor = if (selected) {
        accentColor.copy(alpha = if (colors.isDark) 0.65f else 0.45f)
    } else {
        colors.borderMiddle
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bgColor)
            .border(0.8.dp, borderColor, CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(14.dp)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact status pill badge (e.g., "本周", "进行中", "Excel 导入").
 */
@Composable
fun LiquidGlassBadge(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    filled: Boolean = false
) {
    val colors = LocalLiquidGlassColors.current
    val baseTint = tint ?: colors.accent
    val bg = if (filled) {
        if (tint == null || tint == colors.accent) colors.accentFillStart
        else if (tint == colors.accentSecondary) colors.accentFillEnd
        else baseTint
    } else {
        baseTint.copy(alpha = if (colors.isDark) 0.25f else 0.14f)
    }
    val fg = if (filled) {
        Color.White
    } else {
        if (colors.isDark) baseTint else baseTint
    }

    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(
                width = 0.6.dp,
                color = if (filled) Color.White.copy(alpha = 0.3f) else baseTint.copy(alpha = 0.28f),
                shape = CircleShape
            )
            .padding(horizontal = 8.dp, vertical = 2.5.dp)
    )
}

/**
 * Capsule segmented glass selector replacing clunky Material SegmentedButtonRow.
 */
@Composable
fun <T> LiquidGlassSegmentedControl(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalLiquidGlassColors.current
    val trackBg = if (colors.isDark) Color(0x550C1422) else Color(0x66DCE7F5)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(trackBg)
            .border(0.8.dp, colors.borderMiddle, CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        items.forEach { item ->
            val selected = item == selectedItem
            val pillColor by animateColorAsState(
                targetValue = if (selected) {
                    if (colors.isDark) colors.elevatedFillTop else Color.White.copy(alpha = 0.94f)
                } else {
                    Color.Transparent
                },
                animationSpec = tween(180),
                label = "segment_bg"
            )
            val txtColor by animateColorAsState(
                targetValue = if (selected) colors.accent else colors.textSecondary,
                animationSpec = tween(180),
                label = "segment_fg"
            )
            val interactionSource = remember { MutableInteractionSource() }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .then(
                        if (selected) {
                            Modifier
                                .shadow(3.dp, CircleShape, ambientColor = colors.shadowColor, spotColor = colors.shadowColor)
                                .background(pillColor)
                                .border(0.7.dp, colors.borderTopLeft, CircleShape)
                        } else {
                            Modifier.background(pillColor)
                        }
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(item) }
                    )
                    .padding(vertical = 8.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelProvider(item),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = txtColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Hairline translucent divider for grouped glass panels.
 */
@Composable
fun LiquidGlassDivider(modifier: Modifier = Modifier) {
    val colors = LocalLiquidGlassColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(0.7.dp)
            .background(colors.divider)
    )
}

/**
 * Translucent glass modal dialog with soft corners and luminous rim.
 */
@Composable
fun LiquidGlassDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit
) {
    val colors = LocalLiquidGlassColors.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = RoundedCornerShape(28.dp),
            style = GlassSurfaceStyle.ELEVATED,
            elevation = 16.dp,
            customTint = if (colors.isDark) Color(0xFF1A2538) else Color(0xFFF9FCFF)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                title()
                content()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
    }
}
