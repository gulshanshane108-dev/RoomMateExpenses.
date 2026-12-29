package com.roommate.expenses.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared bold multi-colour palette used across every screen. */
object AppColors {
    val Violet = Color(0xFF6C4AB6)
    val Indigo = Color(0xFF4F46E5)
    val Teal = Color(0xFF0EA5A4)
    val Coral = Color(0xFFFF6B6B)
    val Amber = Color(0xFFF59E0B)
    val Sky = Color(0xFF0EA5E9)
    val Pink = Color(0xFFEC4899)

    val Background = Color(0xFFF6F4FF)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceSoft = Color(0xFFF1ECFB)
    val Border = Color(0xFFE7E1F6)
    val Ink = Color(0xFF1E1B2E)
    val Muted = Color(0xFF6B6480)

    val Success = Color(0xFF178A50)
    val SuccessSoft = Color(0xFFE4F6EC)
    val Warning = Color(0xFF9A5B00)
    val WarningSoft = Color(0xFFFFF3DF)
    val Danger = Color(0xFFD92D20)
    val DangerSoft = Color(0xFFFDE8E8)
}

/** Gradient pairs for headers, hero cards and primary buttons. */
val BrandGradient = listOf(Color(0xFF6C4AB6), Color(0xFF4F46E5))
val HomeGradient = listOf(Color(0xFFFF7A6B), Color(0xFFEC4899))
val RoomGradient = listOf(Color(0xFF4F46E5), Color(0xFF7C3AED))
val SplitGradient = listOf(Color(0xFFEC4899), Color(0xFF7C3AED))
val DailyGradient = listOf(Color(0xFF0EA5A4), Color(0xFF0EA5E9))
val ProfileGradient = listOf(Color(0xFF0EA5E9), Color(0xFF4F46E5))
val CoralAmberGradient = listOf(Color(0xFFFF6B6B), Color(0xFFF59E0B))
val TealSkyGradient = listOf(Color(0xFF0EA5A4), Color(0xFF0EA5E9))
val PinkVioletGradient = listOf(Color(0xFFEC4899), Color(0xFF8B5CF6))
val IndigoVioletGradient = listOf(Color(0xFF4F46E5), Color(0xFF7C3AED))
val VioletPinkGradient = listOf(Color(0xFF7C3AED), Color(0xFFEC4899))
val SkyIndigoGradient = listOf(Color(0xFF0EA5E9), Color(0xFF4F46E5))

val AccentGradients: List<List<Color>> = listOf(
    TealSkyGradient,
    IndigoVioletGradient,
    PinkVioletGradient,
    CoralAmberGradient,
    VioletPinkGradient,
    SkyIndigoGradient
)

val PiePalette: List<Color> = listOf(
    Color(0xFF4F46E5),
    Color(0xFF0EA5A4),
    Color(0xFFFF6B6B),
    Color(0xFFF59E0B),
    Color(0xFF0EA5E9),
    Color(0xFFEC4899),
    Color(0xFF7C3AED)
)

fun categoryColor(category: String): Color = when (category.trim().lowercase()) {
    "food" -> AppColors.Coral
    "rent" -> AppColors.Indigo
    "bills" -> AppColors.Amber
    "travel" -> AppColors.Sky
    "shopping" -> AppColors.Pink
    "groceries" -> AppColors.Teal
    "entertainment" -> Color(0xFF8B5CF6)
    "health" -> AppColors.Success
    else -> AppColors.Violet
}

fun accentFor(key: String): List<Color> =
    AccentGradients[(key.hashCode() and 0x7fffffff) % AccentGradients.size]

@Composable
fun RoomTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = AppColors.Violet,
            onPrimary = Color.White,
            primaryContainer = AppColors.SurfaceSoft,
            onPrimaryContainer = AppColors.Ink,
            secondary = AppColors.Indigo,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFE9E7FF),
            onSecondaryContainer = AppColors.Ink,
            tertiary = AppColors.Teal,
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFDDF5F4),
            onTertiaryContainer = AppColors.Ink,
            background = AppColors.Background,
            onBackground = AppColors.Ink,
            surface = Color.White,
            onSurface = AppColors.Ink,
            surfaceVariant = AppColors.SurfaceSoft,
            onSurfaceVariant = AppColors.Muted,
            surfaceTint = Color.Transparent,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color.White,
            surfaceContainerHigh = Color.White,
            surfaceContainerHighest = Color.White,
            outline = Color(0xFFC9BFE4),
            outlineVariant = AppColors.Border,
            error = AppColors.Danger,
            onError = Color.White,
            errorContainer = AppColors.DangerSoft,
            onErrorContainer = AppColors.Danger
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(12.dp),
            small = RoundedCornerShape(14.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(24.dp)
        ),
        content = content
    )
}

/** Rounded card filled with a two-colour gradient and subtle decorative circles. */
@Composable
fun GradientCard(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    contentPadding: PaddingValues = PaddingValues(18.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(4.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(colors))
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.12f),
                radius = size.minDimension * 0.62f,
                center = Offset(size.width * 0.96f, size.height * 0.02f)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                radius = size.minDimension * 0.42f,
                center = Offset(size.width * 0.08f, size.height * 1.06f)
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}

/** Pill-shaped gradient primary button with white content. */
@Composable
fun GradientButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: List<Color> = BrandGradient,
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    height: Dp = 46.dp,
    content: @Composable RowScope.() -> Unit
) {
    val brush = if (enabled) {
        Brush.horizontalGradient(colors)
    } else {
        Brush.horizontalGradient(listOf(Color(0xFFC9C3D9), Color(0xFFDDD8EA)))
    }
    Box(
        modifier
            .height(height)
            .clip(shape)
            .background(brush)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Row(
                Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

/** White card with a soft lavender outline used for lists and forms. */
@Composable
fun SoftCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    containerColor: Color = Color.White,
    borderColor: Color = AppColors.Border,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier,
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/** Selectable section chip: gradient when selected, white with border otherwise. */
@Composable
fun PillChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    colors: List<Color> = BrandGradient
) {
    val shape = RoundedCornerShape(50)
    val base = modifier.clip(shape)
    Box(
        modifier = if (selected) {
            base.background(Brush.horizontalGradient(colors)).clickable(onClick = onClick)
        } else {
            base.background(Color.White).border(1.dp, AppColors.Border, shape).clickable(onClick = onClick)
        },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            color = if (selected) Color.White else AppColors.Muted,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

fun initialsOf(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

/** Round initials avatar filled with a gradient picked from the name. */
@Composable
fun InitialsAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    colors: List<Color>? = null,
    textColor: Color = Color.White
) {
    val palette = colors ?: accentFor(name.ifBlank { "?" })
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(palette)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initialsOf(name),
            color = textColor,
            fontWeight = FontWeight.ExtraBold,
            fontSize = (size.value * 0.36f).sp,
            maxLines = 1
        )
    }
}

/** Small circular gradient badge holding a Material icon. */
@Composable
fun IconCircle(
    icon: ImageVector,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color = Color.White
) {
    Box(
        modifier.size(size).clip(CircleShape).background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}
