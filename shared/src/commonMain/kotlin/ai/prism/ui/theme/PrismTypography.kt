package ai.prism.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Base = Typography()

internal val PrismTypography = Base.copy(
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.Bold, fontSize = 52.sp, lineHeight = 58.sp, letterSpacing = (-1.8).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 25.sp),
    bodyMedium = Base.bodyMedium.copy(lineHeight = 22.sp),
    labelSmall = Base.labelSmall.copy(fontSize = 12.sp, letterSpacing = 0.15.sp),
    labelMedium = Base.labelMedium.copy(fontSize = 12.sp, letterSpacing = 0.2.sp),
)
