package com.impulse.tamimi.tamimimerchandising.planogram.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Purple = Color(0xFFD0BCFF)
private val PurpleDark = Color(0xFF6650A4)

private val DarkColors = darkColorScheme(
    primary = Purple,
    onPrimary = Color(0xFF21005D),
    background = Color(0xFF0D0D0D),
    onBackground = Color(0xFFE6E1E5),
    surface = Color(0xFF131313),
    onSurface = Color(0xFFE6E1E5),
    surfaceVariant = Color(0xFF1C1B1F),
    onSurfaceVariant = Color(0xFFBFBAC2),
    outline = Color(0xFF3A383D)
)

private val LightColors = lightColorScheme(
    primary = PurpleDark,
    onPrimary = Color.White
)

/** The screens are designed dark, so dark is the default regardless of the system setting. */
@Composable
fun PlanogramTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
