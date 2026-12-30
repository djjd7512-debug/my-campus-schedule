package com.personal.campus.schedule.ui.theme

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.campus.schedule.domain.model.GlassEffectMode
import com.personal.campus.schedule.domain.model.ThemeMode

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Immutable
data class LiquidGlassColors(
    val isDark: Boolean,
    // Neutral atmospheric backdrop (pure black/charcoal in Dark; crisp pearl in Light)
    val canvasTop: Color,
    val canvasMid: Color,
    val canvasBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    // Translucent glass surface layers (neutral smoked gray in Dark; milky white in Light)
    val elevatedFillTop: Color,
    val elevatedFillBottom: Color,
    val cardFillTop: Color,
    val cardFillBottom: Color,
    val chipFillTop: Color,
    val chipFillBottom: Color,
    val sheetFillTop: Color,
    val sheetFillBottom: Color,
    val navPillFillTop: Color,
    val navPillFillBottom: Color,
    val navLensFillTop: Color,
    val navLensFillBottom: Color,
    // Specular edge highlights, bottom bounce reflection & soft shadows
    val borderTopLeft: Color,
    val borderMiddle: Color,
    val borderBottomRight: Color,
    val topSheen: Color,
    val bottomReflection: Color,
    val refractionGlow: Color,
    val shadowColor: Color,
    // High-contrast monochrome accents & restrained semantic cues
    val accent: Color,
    val accentSoft: Color,
    val accentSecondary: Color,
    val accentFillStart: Color,
    val accentFillEnd: Color,
    val onAccentFill: Color,
    val liveStatus: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val gridLine: Color,
    val gridBreakLine: Color,
    val todayColumnTint: Color,
    val divider: Color,
    val error: Color,
    val errorSoft: Color
)

@Immutable
data class LiquidGlassConfig(
    val mode: GlassEffectMode,
    val supportsHardwareBlur: Boolean,
    val liveBlurEnabled: Boolean,
    val backdropBlurRadius: Dp,
    val navBlurRadius: Dp,
    val statusDescription: String
)

private val LightGlassColors = LiquidGlassColors(
    isDark = false,
    canvasTop = Color(0xFFF6F6F8),
    canvasMid = Color(0xFFF2F2F5),
    canvasBottom = Color(0xFFF5F5F8),
    // Whisper-soft neutral daylight orbs so milky glass retains depth without blue tinting
    orbPrimary = Color(0x30FFFFFF),
    orbSecondary = Color(0x22DCDCE6),
    orbTertiary = Color(0x1EE6E4EE),
    elevatedFillTop = Color(0xE0FFFFFF),
    elevatedFillBottom = Color(0xC7F6F6F9),
    cardFillTop = Color(0xD4FFFFFF),
    cardFillBottom = Color(0xB8F8F8FA),
    chipFillTop = Color(0xCCFFFFFF),
    chipFillBottom = Color(0xADF2F2F6),
    sheetFillTop = Color(0xF7FAFAFC),
    sheetFillBottom = Color(0xF2F2F2F6),
    // Fallback frosted milky-white nav glass when hardware blur is disabled (keeps text behind legible)
    navPillFillTop = Color(0xF0FFFFFF),
    navPillFillBottom = Color(0xE3F3F3F7),
    navLensFillTop = Color(0x66FFFFFF),
    navLensFillBottom = Color(0x1F000000),
    borderTopLeft = Color(0xFAFFFFFF),
    borderMiddle = Color(0x99FFFFFF),
    borderBottomRight = Color(0x33000000),
    topSheen = Color(0x88FFFFFF),
    bottomReflection = Color(0x4AFFFFFF),
    refractionGlow = Color(0x20FFFFFF),
    shadowColor = Color(0x1A000000),
    accent = BrandPrimaryLight,
    accentSoft = Color(0x1418181B),
    accentSecondary = BrandSecondaryLight,
    accentFillStart = Color(0xFF1F1F23),
    accentFillEnd = Color(0xFF111114),
    onAccentFill = Color(0xFFFFFFFF),
    liveStatus = LiveGreenLight,
    textPrimary = TextPrimaryLight,
    textSecondary = TextSecondaryLight,
    textTertiary = TextTertiaryLight,
    gridLine = Color(0x11000000),
    gridBreakLine = Color(0x22000000),
    todayColumnTint = Color(0x09000000),
    divider = Color(0x14000000),
    error = ErrorLight,
    errorSoft = Color(0x1CD14343)
)

