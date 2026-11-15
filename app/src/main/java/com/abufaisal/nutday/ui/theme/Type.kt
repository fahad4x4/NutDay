package com.abufaisal.nutday.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.abufaisal.nutday.R

val AntonFamily = FontFamily(Font(R.font.anton, FontWeight.Normal))
val TajawalFamily = FontFamily(Font(R.font.tajawal_bold, FontWeight.Bold))
val CaveatFamily = FontFamily(Font(R.font.caveat, FontWeight.Bold))

private val default = Typography()

val NutDayTypography = Typography(
    displayLarge = default.displayLarge.copy(fontFamily = AntonFamily, fontWeight = FontWeight.Normal, letterSpacing = 0.5.sp),
    displayMedium = default.displayMedium.copy(fontFamily = AntonFamily, fontWeight = FontWeight.Normal, letterSpacing = 0.4.sp),
    displaySmall = default.displaySmall.copy(fontFamily = AntonFamily, fontWeight = FontWeight.Normal, letterSpacing = 0.3.sp),
    headlineLarge = default.headlineLarge.copy(fontFamily = AntonFamily, fontWeight = FontWeight.Normal),
    headlineMedium = default.headlineMedium.copy(fontFamily = AntonFamily, fontWeight = FontWeight.Normal),
    headlineSmall = default.headlineSmall.copy(fontFamily = AntonFamily, fontWeight = FontWeight.Normal),
    titleLarge = default.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = default.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = default.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = default.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = default.labelMedium.copy(fontWeight = FontWeight.Medium),
    bodyLarge = default.bodyLarge.copy(lineHeight = 24.sp),
    bodyMedium = default.bodyMedium.copy(lineHeight = 21.sp),
)

val ScriptAccentStyle = TextStyle(
    fontFamily = CaveatFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 34.sp,
)
