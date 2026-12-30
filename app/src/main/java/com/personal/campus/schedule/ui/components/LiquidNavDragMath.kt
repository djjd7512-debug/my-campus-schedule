package com.personal.campus.schedule.ui.components

import kotlin.math.abs
import kotlin.math.tanh

/**
 * Pure-Kotlin geometry and 1:1 pointer-to-droplet math for [InteractiveLiquidGlassNavBar].
 *
 * Extracted so drag tracking, boundary rubber-band damping, tab hysteresis, velocity-assisted
 * snapping, and gesture cancellation rollback are 100% deterministic and unit-testable across
 * arbitrary screen widths and pixel densities.
 */
object LiquidNavDragMath {

    data class BarMetrics(
        val widthPx: Float,
        val insetPx: Float,
        val itemCount: Int,
        val innerWidthPx: Float,
        val slotWidthPx: Float,
        val minCenterPx: Float,
        val maxCenterPx: Float
    )

    data class DragFrameResult(
        val lensCenterX: Float,
        val hoveredIndex: Int,
        val overPullNormalized: Float,
        val targetBarTranslateX: Float,
        val targetBarTranslateY: Float,
        val targetBarScaleX: Float,
        val targetBarScaleY: Float,
        val targetLensScaleX: Float,
        val targetLensScaleY: Float
    )

    fun computeMetrics(
        barWidthPx: Float,
        horizontalInsetPx: Float,
        itemCount: Int
    ): BarMetrics {
        val safeCount = itemCount.coerceAtLeast(1)
        val safeWidth = barWidthPx.coerceAtLeast(1f)
        val safeInset = horizontalInsetPx.coerceIn(0f, (safeWidth - 1f) * 0.45f)
        val innerW = (safeWidth - safeInset * 2f).coerceAtLeast(1f)
        val slotW = innerW / safeCount
        val minCenter = safeInset + slotW * 0.5f
        val maxCenter = safeInset + slotW * (safeCount - 0.5f)
        return BarMetrics(
            widthPx = safeWidth,
            insetPx = safeInset,
            itemCount = safeCount,
            innerWidthPx = innerW,
            slotWidthPx = slotW,
            minCenterPx = minCenter,
            maxCenterPx = maxCenter
        )
    }

    fun tabCenterFor(index: Int, metrics: BarMetrics): Float {
        val clamped = index.coerceIn(0, metrics.itemCount - 1)
        return metrics.insetPx + metrics.slotWidthPx * (clamped + 0.5f)
    }

    /**
     * Maps finger X in untransformed bar coordinates to droplet lens center X:
     * - Inside [minCenterPx, maxCenterPx]: **strictly 1:1** (`deltaLens == deltaFinger`),
     *   with zero artificial scaling or damping.
     * - Beyond left/right boundaries: gentle smooth `tanh` rubber-band resistance only.
     */
    fun mapFingerXToLensCenterX(
        fingerX: Float,
        metrics: BarMetrics,
        maxEdgeOvershootFactor: Float = 0.14f
    ): Float {
        if (metrics.itemCount <= 1) return metrics.minCenterPx
        val maxOvershoot = metrics.slotWidthPx * maxEdgeOvershootFactor
        val rubberScale = (metrics.slotWidthPx * 0.72f).coerceAtLeast(1f)
        return when {
            fingerX < metrics.minCenterPx -> {
                val excess = metrics.minCenterPx - fingerX
                metrics.minCenterPx - maxOvershoot * tanh(excess / rubberScale)
            }
            fingerX > metrics.maxCenterPx -> {
                val excess = fingerX - metrics.maxCenterPx
                metrics.maxCenterPx + maxOvershoot * tanh(excess / rubberScale)
            }
            else -> fingerX
        }
    }

    /**
     * Computes the normalized boundary over-pull in [-1f, 1f]:
     * - Exactly 0f everywhere inside the normal tab center range [minCenterPx, maxCenterPx],
     *   so the capsule stays planted while the glass droplet tracks 1:1 beneath the finger.
     * - Smoothly ramps with `tanh` only when pulling past the left or right boundary.
     */
    fun computeBoundaryOverPull(fingerX: Float, metrics: BarMetrics): Float {
        val scale = (metrics.slotWidthPx * 1.15f).coerceAtLeast(1f)
        return when {
            fingerX < metrics.minCenterPx -> -tanh((metrics.minCenterPx - fingerX) / scale)
            fingerX > metrics.maxCenterPx -> tanh((fingerX - metrics.maxCenterPx) / scale)
            else -> 0f
        }
    }