private val DarkGlassColors = LiquidGlassColors(
    isDark = true,
    // Pure black & neutral charcoal canvas (inspired by the smoked-glass dark aesthetic)
    canvasTop = Color(0xFF000000),
    canvasMid = Color(0xFF060608),
    canvasBottom = Color(0xFF000000),
    // Extremely subtle neutral charcoal ambient sheen (zero forced blue/cyan tint)
    orbPrimary = Color(0x22383840),
    orbSecondary = Color(0x1A2E2E35),
    orbTertiary = Color(0x1A34343B),
    elevatedFillTop = Color(0xD128282C),
    elevatedFillBottom = Color(0xBD1B1B1E),
    cardFillTop = Color(0xBF1E1E21),
    cardFillBottom = Color(0xA6151518),
    chipFillTop = Color(0xBA2A2A2F),
    chipFillBottom = Color(0x9E1E1E22),
    sheetFillTop = Color(0xF519191C),
    sheetFillBottom = Color(0xF2121215),
    // Fallback smoked-charcoal nav glass when hardware blur is disabled (keeps text behind legible)
    navPillFillTop = Color(0xE8242428),
    navPillFillBottom = Color(0xDE161619),
    navLensFillTop = Color(0x3DFFFFFF),
    navLensFillBottom = Color(0x14FFFFFF),
    borderTopLeft = Color(0x47FFFFFF),
    borderMiddle = Color(0x1FFFFFFF),
    borderBottomRight = Color(0x26FFFFFF),
    topSheen = Color(0x22FFFFFF),
    bottomReflection = Color(0x1AFFFFFF),
    refractionGlow = Color(0x18FFFFFF),
    shadowColor = Color(0x88000000),
    accent = BrandPrimaryDark,
    accentSoft = Color(0x20FFFFFF),
    accentSecondary = BrandSecondaryDark,
    accentFillStart = Color(0xFFF5F5F7),
    accentFillEnd = Color(0xFFE2E2E7),
    onAccentFill = Color(0xFF101012),
    liveStatus = LiveGreenDark,
    textPrimary = TextPrimaryDark,
    textSecondary = TextSecondaryDark,
    textTertiary = TextTertiaryDark,
    gridLine = Color(0x14FFFFFF),
    gridBreakLine = Color(0x26FFFFFF),
    todayColumnTint = Color(0x0BFFFFFF),
    divider = Color(0x18FFFFFF),
    error = ErrorDark,
    errorSoft = Color(0x29FF7575)
)

val LocalLiquidGlassColors = staticCompositionLocalOf { LightGlassColors }

val LocalLiquidGlassConfig = staticCompositionLocalOf {
    LiquidGlassConfig(
        mode = GlassEffectMode.AUTO,
        supportsHardwareBlur = false,
        liveBlurEnabled = false,
        backdropBlurRadius = 24.dp,
        navBlurRadius = 22.dp,
        statusDescription = "柔和玻璃材质"
    )
}

private val LiquidTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 21.sp,
        lineHeight = 27.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelMedium = TextStyle(
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium
    )
)

