package com.personal.campus.schedule.ui.theme

import androidx.compose.ui.graphics.Color

// Original Material 3 Slate-Teal brand palette
val BrandPrimaryLight = Color(0xFF1B6B6B)
val BrandOnPrimaryLight = Color(0xFFFFFFFF)
val BrandPrimaryContainerLight = Color(0xFFD0ECEB)
val BrandOnPrimaryContainerLight = Color(0xFF002020)

val BrandSecondaryLight = Color(0xFF4A6363)
val BrandOnSecondaryLight = Color(0xFFFFFFFF)
val BrandSecondaryContainerLight = Color(0xFFCCE8E7)
val BrandOnSecondaryContainerLight = Color(0xFF051F1F)

val BrandTertiaryLight = Color(0xFF4B607C)
val BrandOnTertiaryLight = Color(0xFFFFFFFF)
val BrandTertiaryContainerLight = Color(0xFFD3E4FF)
val BrandOnTertiaryContainerLight = Color(0xFF041C35)

val SurfaceLight = Color(0xFFF7FAFA)
val SurfaceVariantLight = Color(0xFFE9F0F0)
val OutlineLight = Color(0xFFCBD5D5)

val BrandPrimaryDark = Color(0xFF83D5D4)
val BrandOnPrimaryDark = Color(0xFF003737)
val BrandPrimaryContainerDark = Color(0xFF004F50)
val BrandOnPrimaryContainerDark = Color(0xFFC2F0EF)

val BrandSecondaryDark = Color(0xFFB0CCCC)
val BrandOnSecondaryDark = Color(0xFF1B3535)
val BrandSecondaryContainerDark = Color(0xFF324B4B)
val BrandOnSecondaryContainerDark = Color(0xFFCCE8E7)

val BrandTertiaryDark = Color(0xFFB3C8E8)
val BrandOnTertiaryDark = Color(0xFF1C314B)
val BrandTertiaryContainerDark = Color(0xFF334863)
val BrandOnTertiaryContainerDark = Color(0xFFD3E4FF)

val SurfaceDark = Color(0xFF101415)
val SurfaceVariantDark = Color(0xFF1C2324)
val OutlineDark = Color(0xFF384445)

data class CourseSwatch(
    val name: String,
    val lightBg: Color,
    val lightText: Color,
    val darkBg: Color,
    val darkText: Color,
    val accent: Color
)

/**
 * 12 calm, low-saturation course card swatches with high legibility in both Light and Dark mode.
 */
val CoursePalettes: List<CourseSwatch> = listOf(
    CourseSwatch("青瓷", Color(0xFFDDF0EE), Color(0xFF124745), Color(0xFF1D3E3D), Color(0xFFC3ECE9), Color(0xFF2B8A88)),
    CourseSwatch("晴蓝", Color(0xFFDDEAF7), Color(0xFF163D63), Color(0xFF1D354D), Color(0xFFC8E2FA), Color(0xFF3A79B8)),
    CourseSwatch("苔绿", Color(0xFFE1F0E0), Color(0xFF1F4D26), Color(0xFF223D26), Color(0xFFC8EBC8), Color(0xFF478A4F)),
    CourseSwatch("暖杏", Color(0xFFF7E9D7), Color(0xFF5E3914), Color(0xFF47331E), Color(0xFFF5DABA), Color(0xFFB87836)),
    CourseSwatch("藕粉", Color(0xFFF5E1E6), Color(0xFF5E2031), Color(0xFF47232E), Color(0xFFF5CCD6), Color(0xFFB8546F)),
    CourseSwatch("藤紫", Color(0xFFE9E2F5), Color(0xFF3B2463), Color(0xFF312647), Color(0xFFDCCFF5), Color(0xFF7256B0)),
    CourseSwatch("淡黄", Color(0xFFF5F0D6), Color(0xFF544812), Color(0xFF423C1C), Color(0xFFEDE4B4), Color(0xFFA69032)),
    CourseSwatch("雾靛", Color(0xFFE1E5F5), Color(0xFF222E63), Color(0xFF252D4A), Color(0xFFCCD5F5), Color(0xFF5062B0)),
    CourseSwatch("珊瑚", Color(0xFFF7E4DC), Color(0xFF632B18), Color(0xFF4A281D), Color(0xFFF5CFC0), Color(0xFFC26444)),
    CourseSwatch("薄荷", Color(0xFFDCF2EC), Color(0xFF134D3F), Color(0xFF1B3F36), Color(0xFFBEECE0), Color(0xFF2E947A)),
    CourseSwatch("橄榄", Color(0xFFECF0DA), Color(0xFF3E4A16), Color(0xFF343B1E), Color(0xFFDDE6B5), Color(0xFF7C8F38)),
    CourseSwatch("云灰", Color(0xFFE8ECF0), Color(0xFF2D3842), Color(0xFF2A323A), Color(0xFFD4DDE6), Color(0xFF617385))
)

fun courseSwatchFor(index: Int): CourseSwatch {
    val safe = ((index % CoursePalettes.size) + CoursePalettes.size) % CoursePalettes.size
    return CoursePalettes[safe]
}
