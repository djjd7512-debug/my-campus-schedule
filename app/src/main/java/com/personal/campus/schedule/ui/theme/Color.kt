package com.personal.campus.schedule.ui.theme

import androidx.compose.ui.graphics.Color

// =========================================================================
// Neutral Liquid Glass Brand Palette
// Light: Translucent Milky White over Pearl Canvas
// Dark:  Smoked Neutral Charcoal Glass over Obsidian Black Canvas
// =========================================================================

// Light Mode Core (Crisp Neutral Monochrome + Minimal Accent)
val BrandPrimaryLight = Color(0xFF18181B)
val BrandOnPrimaryLight = Color(0xFFFFFFFF)
val BrandPrimaryContainerLight = Color(0xFFE8E8EE)
val BrandOnPrimaryContainerLight = Color(0xFF141416)

val BrandSecondaryLight = Color(0xFF52525B)
val BrandOnSecondaryLight = Color(0xFFFFFFFF)
val BrandSecondaryContainerLight = Color(0xFFECECF0)
val BrandOnSecondaryContainerLight = Color(0xFF27272A)

val BrandTertiaryLight = Color(0xFF3F6280)
val BrandOnTertiaryLight = Color(0xFFFFFFFF)
val BrandTertiaryContainerLight = Color(0xFFE5ECF2)
val BrandOnTertiaryContainerLight = Color(0xFF1A2C3D)

val SurfaceLight = Color(0xFFF5F5F7)
val SurfaceVariantLight = Color(0xFFEBEBEF)
val OutlineLight = Color(0xFFD4D4DC)
val TextPrimaryLight = Color(0xFF121215)
val TextSecondaryLight = Color(0xFF63636B)
val TextTertiaryLight = Color(0xFF94949E)

// Dark Mode Core (Pure Black + Smoked Neutral Charcoal)
val BrandPrimaryDark = Color(0xFFF4F4F6)
val BrandOnPrimaryDark = Color(0xFF0E0E10)
val BrandPrimaryContainerDark = Color(0xFF26262A)
val BrandOnPrimaryContainerDark = Color(0xFFF4F4F6)

val BrandSecondaryDark = Color(0xFFA1A1AA)
val BrandOnSecondaryDark = Color(0xFF141417)
val BrandSecondaryContainerDark = Color(0xFF232327)
val BrandOnSecondaryContainerDark = Color(0xFFE4E4E8)

val BrandTertiaryDark = Color(0xFF9BB4CC)
val BrandOnTertiaryDark = Color(0xFF14212E)
val BrandTertiaryContainerDark = Color(0xFF242E38)
val BrandOnTertiaryContainerDark = Color(0xFFD9E5F0)

val SurfaceDark = Color(0xFF000000)
val SurfaceVariantDark = Color(0xFF161618)
val OutlineDark = Color(0xFF2C2C30)
val TextPrimaryDark = Color(0xFFF5F5F7)
val TextSecondaryDark = Color(0xFF9898A0)
val TextTertiaryDark = Color(0xFF63636B)

// Restrained Semantic Tints
val LiveGreenLight = Color(0xFF1E8E5A)
val LiveGreenDark = Color(0xFF4ADE96)

val ErrorLight = Color(0xFFD14343)
val ErrorContainerLight = Color(0xFFFCE6E6)
val OnErrorContainerLight = Color(0xFF6E1616)

val ErrorDark = Color(0xFFFF7575)
val ErrorContainerDark = Color(0xFF3E191D)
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
 * 12 refined, low-saturation course palettes whose gentle hues naturally shine through
 * neutral smoked-gray (Dark) and milky-white (Light) glass surfaces.
 */
val CoursePalettes: List<CourseSwatch> = listOf(
    CourseSwatch("晴雾蓝", Color(0xFFDFECFA), Color(0xFF183A5A), Color(0xFF1D2F42), Color(0xFFD2E7FC), Color(0xFF4A8CC7)),
    CourseSwatch("青玉雾", Color(0xFFDAF0EC), Color(0xFF15443F), Color(0xFF1A3332), Color(0xFFC8EFEA), Color(0xFF35948A)),
    CourseSwatch("松烟绿", Color(0xFFE0F0DF), Color(0xFF1F4A28), Color(0xFF1E3323), Color(0xFFCDEEC9), Color(0xFF4D9458)),
    CourseSwatch("暖杏蜜", Color(0xFFF8EAD6), Color(0xFF5A3916), Color(0xFF3C2B1A), Color(0xFFF6DFC2), Color(0xFFC48640)),
    CourseSwatch("霞樱粉", Color(0xFFF6E2E8), Color(0xFF5C2236), Color(0xFF3D212B), Color(0xFFF6D0DC), Color(0xFFC25E7F)),
    CourseSwatch("星藤紫", Color(0xFFEAE3F7), Color(0xFF3A2563), Color(0xFF2B2440), Color(0xFFE0D7FA), Color(0xFF7D62BD)),
    CourseSwatch("柔麦黄", Color(0xFFF5EED6), Color(0xFF524414), Color(0xFF38321A), Color(0xFFEDE3B9), Color(0xFFB59B38)),
    CourseSwatch("靛岚蓝", Color(0xFFE2E6F7), Color(0xFF233063), Color(0xFF232A42), Color(0xFFD3DBFA), Color(0xFF5B70BD)),
    CourseSwatch("陶珊瑚", Color(0xFFF7E4DC), Color(0xFF5E2B19), Color(0xFF3E241C), Color(0xFFF6D3C5), Color(0xFFC76E4C)),
    CourseSwatch("薄荷霜", Color(0xFFDBF2EA), Color(0xFF144A3D), Color(0xFF19362F), Color(0xFFC4F0E2), Color(0xFF36997E)),
    CourseSwatch("苔原绿", Color(0xFFECEFD9), Color(0xFF3E4A18), Color(0xFF2E341C), Color(0xFFE0E8BC), Color(0xFF83963E)),
    CourseSwatch("烟云灰", Color(0xFFE9EBF0), Color(0xFF2D3138), Color(0xFF26282E), Color(0xFFDADCE2), Color(0xFF747985))
)

fun courseSwatchFor(index: Int): CourseSwatch {
    val safe = ((index % CoursePalettes.size) + CoursePalettes.size) % CoursePalettes.size
    return CoursePalettes[safe]
}
