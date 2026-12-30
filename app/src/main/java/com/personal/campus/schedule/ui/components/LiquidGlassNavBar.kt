package com.personal.campus.schedule.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.tanh

data class LiquidNavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

/**
 * Interactive floating Liquid Glass bottom navigation capsule:
 * - Translucent neutral smoked-gray glass (Dark) and milky-white glass (Light) allowing
 *   blurred background course colors to shine naturally through on API 31+ devices.
 * - Unified touch handling supporting instant taps, continuous horizontal dragging,
 *   rapid direction reversals, and edge over-pull without premature page switches mid-drag.
 * - Smooth spring-driven tracking for both whole-bar elastic jelly deformation and a convex
 *   crystal droplet lens that tracks the finger accurately and rebounds naturally on release.
 * - High-contrast solid icon for active/hovered tab vs low-contrast linear outline for inactive tabs.
 */
@Composable
fun InteractiveLiquidGlassNavBar(
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    backdropLayer: GraphicsLayer?,
    modifier: Modifier = Modifier
) {
    val colors = LocalLiquidGlassColors.current
    val config = LocalLiquidGlassConfig.current
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelectIndex)
    val itemCount = items.size.coerceAtLeast(1)

    // Physical layout measurement
    var barSize by remember { mutableStateOf(IntSize.Zero) }
    var posInRoot by remember { mutableStateOf(Offset.Zero) }

    // Interaction state (preview index updates live on drag; navigation commits ONLY on release)
    var isTouching by remember { mutableStateOf(false) }
    var dragPreviewIndex by remember { mutableIntStateOf(selectedIndex) }
    val activeVisualIndex = if (isTouching) dragPreviewIndex else selectedIndex

    // GPU-only elastic spring animatables (zero layout/measure overhead per frame)
    val barTranslateX = remember { Animatable(0f) }
    val barTranslateY = remember { Animatable(0f) }
    val barScaleX = remember { Animatable(1f) }
    val barScaleY = remember { Animatable(1f) }

    // Convex liquid-glass droplet lens state
    val lensCenterX = remember { Animatable(0f) }
    val lensScaleX = remember { Animatable(1f) }
    val lensScaleY = remember { Animatable(1f) }
    val lensIntensity = remember { Animatable(0f) }

    val horizontalInsetPx = with(density) { 6.dp.toPx() }
    val maxPullXPx = with(density) { 12.dp.toPx() }
    val maxPullYPx = with(density) { 3.5.dp.toPx() }
    val blurPx = with(density) { config.navBlurRadius.toPx() }
    val useLiveBlur = config.liveBlurEnabled &&
        backdropLayer != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        config.navBlurRadius > 0.dp

    fun tabCenterFor(index: Int, widthPx: Float): Float {
        if (widthPx <= 0f) return 0f
        val innerW = (widthPx - horizontalInsetPx * 2f).coerceAtLeast(1f)
        val slotW = innerW / itemCount
        return horizontalInsetPx + slotW * (index + 0.5f)
    }

    fun computeHoverIndex(xPx: Float, widthPx: Float, prevIndex: Int): Int {
        if (widthPx <= 0f) return prevIndex
        val innerW = (widthPx - horizontalInsetPx * 2f).coerceAtLeast(1f)
        val slotW = innerW / itemCount
        val localX = (xPx - horizontalInsetPx).coerceIn(0f, innerW - 0.01f)
        val raw = (localX / slotW).toInt().coerceIn(0, itemCount - 1)
        if (raw == prevIndex) return prevIndex
        // Small 6% boundary hysteresis prevents rapid chatter right on a tab seam
        val boundary = if (raw > prevIndex) (prevIndex + 1) * slotW else prevIndex * slotW
        val deadband = slotW * 0.06f
        return if (abs(localX - boundary) >= deadband) raw else prevIndex
    }

    fun fireTickHaptic() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(code)
    }

    fun fireConfirmHaptic() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(code)
    }

    // Keep droplet center synced when tab changes externally (initial mount / widget launch)
    LaunchedEffect(selectedIndex, barSize.width) {
        if (!isTouching && barSize.width > 0) {
            dragPreviewIndex = selectedIndex
            val targetX = tabCenterFor(selectedIndex, barSize.width.toFloat())
            if (lensCenterX.value == 0f) {
                lensCenterX.snapTo(targetX)
            } else {
                lensCenterX.animateTo(
                    targetValue = targetX,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f)
                )
            }
        }
    }

    // High-clarity neutral smoked-gray (Dark) / milky-white (Light) translucency over live blur
    val (fillTop, fillBottom) = if (useLiveBlur) {
        if (colors.isDark) {
            Color(0x6E27272C) to Color(0x5E141418)
        } else {
            Color(0x94FFFFFF) to Color(0x7CF2F2F6)
        }
    } else {
        colors.navPillFillTop to colors.navPillFillBottom
    }

    val perimeterBorder = remember(colors) {
        Brush.verticalGradient(
            colors = listOf(
                colors.borderTopLeft,
                colors.borderMiddle,
                colors.borderBottomRight
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 324.dp)
            .height(64.dp)
            .onSizeChanged { barSize = it }
            .onGloballyPositioned { coords ->
                posInRoot = coords.positionInRoot()
            }
            .graphicsLayer {
                translationX = barTranslateX.value
                translationY = barTranslateY.value
                scaleX = barScaleX.value
                scaleY = barScaleY.value
            }
            .shadow(
                elevation = if (isTouching) 22.dp else 16.dp,
                shape = CircleShape,
                ambientColor = colors.shadowColor,
                spotColor = colors.shadowColor,
                clip = false
            )
            .clip(CircleShape)
            .pointerInput(itemCount) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val widthPx = size.width.toFloat().coerceAtLeast(1f)
                    val heightPx = size.height.toFloat().coerceAtLeast(1f)
                    val slotW = ((widthPx - horizontalInsetPx * 2f).coerceAtLeast(1f)) / itemCount

                    val startIndex = computeHoverIndex(down.position.x, widthPx, currentSelectedIndex)
                    val firstCenter = tabCenterFor(startIndex, widthPx)

                    isTouching = true
                    dragPreviewIndex = startIndex

                    if (startIndex != currentSelectedIndex) {
                        fireTickHaptic()
                    }

                    // Active spring tracking jobs (cancelled & retargeted smoothly so the lens NEVER lags behind!)
                    var lensPosJob: Job? = null
                    var physicsJob: Job? = null
                    var settleStretchJob: Job? = null

                    val followSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 920f)
                    val bodyFollowSpring = spring<Float>(dampingRatio = 0.74f, stiffness = 680f)

                    scope.launch {
                        lensIntensity.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow))
                    }
                    lensPosJob = scope.launch {
                        lensCenterX.animateTo(firstCenter, followSpring)
                    }
                    physicsJob = scope.launch {
                        launch { barScaleX.animateTo(1.034f, bodyFollowSpring) }
                        launch { barScaleY.animateTo(1.028f, bodyFollowSpring) }
                    }

                    var lastX = down.position.x
                    var lastTimeMs = down.uptimeMillis
                    var smoothedVx = 0f
                    var committed = false

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                        if (change == null || !change.pressed) {
                            committed = change != null && !change.isConsumed
                            if (committed) change?.consume()
                            break
                        }

                        val curX = change.position.x
                        val curY = change.position.y
                        val nowMs = change.uptimeMillis
                        val dt = (nowMs - lastTimeMs).coerceAtLeast(1L)
                        val instVx = ((curX - lastX) / dt) * 1000f
                        smoothedVx = smoothedVx * 0.50f + instVx * 0.50f
                        lastX = curX
                        lastTimeMs = nowMs

                        if (abs(curX - down.position.x) > viewConfiguration.touchSlop * 0.30f) {
                            change.consume()
                        }

                        // Update live icon highlight without committing page switch
                        val hovered = computeHoverIndex(curX, widthPx, dragPreviewIndex)
                        if (hovered != dragPreviewIndex) {
                            dragPreviewIndex = hovered
                            fireTickHaptic()
                        }

                        // Continuous finger-anchored lens target with gentle rubber-band resistance at ends
                        val minCenter = tabCenterFor(0, widthPx)
                        val maxCenter = tabCenterFor(itemCount - 1, widthPx)
                        val rawLensX = when {
                            curX < minCenter -> minCenter - slotW * 0.14f * tanh((minCenter - curX) / (slotW * 0.75f))
                            curX > maxCenter -> maxCenter + slotW * 0.14f * tanh((curX - maxCenter) / (slotW * 0.75f))
                            else -> curX
                        }

                        // Whole-bar elastic displacement & area-preserving jelly stretch
                        val relFromCenter = (curX - widthPx * 0.5f) / (widthPx * 0.5f)
                        val overPullX = when {
                            curX < 0f -> -tanh(abs(curX) / 140f)
                            curX > widthPx -> tanh((curX - widthPx) / 140f)
                            else -> 0f
                        }
                        val targetBarTx = maxPullXPx * (0.48f * tanh(relFromCenter * 0.9f) + 0.52f * overPullX)
                        val relY = ((curY - heightPx * 0.5f) / (heightPx * 1.4f)).coerceIn(-1.5f, 1.5f)
                        val targetBarTy = maxPullYPx * tanh(relY)

                        val speedStretch = (abs(smoothedVx) * 0.000018f).coerceIn(0f, 0.038f)
                        val edgeStretch = (abs(overPullX) * 0.040f).coerceIn(0f, 0.040f)
                        val totalBarStretch = (speedStretch + edgeStretch).coerceIn(0f, 0.066f)
                        val targetBarSx = 1.034f + totalBarStretch
                        val targetBarSy = 1.028f - totalBarStretch * 0.58f

                        // Droplet lens stretches along motion velocity and relaxes smoothly when finger pauses
                        val dropletStretch = (abs(smoothedVx) * 0.000090f + abs(overPullX) * 0.10f).coerceIn(0f, 0.24f)
                        val targetLensSx = 1.04f + dropletStretch
                        val targetLensSy = 1.02f - dropletStretch * 0.34f

                        // Spring-animate continuously to latest pointer target so pausing never strands the lens!
                        lensPosJob?.cancel()
                        lensPosJob = scope.launch {
                            lensCenterX.animateTo(rawLensX, followSpring)
                        }
                        physicsJob?.cancel()
                        physicsJob = scope.launch {
                            launch { barTranslateX.animateTo(targetBarTx, bodyFollowSpring) }
                            launch { barTranslateY.animateTo(targetBarTy, bodyFollowSpring) }
                            launch { barScaleX.animateTo(targetBarSx, bodyFollowSpring) }
                            launch { barScaleY.animateTo(targetBarSy, bodyFollowSpring) }
                            launch { lensScaleX.animateTo(targetLensSx, bodyFollowSpring) }
                            launch { lensScaleY.animateTo(targetLensSy, bodyFollowSpring) }
                        }

                        // Relax velocity-only stretch smoothly if finger holds still in place
                        settleStretchJob?.cancel()
                        settleStretchJob = scope.launch {
                            delay(90L)
                            val holdEdgeStretch = (abs(overPullX) * 0.040f).coerceIn(0f, 0.040f)
                            launch { barScaleX.animateTo(1.034f + holdEdgeStretch, bodyFollowSpring) }
                            launch { barScaleY.animateTo(1.028f - holdEdgeStretch * 0.58f, bodyFollowSpring) }
                            launch { lensScaleX.animateTo(1.04f + abs(overPullX) * 0.10f, bodyFollowSpring) }
                            launch { lensScaleY.animateTo(1.02f, bodyFollowSpring) }
                        }
                    }

                    // Pointer released -> snap lens to target tab, spring bar elastically back to rest, commit ONCE!
                    lensPosJob?.cancel()
                    physicsJob?.cancel()
                    settleStretchJob?.cancel()

                    val finalIndex = if (committed) dragPreviewIndex else currentSelectedIndex
                    isTouching = false

                    val snapCenter = tabCenterFor(finalIndex, widthPx)
                    val reboundSpring = spring<Float>(dampingRatio = 0.52f, stiffness = 360f)
                    val lensSnapSpring = spring<Float>(dampingRatio = 0.60f, stiffness = 460f)

                    scope.launch { barTranslateX.animateTo(0f, reboundSpring) }
                    scope.launch { barTranslateY.animateTo(0f, reboundSpring) }
                    scope.launch { barScaleX.animateTo(1f, reboundSpring) }
                    scope.launch { barScaleY.animateTo(1f, reboundSpring) }
                    scope.launch { lensCenterX.animateTo(snapCenter, lensSnapSpring) }
                    scope.launch { lensScaleX.animateTo(1f, reboundSpring) }
                    scope.launch { lensScaleY.animateTo(1f, reboundSpring) }
                    scope.launch {
                        lensIntensity.animateTo(0f, tween(durationMillis = 280))
                    }

                    if (committed && finalIndex != currentSelectedIndex) {
                        fireConfirmHaptic()
                        currentOnSelect(finalIndex)
                    }
                }
            }
    ) {
        // Layer 1: Live hardware backdrop blur (courses behind the smoked/milky glass glow warmly through!)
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
                    translate(
                        left = -(posInRoot.x + barTranslateX.value),
                        top = -(posInRoot.y + barTranslateY.value)
                    ) {
                        drawLayer(liveBackdrop)
                    }
                }
            }
        }

        // Layer 2: Neutral Smoked-Gray (Dark) / Milky-White (Light) Glass Shell + Specular Rim & Bottom Bounce
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val baseFill = Brush.verticalGradient(listOf(fillTop, fillBottom))
                    val topSpecular = Brush.verticalGradient(
                        colors = listOf(colors.topSheen, Color.Transparent),
                        startY = 0f,
                        endY = size.height * 0.32f
                    )
                    val bottomBounce = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, colors.bottomReflection),
                        startY = size.height * 0.74f,
                        endY = size.height
                    )
                    onDrawBehind {
                        drawRect(baseFill)
                        drawRect(topSpecular)
                        drawRect(bottomBounce)
                    }
                }
                .border(width = 0.95.dp, brush = perimeterBorder, shape = CircleShape)
        )

        // Layer 3: Convex Crystal Liquid-Glass Droplet Lens (appears on press/drag, dissolves cleanly at rest)
        Canvas(modifier = Modifier.matchParentSize()) {
            val intensity = lensIntensity.value
            if (intensity > 0.01f && size.width > 0f) {
                val innerW = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)
                val slotW = innerW / itemCount
                val baseLensW = (slotW * 0.86f).coerceAtLeast(66.dp.toPx())
                val baseLensH = size.height - 9.dp.toPx()
                val lensW = baseLensW * lensScaleX.value
                val lensH = baseLensH * lensScaleY.value
                val cx = if (lensCenterX.value > 0f) lensCenterX.value else tabCenterFor(activeVisualIndex, size.width)
                val left = (cx - lensW / 2f).coerceIn(3.dp.toPx(), (size.width - lensW - 3.dp.toPx()).coerceAtLeast(3.dp.toPx()))
                val top = (size.height - lensH) / 2f
                val corner = CornerRadius(lensH / 2f, lensH / 2f)

                // Translucent curved glass body
                val dropletBody = Brush.verticalGradient(
                    colors = if (colors.isDark) {
                        listOf(
                            Color.White.copy(alpha = 0.24f * intensity),
                            Color.White.copy(alpha = 0.09f * intensity),
                            Color.White.copy(alpha = 0.17f * intensity)
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.86f * intensity),
                            Color.White.copy(alpha = 0.42f * intensity),
                            Color.White.copy(alpha = 0.68f * intensity)
                        )
                    },
                    startY = top,
                    endY = top + lensH
                )
                drawRoundRect(
                    brush = dropletBody,
                    topLeft = Offset(left, top),
                    size = Size(lensW, lensH),
                    cornerRadius = corner
                )

                // Inner convex top refraction bloom
                val innerGlow = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (if (colors.isDark) 0.22f else 0.55f) * intensity),
                        Color.Transparent
                    ),
                    center = Offset(left + lensW * 0.5f, top + lensH * 0.18f),
                    radius = lensW * 0.58f
                )
                drawRoundRect(
                    brush = innerGlow,
                    topLeft = Offset(left, top),
                    size = Size(lensW, lensH),
                    cornerRadius = corner
                )

                // Crisp refractive perimeter rim (bright top + bottom bounce, soft sides)
                val dropletRim = Brush.verticalGradient(
                    colors = if (colors.isDark) {
                        listOf(
                            Color.White.copy(alpha = 0.58f * intensity),
                            Color.White.copy(alpha = 0.14f * intensity),
                            Color.White.copy(alpha = 0.36f * intensity)
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.98f * intensity),
                            Color.Black.copy(alpha = 0.09f * intensity),
                            Color.White.copy(alpha = 0.88f * intensity)
                        )
                    },
                    startY = top,
                    endY = top + lensH
                )
                drawRoundRect(
                    brush = dropletRim,
                    topLeft = Offset(left, top),
                    size = Size(lensW, lensH),
                    cornerRadius = corner,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }

        // Layer 4: Tab Icons (High-Contrast Solid Active vs Low-Contrast Linear Outlined Inactive)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val isHighlighted = idx == activeVisualIndex
                val isCommittedSelected = idx == selectedIndex
                val activeColor = if (colors.isDark) Color.White else Color(0xFF111114)
                val inactiveColor = if (colors.isDark) Color(0x88FFFFFF) else Color(0x78141418)

                val tint by animateColorAsState(
                    targetValue = if (isHighlighted) activeColor else inactiveColor,
                    animationSpec = tween(durationMillis = 120),
                    label = "nav_tint_$idx"
                )
                val itemScale by animateFloatAsState(
                    targetValue = when {
                        isHighlighted && isTouching -> 1.15f
                        isHighlighted -> 1.04f
                        else -> 0.96f
                    },
                    animationSpec = spring(dampingRatio = 0.56f, stiffness = 480f),
                    label = "nav_scale_$idx"
                )
                val itemLiftPx by animateFloatAsState(
                    targetValue = if (isHighlighted && isTouching) with(density) { (-1.5).dp.toPx() } else 0f,
                    animationSpec = spring(dampingRatio = 0.62f, stiffness = 480f),
                    label = "nav_lift_$idx"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = isCommittedSelected
                            contentDescription = item.label
                            onClick {
                                if (idx != currentSelectedIndex) {
                                    fireConfirmHaptic()
                                    currentOnSelect(idx)
                                }
                                true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.graphicsLayer {
                            translationY = itemLiftPx
                            scaleX = itemScale
                            scaleY = itemScale
                        }
                    ) {
                        Icon(
                            imageVector = if (isHighlighted) item.selectedIcon else item.unselectedIcon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (isHighlighted) FontWeight.SemiBold else FontWeight.Normal,
                            color = tint,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
