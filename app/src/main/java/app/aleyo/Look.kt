package app.aleyo

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The desktop app's colours. */
val LIGHT: ColorScheme = lightColorScheme(
    primary = Color(0xFF12706B), onPrimary = Color.White, primaryContainer = Color(0xFFBFE9E4), onPrimaryContainer = Color(0xFF06211F),
    secondaryContainer = Color(0xFFD5E6E7), onSecondaryContainer = Color(0xFF10292F),
    background = Color(0xFFE2EEEE), onBackground = Color(0xFF10292F), surface = Color(0xFFF6FBFB), onSurface = Color(0xFF10292F),
    surfaceVariant = Color(0xFFD9E8E9), onSurfaceVariant = Color(0xFF4B666C), outline = Color(0xFF84999D), outlineVariant = Color(0xFFC3D6D8),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6FBFB), surfaceContainer = Color(0xFFEFF6F6),
    surfaceContainerHigh = Color(0xFFE7F1F1), surfaceContainerHighest = Color(0xFFDFEBEC), error = Color(0xFFB23A2A), inversePrimary = Color(0xFF4CC9BD),
)
val DARK: ColorScheme = darkColorScheme(
    primary = Color(0xFF4CC9BD), onPrimary = Color(0xFF06211F), primaryContainer = Color(0xFF14504E), onPrimaryContainer = Color(0xFFC6F2EC),
    secondaryContainer = Color(0xFF1D373F), onSecondaryContainer = Color(0xFFE8F3F3),
    background = Color(0xFF08171C), onBackground = Color(0xFFE8F3F3), surface = Color(0xFF0F242B), onSurface = Color(0xFFE8F3F3),
    surfaceVariant = Color(0xFF1B343C), onSurfaceVariant = Color(0xFF98B1B5), outline = Color(0xFF6A868B), outlineVariant = Color(0xFF26424A),
    surfaceContainerLowest = Color(0xFF061216), surfaceContainerLow = Color(0xFF0F242B), surfaceContainer = Color(0xFF132A32),
    surfaceContainerHigh = Color(0xFF18313A), surfaceContainerHighest = Color(0xFF1F3942), error = Color(0xFFFF8F7D), inversePrimary = Color(0xFF12706B),
)
val PRIVATE: ColorScheme = DARK.copy(
    inversePrimary = Color(0xFF4A50A8), primary = Color(0xFFA9B2FF), onPrimary = Color(0xFF14163A), primaryContainer = Color(0xFF32376B), onPrimaryContainer = Color(0xFFE3E5FF),
    secondaryContainer = Color(0xFF2A2D50), background = Color(0xFF0F1024), surface = Color(0xFF181A33), surfaceVariant = Color(0xFF262948),
    onSurfaceVariant = Color(0xFFA5A9CC), outlineVariant = Color(0xFF33365A), surfaceContainerLowest = Color(0xFF0B0C1C),
    surfaceContainerLow = Color(0xFF181A33), surfaceContainer = Color(0xFF1D1F3B), surfaceContainerHigh = Color(0xFF232646), surfaceContainerHighest = Color(0xFF2A2D50),
)

/** Line icons on a 17 by 17 grid, as on the desktop. */
object Icons {
    private fun line(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 17f, 17f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.3f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    val menu = line("menu", "M3 5.5h11M3 11.500h11")
    val plus = line("plus", "M8.500 3.500v10M3.500 8.500h10")
    val close = line("close", "M4.500 4.500l8 8M12.500 4.500l-8 8")
    val back = line("back", "M10.500 3.500l-5 5 5 5")
    val forward = line("forward", "M6.500 3.500l5 5-5 5")
    val reload = line("reload", "M13.500 8.500a5 5 0 1 1-1.600-3.700M12.500 2.500v2.800h-2.800")
    val lock = line("lock", "M4.500 7.500h8v6h-8zM6 7.500v-2a2.500 2.500 0 0 1 5 0v2")
    val open = line("open", "M5.500 7.500v-2a2.500 2.500 0 0 1 4.800-1M4.500 7.500h8v6h-8z")
    val bookmark = line("bookmark", "M4.500 2.500h8v12l-4-3-4 3z")
    val clock = line("clock", "M8.500 2.500a6 6 0 1 1 0 12 6 6 0 0 1 0-12zM8.500 5v3.500l2.500 1.500")
    val moon = line("moon", "M13.500 10.200A5.800 5.800 0 1 1 7 2.600a4.600 4.600 0 0 0 6.500 7.600z")
    val find = line("find", "M7.500 3a4.500 4.500 0 1 1 0 9 4.500 4.500 0 0 1 0-9zM11 11l3 3")
    val share = line("share", "M8.500 10V2.500M5.500 5l3-2.500 3 2.500M4 8v6h9V8")
    val screen = line("screen", "M2.500 3.500h12v8h-12zM6 14h5")
    val settings = line("settings", "M2.500 5h6M12.500 5h2M2.500 12h2M8.500 12h6M10.500 3a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM6.500 10a2 2 0 1 1 0 4 2 2 0 0 1 0-4z")
    val trash = line("trash", "M3.500 5h10M6.500 5V3h4v2M5 5l.600 9h5.800L12 5")
    val up = line("up", "M4 10.500l4.500-4.500 4.500 4.500")
    val down = line("down", "M4 6.500l4.500 4.500 4.500-4.500")
    val load = line("load", "M8.500 2.500v8M5 7.500l3.500 3.500L12 7.500M3 14h11")
    val tick = line("tick", "M3.500 9l3.500 3.500 6.500-7.500")
    val shield = line("shield", "M8.500 2l5 2v4c0 3.500-2.200 5.700-5 7-2.800-1.300-5-3.500-5-7V4z")
    /** The sign of the app, drawn on a 64 by 64 grid. */
    val mark = ImageVector.Builder("mark", 24.dp, 24.dp, 52f, 52f).apply {
        addGroup(translationX = -8f, translationY = -6f)
        addPath(addPathNodes("M36 33A12 12 0 1 1 24 21C31 21 36 26 36 33V21M36 33C36 41 38 46 43.5 46C49 46 51 40 55 37"), stroke = SolidColor(Color.Black), strokeLineWidth = 5.5f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        addPath(addPathNodes("M45.5 20a4.5 4.5 0 1 1 9 0a4.5 4.5 0 1 1 -9 0"), fill = SolidColor(Color.Black))
        clearGroup()
    }.build()
}
