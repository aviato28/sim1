package app.nook.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.nook.R

@OptIn(ExperimentalTextApi::class)
private fun variable(resId: Int, weight: Int) = Font(
    resId = resId,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val NunitoFamily = FontFamily(
    variable(R.font.nunito, 400),
    variable(R.font.nunito, 600),
    variable(R.font.nunito, 700),
    variable(R.font.nunito, 800),
)

/** Used for the "Nook" wordmark only. */
val FrauncesFamily = FontFamily(variable(R.font.fraunces, 600))

val WordmarkStyle: TextStyle get() = TextStyle(
    fontFamily = FrauncesFamily,
    fontWeight = FontWeight.SemiBold,
    color = NookColors.Amber,
    fontSize = 18.sp,
    letterSpacing = 0.2.sp,
)

private fun style(size: Int, weight: Int, line: Int = size + 6) = TextStyle(
    fontFamily = NunitoFamily,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
)

val NookTypography = Typography(
    headlineLarge = style(32, 800, 38),
    headlineMedium = style(26, 800, 32),
    titleLarge = style(20, 700),
    titleMedium = style(16, 700),
    bodyLarge = style(16, 400),
    bodyMedium = style(14, 400),
    bodySmall = style(12, 600),
    labelLarge = style(15, 700),
    labelMedium = style(13, 600),
    labelSmall = style(11, 700, 14),
)
