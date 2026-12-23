package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.unit.sp

private val base = Typography()

// Material's defaults space small text widely and set help texts at 12 sp. This app explains a lot
// in small text, in many scripts, so that text is larger and closer together.
val Typography = Typography(
    titleLarge = base.titleLarge.copy(letterSpacing = 0.sp),
    titleMedium = base.titleMedium.copy(letterSpacing = 0.sp),
    titleSmall = base.titleSmall.copy(fontSize = 15.sp, letterSpacing = 0.sp),
    bodyLarge = base.bodyLarge.copy(letterSpacing = 0.sp),
    bodyMedium = base.bodyMedium.copy(letterSpacing = 0.sp),
    bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
    labelLarge = base.labelLarge.copy(letterSpacing = 0.sp),
    labelMedium = base.labelMedium.copy(letterSpacing = 0.sp),
    labelSmall = base.labelSmall.copy(fontSize = 12.sp, letterSpacing = 0.sp)
)
