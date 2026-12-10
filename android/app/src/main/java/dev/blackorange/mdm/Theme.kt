package dev.blackorange.mdm

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Light = lightColorScheme(
    primary = Color(0xFF2457E6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE4FF),
    onPrimaryContainer = Color(0xFF001551),
    tertiary = Color(0xFF00696F),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB2C3FF),
    onPrimary = Color(0xFF002B8E),
    primaryContainer = Color(0xFF173DC4),
    onPrimaryContainer = Color(0xFFDCE4FF),
    tertiary = Color(0xFF4CD9E2),
)

/** The device's light or dark theme, and on Android 12+ the wallpaper's colours. */
@Composable
fun MdmTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, content = content)
}
