package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = MirrorPrimaryDark,
    onPrimary = MirrorOnPrimaryDark,
    primaryContainer = MirrorPrimaryContainerDark,
    onPrimaryContainer = MirrorOnPrimaryContainerDark,
    secondary = MirrorSecondaryDark,
    onSecondary = MirrorOnSecondaryDark,
    secondaryContainer = MirrorSecondaryContainerDark,
    onSecondaryContainer = MirrorOnSecondaryContainerDark,
    tertiary = MirrorTertiaryDark,
    onTertiary = MirrorOnTertiaryDark,
    tertiaryContainer = MirrorTertiaryContainerDark,
    onTertiaryContainer = MirrorOnTertiaryContainerDark,
    error = MirrorErrorDark,
    onError = MirrorOnErrorDark,
    errorContainer = MirrorErrorContainerDark,
    onErrorContainer = MirrorOnErrorContainerDark,
    background = MirrorBackgroundDark,
    onBackground = MirrorOnSurfaceDark,
    surface = MirrorSurfaceDark,
    onSurface = MirrorOnSurfaceDark,
    surfaceVariant = MirrorSurfaceVariantDark,
    onSurfaceVariant = MirrorOnSurfaceVariantDark,
    surfaceContainerLow = MirrorSurfaceContainerLowDark,
    surfaceContainer = MirrorSurfaceContainerDark,
    surfaceContainerHigh = MirrorSurfaceContainerHighDark,
    outline = MirrorOutlineDark,
    outlineVariant = MirrorOutlineVariantDark
)

private val LightColorScheme = lightColorScheme(
    primary = MirrorPrimaryLight,
    onPrimary = MirrorOnPrimaryLight,
    primaryContainer = MirrorPrimaryContainerLight,
    onPrimaryContainer = MirrorOnPrimaryContainerLight,
    secondary = MirrorSecondaryLight,
    onSecondary = MirrorOnSecondaryLight,
    secondaryContainer = MirrorSecondaryContainerLight,
    onSecondaryContainer = MirrorOnSecondaryContainerLight,
    tertiary = MirrorTertiaryLight,
    onTertiary = MirrorOnTertiaryLight,
    tertiaryContainer = MirrorTertiaryContainerLight,
    onTertiaryContainer = MirrorOnTertiaryContainerLight,
    error = MirrorErrorLight,
    onError = MirrorOnErrorLight,
    errorContainer = MirrorErrorContainerLight,
    onErrorContainer = MirrorOnErrorContainerLight,
    background = MirrorBackgroundLight,
    onBackground = MirrorOnSurfaceLight,
    surface = MirrorSurfaceLight,
    onSurface = MirrorOnSurfaceLight,
    surfaceVariant = MirrorSurfaceVariantLight,
    onSurfaceVariant = MirrorOnSurfaceVariantLight,
    surfaceContainerLow = MirrorSurfaceContainerLowLight,
    surfaceContainer = MirrorSurfaceContainerLight,
    surfaceContainerHigh = MirrorSurfaceContainerHighLight,
    outline = MirrorOutlineLight,
    outlineVariant = MirrorOutlineVariantLight
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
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
        typography = Typography
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colorScheme.background,
            contentColor = colorScheme.onBackground,
            content = content
        )
    }
}
