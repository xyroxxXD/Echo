package dev.echo.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.echo.data.local.motionEnabled

/** Material's drag, keyboard and accessibility handling with a smaller visual thumb. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChangeFinished: () -> Unit,
    bipolar: Boolean = false,
    label: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val dragging by source.collectIsDraggedAsState()
    val pressed by source.collectIsPressedAsState()
    val accent = Accent
    val quiet = Ink.copy(.16f)
    val scale by
        animateFloatAsState(
            if (dragging || pressed) 1.32f else 1f,
            if (Pref.current.motionEnabled()) spring(.78f, 500f) else snap(),
            label = "Slider grip",
        )
    Slider(
        value,
        onValueChange,
        modifier.heightIn(min = 48.dp).semantics { if (label != null) contentDescription = label },
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = source,
        thumb = {
            Box(
                Modifier.size(16.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(accent, CircleShape)
            )
        },
        track = { slider ->
            Canvas(Modifier.fillMaxWidth().height(5.dp)) {
                val ratio =
                    ((slider.value - valueRange.start) /
                            (valueRange.endInclusive - valueRange.start))
                        .coerceIn(0f, 1f)
                val origin = if (bipolar) center.x else 0f
                val x = size.width * ratio
                drawLine(
                    quiet,
                    Offset(0f, center.y),
                    Offset(size.width, center.y),
                    size.height,
                    StrokeCap.Round,
                )
                if (origin != x)
                    drawLine(
                        accent,
                        Offset(origin, center.y),
                        Offset(x, center.y),
                        size.height,
                        StrokeCap.Round,
                    )
            }
        },
    )
}
