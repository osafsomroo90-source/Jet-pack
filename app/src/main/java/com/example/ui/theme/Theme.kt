package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF5B9BFF),
    onPrimary = Color(0xFF00296B),
    primaryContainer = Color(0xFF003F9E),
    onPrimaryContainer = Color(0xFFD9E6FF),
    secondary = ParachuteCoral,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF6B1E0B),
    onSecondaryContainer = ParachuteCoralSoft,
    tertiary = AltitudeMint,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF044D2E),
    onTertiaryContainer = AltitudeMintSoft,
    background = StratosphereBackground,
    onBackground = CloudTextPrimary,
    surface = StratosphereSurface,
    onSurface = CloudTextPrimary,
    surfaceVariant = StratosphereSurfaceVariant,
    onSurfaceVariant = CloudTextSecondary,
    outline = OutlineDark
)

private val LightColorScheme = lightColorScheme(
    primary = SkyCobalt,
    onPrimary = Color.White,
    primaryContainer = SkyCobaltContainer,
    onPrimaryContainer = OnSkyCobaltContainer,
    secondary = ParachuteCoral,
    onSecondary = Color.White,
    secondaryContainer = ParachuteCoralSoft,
    onSecondaryContainer = OnParachuteCoralContainer,
    tertiary = AltitudeMint,
    onTertiary = Color.White,
    tertiaryContainer = AltitudeMintSoft,
    onTertiaryContainer = OnAltitudeMintContainer,
    background = MistBackground,
    onBackground = InkPrimary,
    surface = MistSurface,
    onSurface = InkPrimary,
    surfaceVariant = MistSurfaceVariant,
    onSurfaceVariant = InkSecondary,
    outline = OutlineLight
)

val JoyrideShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp)
)

@Composable
fun JoyrideTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = JoyrideTypography,
        shapes = JoyrideShapes,
        content = content
    )
}
