package com.personal.campus.schedule.ui.theme

import androidx.compose.ui.graphics.Color

// =========================================================================
// Liquid Glass Brand Palette — Glacial Sky (Light) & Midnight Aurora (Dark)
// =========================================================================

// Light Mode Core
val BrandPrimaryLight = Color(0xFF0E74C8)
val BrandOnPrimaryLight = Color(0xFFFFFFFF)
val BrandPrimaryContainerLight = Color(0xFFD9EEFF)
val BrandOnPrimaryContainerLight = Color(0xFF082E52)

val BrandSecondaryLight = Color(0xFF15848F)
val BrandOnSecondaryLight = Color(0xFFFFFFFF)
val BrandSecondaryContainerLight = Color(0xFFD4F0F2)
val BrandOnSecondaryContainerLight = Color(0xFF07343A)

val BrandTertiaryLight = Color(0xFF5D62B8)
val BrandOnTertiaryLight = Color(0xFFFFFFFF)
val BrandTertiaryContainerLight = Color(0xFFE4E5FF)
val BrandOnTertiaryContainerLight = Color(0xFF1E2257)

val SurfaceLight = Color(0xFFF2F6FC)
val SurfaceVariantLight = Color(0xFFE7EFF9)
val OutlineLight = Color(0xFFC5D5E8)
val TextPrimaryLight = Color(0xFF111C2D)
val TextSecondaryLight = Color(0xFF56677F)
val TextTertiaryLight = Color(0xFF8393AA)

// Dark Mode Core
val BrandPrimaryDark = Color(0xFF63BDFF)
val BrandOnPrimaryDark = Color(0xFF002A4B)
val BrandPrimaryContainerDark = Color(0xFF123B5E)
val BrandOnPrimaryContainerDark = Color(0xFFD2ECFF)

val BrandSecondaryDark = Color(0xFF5ED4DC)
val BrandOnSecondaryDark = Color(0xFF003238)
val BrandSecondaryContainerDark = Color(0xFF103F46)
val BrandOnSecondaryContainerDark = Color(0xFFC9F5F8)

val BrandTertiaryDark = Color(0xFFA9B2FF)
val BrandOnTertiaryDark = Color(0xFF1D2264)
val BrandTertiaryContainerDark = Color(0xFF2B316B)
val BrandOnTertiaryContainerDark = Color(0xFFE2E5FF)

val SurfaceDark = Color(0xFF0A101B)
val SurfaceVariantDark = Color(0xFF141E2E)
val OutlineDark = Color(0xFF2C3B52)
val TextPrimaryDark = Color(0xFFECF3FC)
val TextSecondaryDark = Color(0xFF96A7C0)
val TextTertiaryDark = Color(0xFF65768F)

val ErrorLight = Color(0xFFD14343)
val ErrorContainerLight = Color(0xFFFCE4E4)
val OnErrorContainerLight = Color(0xFF6E1616)

val ErrorDark = Color(0xFFFF7B7B)
val ErrorContainerDark = Color(0xFF471B20)
val OnErrorContainerDark = Color(0xFFFFD6D6)

data class CourseSwatch(
    val name: String,
    val lightBg: Color,
    val lightText: Color,
    val darkBg: Color,
    val darkText: Color,
    val accent: Color
)

/**
 * 12 refined, low-saturation glass-friendly course palettes designed to look luminous and calm
 * over translucent frosted surfaces in both Light and Dark mode.
 */
val CoursePalettes: List<CourseSwatch> = listOf(
    CourseSwatch("冰川蓝", Color(0xFFD9ECFA), Color(0xFF0E3C61), Color(0xFF1B3A54), Color(0xFFCDE7FF), Color(0xFF2E85CC)),
    CourseSwatch("海雾青", Color(0xFFD6F0EE), Color(0xFF0E4544), Color(0xFF183D3F), Color(0xFFC4F0EC), Color(0xFF21918C)),
    CourseSwatch("松烟绿", Color(0xFFDCF0DF), Color(0xFF1B4A27), Color(0xFF1F3E28), Color(0xFFC9EED0), Color(0xFF3C8F50)),
    CourseSwatch("暖杏蜜", Color(0xFFF8E8D4), Color(0xFF5D3812), Color(0xFF4A331C), Color(0xFFF8DCBA), Color(0xFFC48035)),
    CourseSwatch("霞樱粉", Color(0xFFF6DFE7), Color(0xFF5E1F36), Color(0xFF4A2231), Color(0xFFF9CDE0), Color(0xFFC25378)),
    CourseSwatch("星藤紫", Color(0xFFE7E1F8), Color(0xFF362266), Color(0xFF2E264C), Color(0xFFDFD5FA), Color(0xFF7557BD)),
    CourseSwatch("柔麦黄", Color(0xFFF5EED2), Color(0xFF544610), Color(0xFF443C1B), Color(0xFFF0E4B2), Color(0xFFB3982D)),
    CourseSwatch("晴靛蓝", Color(0xFFDFE4F8), Color(0xFF1E2D68), Color(0xFF222D4E), Color(0xFFCFD8FA), Color(0xFF4E65BD)),
    CourseSwatch("陶珊瑚", Color(0xFFF7E2DA), Color(0xFF632A16), Color(0xFF4D271C), Color(0xFFF8CFC0), Color(0xFFC96542)),
    CourseSwatch("青柠薄荷", Color(0xFFD7F2EA), Color(0xFF0E4C3E), Color(0xFF174037), Color(0xFFBEF2E2), Color(0xFF26997B)),
    CourseSwatch("苔原橄榄", Color(0xFFEAEFD7), Color(0xFF3D4A14), Color(0xFF353D1C), Color(0xFFDFE8B4), Color(0xFF7F9434)),
    CourseSwatch("云母灰", Color(0xFFE5EAF2), Color(0xFF273546), Color(0xFF283240), Color(0xFFD5DFEB), Color(0xFF61758C))
)

fun courseSwatchFor(index: Int): CourseSwatch {
    val safe = ((index % CoursePalettes.size) + CoursePalettes.size) % CoursePalettes.size
    return CoursePalettes[safe]
}
