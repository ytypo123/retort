package app.reactiondrawer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val catalogColors = darkColorScheme(
    primary = Color(0xFF9ABDFF), onPrimary = Color(0xFF0A2344),
    primaryContainer = Color(0xFF263A56), onPrimaryContainer = Color(0xFFC8DCFF),
    secondary = Color(0xFFB3C1D3), onSecondary = Color(0xFF1C2C40),
    secondaryContainer = Color(0xFF293340), onSecondaryContainer = Color(0xFFD7E0EB),
    tertiary = Color(0xFFD9AC7C), tertiaryContainer = Color(0xFF403020), onTertiaryContainer = Color(0xFFF2CE9D),
    background = Color(0xFF101216), onBackground = Color(0xFFE4E8F0),
    surface = Color(0xFF181C22), onSurface = Color(0xFFE4E8F0),
    surfaceContainerLowest = Color(0xFF0C0E12), surfaceContainerLow = Color(0xFF15191F),
    surfaceContainer = Color(0xFF1B2027), surfaceContainerHigh = Color(0xFF222832),
    surfaceContainerHighest = Color(0xFF272D37),
    surfaceVariant = Color(0xFF222832), onSurfaceVariant = Color(0xFFBCC7D6),
    outline = Color(0xFF697788), outlineVariant = Color(0xFF343C47), surfaceTint = Color(0xFF9ABDFF)
)

@Composable
fun DrawerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = catalogColors,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(3.dp),
            medium = RoundedCornerShape(4.dp), large = RoundedCornerShape(5.dp), extraLarge = RoundedCornerShape(6.dp)
        )
    ) {
        CompositionLocalProvider(LocalContentColor provides catalogColors.onBackground, content = content)
    }
}

@Composable
internal fun selectedTagColors() = InputChipDefaults.inputChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedTrailingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
)

// Namespace colors make a mixed tag list easier to scan; the tag text also identifies each source.
@Composable
internal fun tagColor(tag: String): Color = when (tag.substringBefore(':', "").lowercase()) {
    "series", "character", "reaction", "mood", "emotion" -> Color(0xFFD0B5E8)
    "artist", "creator", "subject" -> Color(0xFFF1BA91)
    "source", "site", "animal" -> Color(0xFFA4CAD8)
    "format", "type" -> Color(0xFFB2C6DF)
    "kind" -> Color(0xFFC8BB9F)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

internal enum class Glyph(val path: String) {
    Drawer("M3 10 L5 4 H19 L21 10 V20 H3 Z M3 11 H8 L9 14 H15 L16 11 H21"),
    Menu("M3 6 H21 M3 12 H21 M3 18 H21"),
    Trash("M4 6 H20 M9 6 V3 H15 V6 M6 6 L7 21 H17 L18 6 M10 10 V17 M14 10 V17"),
    Folder("M3 6 H10 L12 8 H21 V19 H3 Z"),
    Inbox("M3 13 L7 5 H17 L21 13 V19 H3 Z M3 13 H8 L10 16 H14 L16 13 H21"),
    Down("M8 10 L12 14 L16 10"),
    Search("M16.5 16.5 L21 21 M18 10.5 A7.5 7.5 0 1 1 3 10.5 A7.5 7.5 0 1 1 18 10.5"),
    Filter("M3 7 H8 M12 7 H21 M8 4 V10 M3 17 H14 M18 17 H21 M15 14 V20"),
    More("M5 12 h.15 M12 12 h.15 M19 12 h.15"),
    Add("M12 5 V19 M5 12 H19"),
    Close("M6 6 L18 18 M18 6 L6 18"),
    Back("M20 12 H4 M4 12 L11 5 M4 12 L11 19"),
    Check("M4 12 L9 17 L20 6"),
    Tag("M3 4 H12 L21 13 L13 21 L3 11 Z M8 8 H8.15"),
    Share("M8 8 L12 4 L16 8 M12 4 V15 M6 12 H4 V21 H20 V12 H18"),
    Link("M10 13 L14 9 M8 15 L6 17 A3 3 0 0 1 2 13 L7 8 A4 4 0 0 1 13 8 M16 9 L18 7 A3 3 0 0 0 14 3 L9 8"),
    Photo("M3 4 H21 V20 H3 Z M3 16 L9 10 L16 18 M14 15 L17 12 L21 16 M16 8 H16.15"),
    Edit("M4 20 L5 15 L16 4 L20 8 L9 19 Z M14 6 L18 10"),
    Expand("M9 4 H4 V9 M15 4 H20 V9 M4 15 V20 H9 M20 15 V20 H15")
}

@Composable
internal fun Mark(glyph: Glyph, description: String? = null, modifier: Modifier = Modifier.size(24.dp), tint: Color = LocalContentColor.current) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.path).toPath() }
    Canvas(if (description == null) modifier else modifier.semantics { contentDescription = description }) {
        scale(size.width / 24f, size.height / 24f, androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(
                width = if (glyph == Glyph.More) 3.4f else 1.8f,
                cap = StrokeCap.Round, join = StrokeJoin.Round
            ))
        }
    }
}
