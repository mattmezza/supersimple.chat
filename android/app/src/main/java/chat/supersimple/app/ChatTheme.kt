package chat.supersimple.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

@Composable
internal fun ChatTheme(theme: String, accent: String, content: @Composable () -> Unit) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val colors = when (accent) {
        "violet" -> 0xFF7142CC to 0xFFA580F9
        "ocean" -> 0xFF285FB5 to 0xFF8AAFFF
        "rose" -> 0xFFA63874 to 0xFFEC8CBC
        "forest" -> 0xFF287356 to 0xFF77CCA4
        "plum" -> 0xFF784398 to 0xFFC894E4
        "teal" -> 0xFF177077 to 0xFF7BCBD2
        "amber" -> 0xFF8D4B15 to 0xFFEBB57C
        "slate" -> 0xFF475A82 to 0xFFA7B9E2
        else -> 0xFF185BB4 to 0xFF93C9FD
    }
    val primary = Color(if (dark) colors.second else colors.first)
    val scheme = if (dark) darkColorScheme(
        primary = primary, onPrimary = Color(0xFF101F2C),
        primaryContainer = lerp(Color(0xFF223B52), primary, 0.18f), onPrimaryContainer = Color(0xFFEBF4FB),
        secondary = Color(0xFFB1CBDF), onSecondary = Color(0xFF142737),
        secondaryContainer = Color(0xFF223B52), onSecondaryContainer = Color(0xFFEBF4FB),
        tertiary = Color(0xFF77CCA4), onTertiary = Color(0xFF123228),
        background = Color(0xFF101F2C), onBackground = Color(0xFFEBF4FB),
        surface = Color(0xFF101F2C), onSurface = Color(0xFFEBF4FB),
        surfaceVariant = Color(0xFF1A3043), onSurfaceVariant = Color(0xFFBDD2E2),
        surfaceContainerLowest = Color(0xFF0B1924), surfaceContainerLow = Color(0xFF142737),
        surfaceContainer = Color(0xFF1A3043), surfaceContainerHigh = Color(0xFF223B52),
        surfaceContainerHighest = Color(0xFF2B4359),
        surfaceBright = Color(0xFF30495F), surfaceDim = Color(0xFF101F2C), surfaceTint = primary,
        inverseSurface = Color(0xFFEBF4FB), inverseOnSurface = Color(0xFF142D41), inversePrimary = Color(colors.first),
        outline = Color(0xFF7690A6), outlineVariant = Color(0xFF2B4359), error = Color(0xFFFF9CBC),
        onError = Color(0xFF570D31), errorContainer = Color(0xFF641635), onErrorContainer = Color(0xFFFFD9E5),
    ) else lightColorScheme(
        primary = primary, onPrimary = Color.White,
        primaryContainer = lerp(Color.White, primary, 0.12f), onPrimaryContainer = Color(0xFF142D41),
        secondary = Color(0xFF405D75), onSecondary = Color.White,
        secondaryContainer = Color(0xFFE7F0F5), onSecondaryContainer = Color(0xFF142D41),
        tertiary = Color(0xFF236347), onTertiary = Color.White,
        background = Color.White, onBackground = Color(0xFF142D41),
        surface = Color.White, onSurface = Color(0xFF142D41),
        surfaceVariant = Color(0xFFF2F7FA), onSurfaceVariant = Color(0xFF405D75),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF5F9FC),
        surfaceContainer = Color(0xFFF2F7FA), surfaceContainerHigh = Color(0xFFE7F0F5),
        surfaceContainerHighest = Color(0xFFDCE8EE),
        surfaceBright = Color.White, surfaceDim = Color(0xFFE1EBF2), surfaceTint = primary,
        inverseSurface = Color(0xFF223B52), inverseOnSurface = Color(0xFFEBF4FB), inversePrimary = Color(colors.second),
        outline = Color(0xFF678093), outlineVariant = Color(0xFFDCE8EE), error = Color(0xFFB92D5A),
        onError = Color.White, errorContainer = Color(0xFFFFDCE7), onErrorContainer = Color(0xFF671431),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
