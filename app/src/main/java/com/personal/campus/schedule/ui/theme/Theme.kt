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
    // Atmospheric background base & luminous light orbs
    val canvasTop: Color,
    val canvasMid: Color,
    val canvasBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    // Glass surface layers (top-left -> bottom-right vertical/diagonal frost gradients)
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
    val navActivePillTop: Color,
    val navActivePillBottom: Color,
    // Specular rim borders & optical refraction sheen
    val borderTopLeft: Color,
    val borderMiddle: Color,
    val borderBottomRight: Color,
    val topSheen: Color,
    val refractionGlow: Color,
    val shadowColor: Color,
    // Semantic & typography accents
    val accent: Color,
    val accentSoft: Color,
    val accentSecondary: Color,
    val accentFillStart: Color,
    val accentFillEnd: Color,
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
    canvasTop = Color(0xFFF3F7FD),
    canvasMid = Color(0xFFEDF3FA),
    canvasBottom = Color(0xFFF4F7FC),
    orbPrimary = Color(0x6692CBFF),
    orbSecondary = Color(0x5289E3DF),
    orbTertiary = Color(0x47C5B9FF),
    elevatedFillTop = Color(0xD9FFFFFF),
    elevatedFillBottom = Color(0xB8F1F7FF),
    cardFillTop = Color(0xC9FFFFFF),
    cardFillBottom = Color(0xA6F4F9FF),
    chipFillTop = Color(0xC4FFFFFF),
    chipFillBottom = Color(0x9CEBF4FF),
    sheetFillTop = Color(0xF7F9FCFF),
    sheetFillBottom = Color(0xF0EEF5FD),
    navPillFillTop = Color(0xD6FFFFFF),
    navPillFillBottom = Color(0xB5EEF5FF),
    navActivePillTop = Color(0x301484E6),
    navActivePillBottom = Color(0x1A1CA3B5),
    borderTopLeft = Color(0xF5FFFFFF),
    borderMiddle = Color(0x88FFFFFF),
    borderBottomRight = Color(0x5293B4D9),
    topSheen = Color(0x80FFFFFF),
    refractionGlow = Color(0x286AC2FF),
    shadowColor = Color(0x1C17395C),
    accent = BrandPrimaryLight,
    accentSoft = Color(0x220E74C8),
    accentSecondary = BrandSecondaryLight,
    accentFillStart = Color(0xFF0E74C8),
    accentFillEnd = Color(0xFF15848F),
    textPrimary = TextPrimaryLight,
    textSecondary = TextSecondaryLight,
    textTertiary = TextTertiaryLight,
    gridLine = Color(0x13173252),
    gridBreakLine = Color(0x24173252),
    todayColumnTint = Color(0x100E74C8),
    divider = Color(0x17173252),
    error = ErrorLight,
    errorSoft = Color(0x1FD14343)
)

private val DarkGlassColors = LiquidGlassColors(
    isDark = true,
    canvasTop = Color(0xFF09101C),
    canvasMid = Color(0xFF0C1524),
    canvasBottom = Color(0xFF0A111D),
    orbPrimary = Color(0x591B62AD),
    orbSecondary = Color(0x47126E78),
    orbTertiary = Color(0x4243388F),
    elevatedFillTop = Color(0xCF1E2C42),
    elevatedFillBottom = Color(0xB3131D2E),
    cardFillTop = Color(0xB81B273B),
    cardFillBottom = Color(0x99121B2B),
    chipFillTop = Color(0xAD24344D),
    chipFillBottom = Color(0x8C172336),
    sheetFillTop = Color(0xF5151F2E),
    sheetFillBottom = Color(0xF00F1725),
    navPillFillTop = Color(0xCC1E2D44),
    navPillFillBottom = Color(0xB0121C2D),
    navActivePillTop = Color(0x3D63BDFF),
    navActivePillBottom = Color(0x245ED4DC),
    borderTopLeft = Color(0x48FFFFFF),
    borderMiddle = Color(0x22B8DDFF),
    borderBottomRight = Color(0x12FFFFFF),
    topSheen = Color(0x1FFFFFFF),
    refractionGlow = Color(0x245BC0FF),
    shadowColor = Color(0x66000000),
    accent = BrandPrimaryDark,
    accentSoft = Color(0x2963BDFF),
    accentSecondary = BrandSecondaryDark,
    accentFillStart = Color(0xFF1A78D4),
    accentFillEnd = Color(0xFF15909E),
    textPrimary = TextPrimaryDark,
    textSecondary = TextSecondaryDark,
    textTertiary = TextTertiaryDark,
    gridLine = Color(0x14D8E8FF),
    gridBreakLine = Color(0x29D8E8FF),
    todayColumnTint = Color(0x1463BDFF),
    divider = Color(0x1AD8E8FF),
    error = ErrorDark,
    errorSoft = Color(0x2BFF7B7B)
)

val LocalLiquidGlassColors = staticCompositionLocalOf { LightGlassColors }

val LocalLiquidGlassConfig = staticCompositionLocalOf {
    LiquidGlassConfig(
        mode = GlassEffectMode.AUTO,
        supportsHardwareBlur = false,
        liveBlurEnabled = false,
        backdropBlurRadius = 24.dp,
        navBlurRadius = 20.dp,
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
        mode == GlassEffectMode.REDUCED -> "已切换省电模式：关闭实时背景模糊，保留多层高光玻璃质感"
        liveBlur -> "已启用硬件实时背景模糊与多层边缘高光折射"
        isPowerSave -> "检测到省电模式：自动降级为轻盈玻璃材质"
        isLowRam -> "检测到低内存设备：自动降级为轻盈玻璃材质"
        else -> "轻盈玻璃材质"
    }

    return LiquidGlassConfig(
        mode = mode,
        supportsHardwareBlur = supportsBlur,
        liveBlurEnabled = liveBlur,
        backdropBlurRadius = if (liveBlur) 26.dp else 0.dp,
        navBlurRadius = if (liveBlur) 18.dp else 0.dp,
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
