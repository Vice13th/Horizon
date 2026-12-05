package horizon.observatory.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import horizon.observatory.R

internal enum class BrandMarkSize {
    Compact,
    Regular
}

internal enum class BrandMarkEmphasis {
    Secondary,
    Accent
}

@Composable
internal fun BrandMark(
    modifier: Modifier = Modifier,
    size: BrandMarkSize = BrandMarkSize.Compact,
    emphasis: BrandMarkEmphasis = BrandMarkEmphasis.Secondary
) {
    val baseStyle = when (size) {
        BrandMarkSize.Compact -> MaterialTheme.typography.labelMedium.copy(
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.3.sp
        )
        BrandMarkSize.Regular -> MaterialTheme.typography.titleSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.15.sp
        )
    }
    val color = when (emphasis) {
        BrandMarkEmphasis.Secondary -> MaterialTheme.colorScheme.onSurfaceVariant
        BrandMarkEmphasis.Accent -> MaterialTheme.colorScheme.primary
    }

    Text(
        modifier = modifier,
        text = stringResource(R.string.studio_name),
        style = baseStyle.copy(
            fontFamily = FontFamily.SansSerif,
            textDirection = TextDirection.Ltr
        ),
        color = color,
        maxLines = 1,
        softWrap = false
    )
}