private val LightColorScheme = lightColorScheme(
    primary = BrandPrimaryLight,
    onPrimary = BrandOnPrimaryLight,
    primaryContainer = BrandPrimaryContainerLight,
    onPrimaryContainer = BrandOnPrimaryContainerLight,
    secondary = BrandSecondaryLight,
    onSecondary = BrandOnSecondaryLight,
    secondaryContainer = BrandSecondaryContainerLight,
    onSecondaryContainer = BrandOnSecondaryContainerLight,
    tertiary = BrandTertiaryLight,
    onTertiary = BrandOnTertiaryLight,
    tertiaryContainer = BrandTertiaryContainerLight,
    onTertiaryContainer = BrandOnTertiaryContainerLight,
    background = SurfaceLight,
    surface = SurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onBackground = TextPrimaryLight,
    onSurface = TextPrimaryLight,
    onSurfaceVariant = TextSecondaryLight,
    outlineVariant = OutlineLight,
    error = ErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight
)

private val DarkColorScheme = darkColorScheme(
    primary = BrandPrimaryDark,
    onPrimary = BrandOnPrimaryDark,
    primaryContainer = BrandPrimaryContainerDark,
    onPrimaryContainer = BrandOnPrimaryContainerDark,
    secondary = BrandSecondaryDark,
    onSecondary = BrandOnSecondaryDark,
    secondaryContainer = BrandSecondaryContainerDark,
    onSecondaryContainer = BrandOnSecondaryContainerDark,
    tertiary = BrandTertiaryDark,
    onTertiary = BrandOnTertiaryDark,
    tertiaryContainer = BrandTertiaryContainerDark,
    onTertiaryContainer = BrandOnTertiaryContainerDark,
    background = SurfaceDark,
    surface = SurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onBackground = TextPrimaryDark,
    onSurface = TextPrimaryDark,
    onSurfaceVariant = TextSecondaryDark,
    outlineVariant = OutlineDark,
    error = ErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

private fun resolveGlassConfig(context: Context, mode: GlassEffectMode): LiquidGlassConfig {
    val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val isLowRam = am?.isLowRamDevice == true
    val isPowerSave = pm?.isPowerSaveMode == true

    val liveBlur = when (mode) {
        GlassEffectMode.REDUCED -> false
        GlassEffectMode.ENHANCED -> supportsBlur
        GlassEffectMode.AUTO -> supportsBlur && !isLowRam && !isPowerSave
    }

    val desc = when {
        !supportsBlur -> "Android ${Build.VERSION.RELEASE} 自动降级为多层光学玻璃（无需硬件模糊）"
        mode == GlassEffectMode.REDUCED -> "轻盈省电模式：关闭实时背景模糊，保留弹性手势与高光玻璃质感"
        liveBlur -> "已启用硬件实时背景模糊、边缘高光与流体弹性交互"
        isPowerSave -> "检测到省电模式：自动降级为轻盈玻璃材质"
        isLowRam -> "检测到低内存设备：自动降级为轻盈玻璃材质"
        else -> "轻盈玻璃材质"
    }

    return LiquidGlassConfig(
        mode = mode,
        supportsHardwareBlur = supportsBlur,
        liveBlurEnabled = liveBlur,
        backdropBlurRadius = if (liveBlur) 26.dp else 0.dp,
        navBlurRadius = if (liveBlur) 22.dp else 0.dp,
        statusDescription = desc
    )
}

@Composable
fun MyCampusScheduleTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    glassEffectMode: GlassEffectMode = GlassEffectMode.AUTO,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val glassColors = if (useDark) DarkGlassColors else LightGlassColors
    val glassConfig = remember(context, glassEffectMode) {
        resolveGlassConfig(context, glassEffectMode)
    }

    CompositionLocalProvider(
        LocalIsDarkTheme provides useDark,
        LocalLiquidGlassColors provides glassColors,
        LocalLiquidGlassConfig provides glassConfig
    ) {
        MaterialTheme(
            colorScheme = if (useDark) DarkColorScheme else LightColorScheme,
            typography = LiquidTypography,
            content = content
        )
    }
}
