package io.github.sinayanaik.expenses.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The web app's colours (css/app.css)
private val Light = lightColorScheme(
    primary = Color(0xFF1F6FEB), onPrimary = Color.White,
    background = Color(0xFFF6F7F9), onBackground = Color(0xFF1C2128),
    surface = Color(0xFFF6F7F9), onSurface = Color(0xFF1C2128), onSurfaceVariant = Color(0xFF5F6B7A),
    surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White,
    outline = Color(0xFF8C96A3), outlineVariant = Color(0xFFD8DEE4), error = Color(0xFFCF222E),
    secondaryContainer = Color(0xFFDDEBFF), onSecondaryContainer = Color(0xFF0A3E91),
    tertiaryContainer = Color(0xFFFFF3CD), onTertiaryContainer = Color(0xFF5C4300),
    inverseSurface = Color(0xFF1C2128), inverseOnSurface = Color(0xFFF6F7F9), inversePrimary = Color(0xFF8AB8FF),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF4493F8), onPrimary = Color(0xFF0D1117),
    background = Color(0xFF0D1117), onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF0D1117), onSurface = Color(0xFFE6EDF3), onSurfaceVariant = Color(0xFF8D96A0),
    surfaceContainerLow = Color(0xFF161B22), surfaceContainer = Color(0xFF161B22), surfaceContainerHigh = Color(0xFF161B22), surfaceContainerHighest = Color(0xFF161B22),
    outline = Color(0xFF6E7681), outlineVariant = Color(0xFF30363D), error = Color(0xFFF85149),
    secondaryContainer = Color(0xFF17345C), onSecondaryContainer = Color(0xFFCFE2FF),
    tertiaryContainer = Color(0xFF3B2E0B), onTertiaryContainer = Color(0xFFF2CC60),
    inverseSurface = Color(0xFFE6EDF3), inverseOnSurface = Color(0xFF0D1117), inversePrimary = Color(0xFF1F6FEB),
)

/** Money that came in. */
@Composable fun creditColor() = if (isSystemInDarkTheme()) Color(0xFF3FB950) else Color(0xFF1A7F37)
/** Nearly at the limit. For bars, always with words next to them. */
@Composable fun warningColor() = if (isSystemInDarkTheme()) Color(0xFFD29922) else Color(0xFFBF8700)

@Composable
fun ExpensesTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
