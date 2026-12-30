package com.personal.campus.schedule.ui.components

import android.content.Context
import android.os.PowerManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.personal.campus.schedule.domain.calendar.FestivalAmbianceState
import com.personal.campus.schedule.domain.calendar.FestivalThemeId
import com.personal.campus.schedule.ui.theme.LocalIsDarkTheme
import com.personal.campus.schedule.ui.theme.LocalLiquidGlassColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun rememberIsPowerSaveMode(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode == true
    }
}

@Composable
private fun rememberIsLifecycleResumed(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return resumed
}

/**
 * Non-interactive, lightweight vector festival ambiance header strip that blends harmoniously
 * into the Liquid Glass design language without obscuring courses or intercepting touches.
 * Automatically pauses animation when the page is not visible or power-save mode is active.
 */
@Composable
fun FestivalAmbianceHeaderStrip(
    ambiance: FestivalAmbianceState,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp
) {
    if (!ambiance.isActive) return
    val isDark = LocalIsDarkTheme.current
    val glassColors = LocalLiquidGlassColors.current
    val isVisible = rememberIsLifecycleResumed()
    val effectiveAnimate = ambiance.animate && isVisible

    val phase = if (effectiveAnimate) {
        val transition = rememberInfiniteTransition(label = "festival_phase")
        val anim by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 8500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "festival_t"
        )
        anim
    } else {
        0.22f
    }

    val (bgColors, borderColor, titleColor, subColor) = resolveStripPalette(ambiance, isDark, glassColors)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(bgColors))
            .border(0.75.dp, borderColor, RoundedCornerShape(18.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawFestivalMotif(
                themeId = ambiance.themeId,
                phase = phase,
                isDark = isDark,
                animated = effectiveAnimate
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ambiance.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (ambiance.subtitle.isNotBlank()) {
                    Text(
                        text = ambiance.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = subColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private data class StripPalette(
    val bg: List<Color>,
    val border: Color,
    val title: Color,
    val subtitle: Color
)

private fun resolveStripPalette(
    ambiance: FestivalAmbianceState,
    isDark: Boolean,
    glassColors: com.personal.campus.schedule.ui.theme.LiquidGlassColors
): StripPalette = when (ambiance.themeId) {
    FestivalThemeId.NATIONAL_MEMORIAL_DAY -> StripPalette(
        bg = if (isDark) listOf(Color(0xD91A1A1C), Color(0xCC26262A)) else listOf(Color(0xE8ECECEF), Color(0xD9E2E2E6)),
        border = if (isDark) Color(0x44FFFFFF) else Color(0x33000000),
        title = if (isDark) Color(0xFFE6E6E8) else Color(0xFF222225),
        subtitle = if (isDark) Color(0xFFA8A8AE) else Color(0xFF55555C)
    )
    FestivalThemeId.SOLEMN_REMEMBRANCE -> StripPalette(
        bg = if (isDark) listOf(Color(0xCC1C1E22), Color(0xBF25282E)) else listOf(Color(0xE5EEF0F3), Color(0xD9E5E8EC)),
        border = if (isDark) Color(0x33FFFFFF) else Color(0x28000000),
        title = if (isDark) Color(0xFFDDE0E4) else Color(0xFF2B2F36),
        subtitle = if (isDark) Color(0xFFA0A5AE) else Color(0xFF5C626E)
    )
    FestivalThemeId.SPRING_FESTIVAL, FestivalThemeId.NATIONAL_DAY -> StripPalette(
        bg = if (isDark) listOf(Color(0x554E1418), Color(0x443B2310)) else listOf(Color(0xD9FFF3F0), Color(0xCCFFF8E8)),
        border = if (isDark) Color(0x55F2B86B) else Color(0x55D96B58),
        title = if (isDark) Color(0xFFFFD8A8) else Color(0xFF8C251C),
        subtitle = if (isDark) Color(0xD9F0C8A0) else Color(0xFF8A4B38)
    )
    FestivalThemeId.LANTERN_FESTIVAL, FestivalThemeId.WINTER_SOLSTICE -> StripPalette(
        bg = if (isDark) listOf(Color(0x52452412), Color(0x44331E18)) else listOf(Color(0xD9FFF6EB), Color(0xCCFFEEE3)),
        border = if (isDark) Color(0x55F6B96E) else Color(0x4DD98744),
        title = if (isDark) Color(0xFFFFDDB5) else Color(0xFF7D3D14),
        subtitle = if (isDark) Color(0xD9E8C5A0) else Color(0xFF825337)
    )
    FestivalThemeId.DRAGON_BOAT -> StripPalette(
        bg = if (isDark) listOf(Color(0x52123326), Color(0x441B3B2E)) else listOf(Color(0xD9EDF9F2), Color(0xCCE5F5EC)),
        border = if (isDark) Color(0x556EC89B) else Color(0x4D4CA87B),
        title = if (isDark) Color(0xFFBDF0D4) else Color(0xFF1A5B3E),
        subtitle = if (isDark) Color(0xCC9AD0B3) else Color(0xFF3E6F57)
    )
    FestivalThemeId.MID_AUTUMN -> StripPalette(
        bg = if (isDark) listOf(Color(0x55192340), Color(0x442E2716)) else listOf(Color(0xD9F4F6FD), Color(0xCCFDF7E7)),
        border = if (isDark) Color(0x55EFC974) else Color(0x4DCBA24E),
        title = if (isDark) Color(0xFFFCE4A6) else Color(0xFF5A4312),
        subtitle = if (isDark) Color(0xCCD5C8A3) else Color(0xFF6B5D3F)
    )
    FestivalThemeId.QIXI -> StripPalette(
        bg = if (isDark) listOf(Color(0x551F1B3B), Color(0x44351C36)) else listOf(Color(0xD9F4F0FD), Color(0xCCFCEFF8)),
        border = if (isDark) Color(0x55C49BF2) else Color(0x4DA479D8),
        title = if (isDark) Color(0xFFE7D3FF) else Color(0xFF50307A),
        subtitle = if (isDark) Color(0xCCC9B5E6) else Color(0xFF6D508C)
    )
    FestivalThemeId.CHRISTMAS -> StripPalette(
        bg = if (isDark) listOf(Color(0x52122E24), Color(0x443A191D)) else listOf(Color(0xD9EEF7F3), Color(0xCCFDF2F2)),
        border = if (isDark) Color(0x558AD4B0) else Color(0x4D589B7D),
        title = if (isDark) Color(0xFFD9F5E5) else Color(0xFF1F543D),
        subtitle = if (isDark) Color(0xCCF0D2B8) else Color(0xFF6B4A3E)
    )
    FestivalThemeId.NEW_YEAR -> StripPalette(
        bg = if (isDark) listOf(Color(0x521B2845), Color(0x442E2514)) else listOf(Color(0xD9EFF5FE), Color(0xCCFEF8EA)),
        border = if (isDark) Color(0x55F2CF7E) else Color(0x4D6D9CE0),
        title = if (isDark) Color(0xFFFFE5A8) else Color(0xFF23457A),
        subtitle = if (isDark) Color(0xCCC9D4E8) else Color(0xFF4F6482)
    )
    FestivalThemeId.NONE -> StripPalette(
        bg = listOf(glassColors.cardFillTop, glassColors.cardFillBottom),
        border = glassColors.borderTopLeft,
        title = glassColors.textPrimary,
        subtitle = glassColors.textSecondary
    )
}

private fun DrawScope.drawFestivalMotif(
    themeId: FestivalThemeId,
    phase: Float,
    isDark: Boolean,
    animated: Boolean
) {
    val w = size.width
    val h = size.height
    val sway = if (animated) sin(phase * 2f * PI.toFloat()) * 3.5f else 0f

    when (themeId) {
        FestivalThemeId.SPRING_FESTIVAL -> {
            // Hanging red lantern on right + plum blossoms + gold sparkles
            val lx = w - 34f + sway * 0.4f
            drawLine(Color(0xFFD9A441), Offset(lx, 0f), Offset(lx, h * 0.24f), strokeWidth = 1.6f)
            drawRoundRect(
                color = if (isDark) Color(0xCCE03E36) else Color(0xCCCF322B),
                topLeft = Offset(lx - 11f, h * 0.24f),
                size = Size(22f, h * 0.44f),
                cornerRadius = CornerRadius(10f, 10f)
            )
            drawLine(Color(0xFFF5C969), Offset(lx - 5f, h * 0.24f), Offset(lx + 5f, h * 0.24f), strokeWidth = 2.4f)
            drawLine(Color(0xFFF5C969), Offset(lx - 5f, h * 0.68f), Offset(lx + 5f, h * 0.68f), strokeWidth = 2.4f)
            drawLine(Color(0xFFE8B44D), Offset(lx, h * 0.68f), Offset(lx + sway * 0.3f, h * 0.88f), strokeWidth = 1.8f)
            // Plum blossom cluster
            drawBlossom(Offset(w - 72f, h * 0.34f), 4.5f, Color(0xAAF28394))
            drawBlossom(Offset(w - 92f, h * 0.62f), 3.6f, Color(0x99F5A3B0))
            // Gold dot accents
            drawCircle(Color(0xAAF5CA69), 2.2f, Offset(w - 56f, h * 0.72f))
            drawCircle(Color(0x88F5CA69), 1.8f, Offset(w - 114f, h * 0.28f))
        }

        FestivalThemeId.LANTERN_FESTIVAL -> {
            // Glowing floral lantern + warm tangyuan spheres
            val lx = w - 34f + sway * 0.35f
            drawLine(Color(0xFFE6A845), Offset(lx, 0f), Offset(lx, h * 0.22f), strokeWidth = 1.5f)
            drawCircle(Color(0x33FFBE55), 18f, Offset(lx, h * 0.48f))
            drawRoundRect(
                color = Color(0xCCF27B35),
                topLeft = Offset(lx - 10f, h * 0.22f),
                size = Size(20f, h * 0.46f),
                cornerRadius = CornerRadius(9f, 9f)
            )
            drawLine(Color(0xFFFFD678), Offset(lx, h * 0.68f), Offset(lx, h * 0.86f), strokeWidth = 1.6f)
            // Little tangyuan pearls
            val cream = if (isDark) Color(0xCCFFF4E0) else Color(0xDDFFFBF2)
            drawCircle(cream, 5.2f, Offset(w - 72f, h * 0.60f))
            drawCircle(cream, 4.6f, Offset(w - 83f, h * 0.66f))
            drawCircle(Color(0xCCF7C2CE), 4.4f, Offset(w - 64f, h * 0.68f))
        }

        FestivalThemeId.DRAGON_BOAT -> {
            // Bamboo leaf curve + minimalist green zongzi triangle
            val leafPath = Path().apply {
                moveTo(w - 105f, h * 0.78f)
                quadraticTo(w - 78f, h * 0.25f, w - 48f, h * 0.22f)
                quadraticTo(w - 72f, h * 0.56f, w - 105f, h * 0.78f)
                close()
            }
            drawPath(leafPath, color = if (isDark) Color(0x884BB57D) else Color(0x88389A66))
            val zongzi = Path().apply {
                moveTo(w - 32f, h * 0.22f)
                lineTo(w - 16f, h * 0.74f)
                lineTo(w - 48f, h * 0.74f)
                close()
            }
            drawPath(zongzi, color = if (isDark) Color(0xBB3E9D6B) else Color(0xBB2E8557))
            drawLine(Color(0xCCDFC58A), Offset(w - 40f, h * 0.48f), Offset(w - 24f, h * 0.48f), strokeWidth = 1.6f)
        }

        FestivalThemeId.MID_AUTUMN -> {
            // Luminous full moon + jade rabbit ear silhouette + osmanthus petals
            val moonCenter = Offset(w - 36f, h * 0.48f)
            drawCircle(Color(0x33FDE090), 22f, moonCenter)
            drawCircle(if (isDark) Color(0xDDFCE39B) else Color(0xDDF7CE68), 14f, moonCenter)
            // Tiny jade rabbit silhouette inside moon
            val rabColor = if (isDark) Color(0x77303A5C) else Color(0x558B6514)
            drawCircle(rabColor, 3.6f, Offset(moonCenter.x - 1f, moonCenter.y + 3f))
            drawLine(rabColor, Offset(moonCenter.x - 2f, moonCenter.y - 1f), Offset(moonCenter.x - 4f, moonCenter.y - 6f), strokeWidth = 1.8f, cap = StrokeCap.Round)
            drawLine(rabColor, Offset(moonCenter.x, moonCenter.y - 1f), Offset(moonCenter.x + 1.5f, moonCenter.y - 6f), strokeWidth = 1.8f, cap = StrokeCap.Round)
            // Osmanthus golden petals drifting softly
            val drift = if (animated) sin(phase * 2f * PI.toFloat()) * 4f else 0f
            drawCircle(Color(0xBBF4C553), 2.3f, Offset(w - 72f + drift, h * 0.34f))
            drawCircle(Color(0x99F4C553), 2.0f, Offset(w - 90f - drift, h * 0.65f))
            drawCircle(Color(0xBBF4C553), 1.8f, Offset(w - 60f, h * 0.76f))
        }

        FestivalThemeId.QIXI -> {
            // Magpie bridge arc + twinkling starry night
            val bridge = Path().apply {
                moveTo(w - 110f, h * 0.80f)
                quadraticTo(w - 62f, h * 0.16f, w - 12f, h * 0.76f)
            }
            drawPath(
                bridge,
                color = if (isDark) Color(0x77D4B6FF) else Color(0x668C64C4),
                style = Stroke(width = 2.0f, cap = StrokeCap.Round)
            )
            val starColor = if (isDark) Color(0xDDFFF3C4) else Color(0xBB7D58B8)
            val pulse = if (animated) (0.65f + 0.35f * sin(phase * 4f * PI.toFloat())) else 0.9f
            drawStarSparkle(Offset(w - 86f, h * 0.30f), 4.2f * pulse, starColor)
            drawStarSparkle(Offset(w - 34f, h * 0.26f), 4.8f * (1.4f - pulse * 0.4f), starColor)
            drawCircle(starColor.copy(alpha = 0.7f), 1.8f, Offset(w - 62f, h * 0.45f))
            drawCircle(starColor.copy(alpha = 0.6f), 1.6f, Offset(w - 102f, h * 0.52f))
        }

        FestivalThemeId.NEW_YEAR -> {
            // Crisp starlight bursts + celebratory golden sparkles
            val gold = if (isDark) Color(0xDDFAD77A) else Color(0xCCDA9A26)
            val cyan = if (isDark) Color(0xAA88D4FF) else Color(0x993884D8)
            val pulse = if (animated) (0.75f + 0.25f * cos(phase * 4f * PI.toFloat())) else 1f
            drawStarSparkle(Offset(w - 32f, h * 0.42f), 7.5f * pulse, gold)
            drawStarSparkle(Offset(w - 64f, h * 0.64f), 4.8f, cyan)
            drawStarSparkle(Offset(w - 88f, h * 0.32f), 3.8f, gold.copy(alpha = 0.75f))
            drawCircle(gold.copy(alpha = 0.6f), 2f, Offset(w - 48f, h * 0.22f))
        }

        FestivalThemeId.CHRISTMAS -> {
            // Pine bough + warm fairy light string along top edge + mini tree + gently falling snow
            val stringPath = Path().apply {
                moveTo(w * 0.45f, 2f)
                quadraticTo(w * 0.65f, 12f, w * 0.82f, 4f)
                quadraticTo(w * 0.92f, 11f, w, 3f)
            }
            drawPath(
                stringPath,
                color = if (isDark) Color(0x8852A87A) else Color(0x882E7A54),
                style = Stroke(width = 1.6f)
            )
            // Warm glowing fairy bulbs
            val bulbColors = listOf(Color(0xFFFFD37A), Color(0xFFF07167), Color(0xFFFFE599), Color(0xFF81D8A8))
            for (i in 0..5) {
                val bx = w * (0.50f + i * 0.085f)
                val by = if (i % 2 == 0) 7.5f else 5.5f
                val c = bulbColors[i % bulbColors.size]
                drawCircle(c.copy(alpha = 0.30f), 5.5f, Offset(bx, by))
                drawCircle(c, 2.3f, Offset(bx, by))
            }
            // Mini stylized Christmas tree on right
            val tx = w - 26f
            val treeColor = if (isDark) Color(0xBB3FA06C) else Color(0xBB26784C)
            val tree = Path().apply {
                moveTo(tx, h * 0.20f)
                lineTo(tx + 11f, h * 0.78f)
                lineTo(tx - 11f, h * 0.78f)
                close()
            }
            drawPath(tree, treeColor)
            drawStarSparkle(Offset(tx, h * 0.18f), 3.6f, Color(0xFFFFD66B))
            // Soft gently falling snowflakes (bounded count = 10 for silky performance)
            val snowColor = if (isDark) Color(0xAAFFFFFF) else Color(0xCC9BB8D4)
            for (i in 0 until 10) {
                val seedX = (i * 0.097f + 0.05f) % 0.92f
                val yFrac = if (animated) ((phase + i * 0.13f) % 1f) else ((i * 0.19f) % 0.85f)
                val xDrift = if (animated) sin((phase * 2f + i) * PI.toFloat()) * 4f else 0f
                val radius = if (i % 3 == 0) 2.2f else 1.5f
                drawCircle(snowColor, radius, Offset(w * seedX + xDrift, h * yFrac))
            }
        }

        FestivalThemeId.WINTER_SOLSTICE -> {
            // Warm cozy glow + tangyuan/dumpling bowl steam
            drawCircle(Color(0x33F5A962), 20f, Offset(w - 36f, h * 0.55f))
            val bowl = Path().apply {
                moveTo(w - 50f, h * 0.56f)
                quadraticTo(w - 36f, h * 0.86f, w - 22f, h * 0.56f)
                close()
            }
            drawPath(bowl, if (isDark) Color(0xAAD98B5F) else Color(0xAAC76D3C))
            val cream = if (isDark) Color(0xDDFFF3DF) else Color(0xEEFFFDF7)
            drawCircle(cream, 4.2f, Offset(w - 41f, h * 0.52f))
            drawCircle(cream, 4.2f, Offset(w - 31f, h * 0.52f))
            // Gentle steam wisps
            val rise = if (animated) sin(phase * 2f * PI.toFloat()) * 2f else 0f
            drawLine(Color(0x66FFE4C4), Offset(w - 40f, h * 0.36f + rise), Offset(w - 38f, h * 0.20f + rise), strokeWidth = 1.4f, cap = StrokeCap.Round)
            drawLine(Color(0x66FFE4C4), Offset(w - 32f, h * 0.34f - rise), Offset(w - 30f, h * 0.18f - rise), strokeWidth = 1.4f, cap = StrokeCap.Round)
        }

        FestivalThemeId.NATIONAL_DAY -> {
            // Dignified clean red-gold ribbon arc + golden star
            val ribbon = Path().apply {
                moveTo(w - 96f, h * 0.84f)
                quadraticTo(w - 54f, h * 0.24f, w - 12f, h * 0.42f)
            }
            drawPath(
                ribbon,
                color = if (isDark) Color(0x88E5B95C) else Color(0x88D14234),
                style = Stroke(width = 2.4f, cap = StrokeCap.Round)
            )
            drawStarSparkle(Offset(w - 30f, h * 0.46f), 6.5f, if (isDark) Color(0xDDF7CE65) else Color(0xDDD69B24))
            drawStarSparkle(Offset(w - 54f, h * 0.30f), 3.4f, if (isDark) Color(0xAAF7CE65) else Color(0xAAD69B24))
        }

        FestivalThemeId.NATIONAL_MEMORIAL_DAY -> {
            // Localized solemn monochrome remembrance candle & minimalist white blossom (ZERO animation)
            val monoStroke = if (isDark) Color(0x88D8D8DC) else Color(0x8848484E)
            drawBlossom(Offset(w - 32f, h * 0.50f), 5.5f, monoStroke)
            drawCircle(if (isDark) Color(0x55FFFFFF) else Color(0x44333338), 11f, Offset(w - 32f, h * 0.50f), style = Stroke(width = 1.0f))
        }

        FestivalThemeId.SOLEMN_REMEMBRANCE -> {
            // Restrained misty willow arc & monochrome blossom (ZERO animation)
            val muted = if (isDark) Color(0x66C4C9D2) else Color(0x665E6673)
            val arc = Path().apply {
                moveTo(w - 70f, 0f)
                quadraticTo(w - 48f, h * 0.55f, w - 28f, h * 0.72f)
            }
            drawPath(arc, color = muted, style = Stroke(width = 1.4f, cap = StrokeCap.Round))
            drawBlossom(Offset(w - 28f, h * 0.52f), 4.2f, muted)
        }

        FestivalThemeId.NONE -> Unit
    }
}

private fun DrawScope.drawStarSparkle(center: Offset, radius: Float, color: Color) {
    drawLine(color, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), strokeWidth = 1.5f, cap = StrokeCap.Round)
    drawLine(color, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), strokeWidth = 1.5f, cap = StrokeCap.Round)
    val diag = radius * 0.52f
    drawLine(color.copy(alpha = color.alpha * 0.7f), Offset(center.x - diag, center.y - diag), Offset(center.x + diag, center.y + diag), strokeWidth = 1.1f, cap = StrokeCap.Round)
    drawLine(color.copy(alpha = color.alpha * 0.7f), Offset(center.x + diag, center.y - diag), Offset(center.x - diag, center.y + diag), strokeWidth = 1.1f, cap = StrokeCap.Round)
}

private fun DrawScope.drawBlossom(center: Offset, petalRadius: Float, color: Color) {
    for (i in 0 until 5) {
        val angle = (i * 72.0 * PI / 180.0).toFloat()
        val px = center.x + cos(angle) * petalRadius * 0.9f
        val py = center.y + sin(angle) * petalRadius * 0.9f
        drawCircle(color, petalRadius * 0.55f, Offset(px, py))
    }
    drawCircle(color.copy(alpha = (color.alpha * 1.2f).coerceAtMost(1f)), petalRadius * 0.35f, center)
}
