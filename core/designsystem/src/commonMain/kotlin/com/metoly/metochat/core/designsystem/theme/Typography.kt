@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.manrope_bold
import com.metoly.metochat.core.designsystem.resources.manrope_medium
import com.metoly.metochat.core.designsystem.resources.manrope_regular
import com.metoly.metochat.core.designsystem.resources.manrope_semibold
import org.jetbrains.compose.resources.Font

/**
 * Manrope (Google Fonts, SIL OFL 1.1 — see `core/designsystem/licenses/Manrope-OFL.txt`),
 * bundled as static weights so it renders identically on Android, iOS and desktop.
 */
@Composable
internal fun manropeFontFamily(): FontFamily = FontFamily(
    Font(Res.font.manrope_regular, FontWeight.Normal),
    Font(Res.font.manrope_medium, FontWeight.Medium),
    Font(Res.font.manrope_semibold, FontWeight.SemiBold),
    Font(Res.font.manrope_bold, FontWeight.Bold),
)

/**
 * MetoChat type scale: Manrope everywhere.
 *
 * Body, label and title medium/small values follow the WrapChat reference. Its 64sp bold hero
 * title is mapped to [Typography.displayLarge] instead of `titleLarge`, because Material 3
 * components (top app bars, dialogs, …) use `titleLarge` and would break at that size.
 * Styles are derived with `copy` so Material's platform text defaults are preserved.
 */
@Composable
internal fun metoTypography(): Typography {
    val manrope = manropeFontFamily()
    return remember(manrope) {
        val base = Typography()
        Typography(
            displayLarge = base.displayLarge.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Bold,
                fontSize = 64.sp,
                lineHeight = 68.sp,
                letterSpacing = 0.sp,
            ),
            displayMedium = base.displayMedium.copy(fontFamily = manrope, fontWeight = FontWeight.Bold),
            displaySmall = base.displaySmall.copy(fontFamily = manrope, fontWeight = FontWeight.Bold),
            headlineLarge = base.headlineLarge.copy(fontFamily = manrope, fontWeight = FontWeight.SemiBold),
            headlineMedium = base.headlineMedium.copy(fontFamily = manrope, fontWeight = FontWeight.SemiBold),
            headlineSmall = base.headlineSmall.copy(fontFamily = manrope, fontWeight = FontWeight.SemiBold),
            titleLarge = base.titleLarge.copy(fontFamily = manrope, fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Normal,
                fontSize = 20.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.sp,
            ),
            titleSmall = base.titleSmall.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Normal,
                fontSize = 18.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.sp,
            ),
            bodyLarge = base.bodyLarge.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.5.sp,
            ),
            bodyMedium = base.bodyMedium.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.5.sp,
            ),
            bodySmall = base.bodySmall.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.5.sp,
            ),
            labelLarge = base.labelLarge.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.5.sp,
            ),
            labelMedium = base.labelMedium.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.5.sp,
            ),
            labelSmall = base.labelSmall.copy(
                fontFamily = manrope,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.5.sp,
            ),
        )
    }
}
