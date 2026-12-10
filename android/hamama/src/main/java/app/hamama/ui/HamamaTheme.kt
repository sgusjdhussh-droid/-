package app.hamama.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Hamama identity: warm violet, generous radii, calm typography.
 * Same palette as the web client so the two feel like one product.
 */
private val Violet = Color(0xFF6D28D9)
private val VioletDeep = Color(0xFF5B21B6)
private val VioletSoft = Color(0xFFF5F3FF)
private val Lavender = Color(0xFFC4B5FD)
private val Ink = Color(0xFF1F1730)
private val Paper = Color(0xFFF4F1FB)

private val LightColors = lightColorScheme(
    primary = Violet,
    onPrimary = Color.White,
    primaryContainer = VioletSoft,
    onPrimaryContainer = VioletDeep,
    secondary = Color(0xFF8B5CF6),
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = VioletSoft,
    onSurfaceVariant = Color(0xFF4B4459),
    outline = Color(0xFFE7E2F3),
    error = Color(0xFFB42318),
)

private val DarkColors = darkColorScheme(
    primary = Lavender,
    onPrimary = Color(0xFF231046),
    primaryContainer = Color(0xFF3A1D6E),
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = Color(0xFFA78BFA),
    background = Color(0xFF120E1E),
    onBackground = Color(0xFFEDE9FE),
    surface = Color(0xFF1B1529),
    onSurface = Color(0xFFEDE9FE),
    surfaceVariant = Color(0xFF2A2140),
    onSurfaceVariant = Color(0xFFC9C0DC),
    outline = Color(0xFF3B3057),
    error = Color(0xFFFCA5A5),
)

/** RTL-friendly, slightly loose line height for Arabic. */
private val HamamaTypography = Typography(
    headlineMedium = TextStyle(fontSize = 27.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 19.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.5.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun HamamaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = HamamaTypography,
        content = content,
    )
}