    /**
     * Computes hovered tab index from untransformed X with a tiny 5% seam deadband
     * to avoid flicker right on the boundary between adjacent tabs.
     */
    fun computeHoveredIndex(
        xPx: Float,
        metrics: BarMetrics,
        previousIndex: Int
    ): Int {
        val safePrev = previousIndex.coerceIn(0, metrics.itemCount - 1)
        val localX = (xPx - metrics.insetPx).coerceIn(0f, metrics.innerWidthPx - 0.01f)
        val raw = (localX / metrics.slotWidthPx).toInt().coerceIn(0, metrics.itemCount - 1)
        if (raw == safePrev) return safePrev
        val boundary = if (raw > safePrev) {
            (safePrev + 1) * metrics.slotWidthPx
        } else {
            safePrev * metrics.slotWidthPx
        }
        val deadband = metrics.slotWidthPx * 0.05f
        return if (abs(localX - boundary) >= deadband) raw else safePrev
    }

    /**
     * Computes all visual targets for an active drag frame in untransformed bar coordinates.
     * Designed for synchronous application (no spring cancellation lag!).
     */
    fun evaluateDragFrame(
        fingerX: Float,
        fingerY: Float,
        barHeightPx: Float,
        velocityXPxPerSec: Float,
        metrics: BarMetrics,
        previousHoverIndex: Int,
        maxEdgePullXPx: Float,
        maxPullYPx: Float
    ): DragFrameResult {
        val lensX = mapFingerXToLensCenterX(fingerX, metrics)
        val hovered = computeHoveredIndex(fingerX, metrics, previousHoverIndex)
        val overPull = computeBoundaryOverPull(fingerX, metrics)

        // Capsule stays steady inside [minCenter, maxCenter] for exact 1:1 screen tracking,
        // and pulls elastically ONLY past the outer boundaries.
        val barTx = maxEdgePullXPx * overPull
        val safeHeight = barHeightPx.coerceAtLeast(1f)
        val relY = ((fingerY - safeHeight * 0.5f) / (safeHeight * 1.6f)).coerceIn(-1.4f, 1.4f)
        val barTy = maxPullYPx * tanh(relY) * 0.65f

        val edgeStretch = (abs(overPull) * 0.042f).coerceIn(0f, 0.042f)
        val barSx = 1.022f + edgeStretch
        val barSy = 1.018f - edgeStretch * 0.52f

        // Droplet jelly stretch driven by horizontal speed & edge tension
        val speedStretch = (abs(velocityXPxPerSec) * 0.000075f).coerceIn(0f, 0.18f)
        val dropletStretch = (speedStretch + abs(overPull) * 0.09f).coerceIn(0f, 0.22f)
        val lensSx = 1.03f + dropletStretch
        val lensSy = 1.015f - dropletStretch * 0.30f

        return DragFrameResult(
            lensCenterX = lensX,
            hoveredIndex = hovered,
            overPullNormalized = overPull,
            targetBarTranslateX = barTx,
            targetBarTranslateY = barTy,
            targetBarScaleX = barSx,
            targetBarScaleY = barSy,
            targetLensScaleX = lensSx,
            targetLensScaleY = lensSy
        )
    }

    /**
     * Resolves the final tab index on pointer up or cancellation:
     * - If the gesture was cancelled (`committed == false`), ALWAYS restores [fallbackSelectedIndex].
     * - If committed, snaps to the tab nearest [lensCenterX], with light directional flick assistance
     *   when the user releases quickly near a seam.
     */
    fun resolveSnapTargetIndex(
        lensCenterX: Float,
        releaseVelocityXPxPerSec: Float,
        metrics: BarMetrics,
        hoveredIndex: Int,
        fallbackSelectedIndex: Int,
        committed: Boolean,
        wasDragged: Boolean
    ): Int {
        val safeFallback = fallbackSelectedIndex.coerceIn(0, metrics.itemCount - 1)
        if (!committed) return safeFallback
        if (!wasDragged) return hoveredIndex.coerceIn(0, metrics.itemCount - 1)

        // Small velocity projection (45ms) makes quick flicks across a tab boundary feel effortless
        // while slow drags snap deterministically to the droplet's exact visual position.
        val projectedX = lensCenterX + (releaseVelocityXPxPerSec * 0.045f)
            .coerceIn(-metrics.slotWidthPx * 0.38f, metrics.slotWidthPx * 0.38f)
        val localX = (projectedX - metrics.insetPx).coerceIn(0f, metrics.innerWidthPx - 0.01f)
        return (localX / metrics.slotWidthPx).toInt().coerceIn(0, metrics.itemCount - 1)
    }

    /**
     * Computes clamped droplet visual left offset inside the capsule so edge stretch never clips
     * outside the glass rim while preserving exact center alignment across [minCenter, maxCenter].
     */
    fun computeDropletLeftPx(
        lensCenterX: Float,
        lensWidthPx: Float,
        barWidthPx: Float,
        edgeMarginPx: Float
    ): Float {
        val minLeft = edgeMarginPx.coerceAtLeast(0f)
        val maxLeft = (barWidthPx - lensWidthPx - minLeft).coerceAtLeast(minLeft)
        return (lensCenterX - lensWidthPx * 0.5f).coerceIn(minLeft, maxLeft)
    }
}
