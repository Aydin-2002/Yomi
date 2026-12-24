package app.yomi

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil

internal fun appendDot(path: String, dot: Int): String {
    val digit = dot.digitToChar()
    if (digit in path) return path
    if (path.isEmpty()) return digit.toString()
    val from = path.last().digitToInt()
    val dx = abs(from.mod(3) - dot.mod(3))
    val dy = abs(from / 3 - dot / 3)
    val mid = ((from + dot) / 2).digitToChar()
    return if (dx != 1 && dy != 1 && mid !in path) path + mid + digit else path + digit
}

private fun center(index: Int, side: Float) =
    Offset((index.mod(3) + 0.5f) * side / 3f, (index / 3 + 0.5f) * side / 3f)

@Composable
internal fun PatternPad(value: String, busy: Boolean, finished: () -> Unit, change: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var end by remember { mutableStateOf<Offset?>(null) }
    Canvas(
        Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f).pointerInput(busy) {
            if (busy) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val side = size.width.toFloat()
                val centers = Array(9) { center(it, side) }
                val radiusSquared = side * side / 100f
                var path = ""
                var previous = ""
                var last = down.position
                fun hit(point: Offset) {
                    val count = ceil((point - last).getDistance() / (side / 24f)).toInt().coerceIn(1, 100)
                    for (step in 1..count) {
                        val pos = last + (point - last) * (step.toFloat() / count)
                        val dot = (0..8).find { (pos - centers[it]).getDistanceSquared() <= radiusSquared }
                        if (dot != null) path = appendDot(path, dot)
                    }
                    if (previous != path) {
                        change(path)
                        previous = path
                    }
                    last = point
                    end = point
                }
                hit(down.position)
                while (true) {
                    val move = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    move.consume()
                    hit(move.position)
                    if (!move.pressed) {
                        if (path.isNotEmpty()) finished()
                        break
                    }
                }
                end = null
            }
        },
    ) {
        val tail = end
        if (tail != null && value.isNotEmpty()) {
            var from = center(value.first().digitToInt(), size.width)
            val stroke = 3.dp.toPx()
            for (index in 1 until value.length) {
                val to = center(value[index].digitToInt(), size.width)
                drawLine(colors.primary, from, to, stroke)
                from = to
            }
            drawLine(colors.primary, from, tail, stroke)
        }
        for (i in 0..8) {
            val point = center(i, size.width)
            val chosen = tail != null && i.digitToChar() in value
            if (chosen) drawCircle(colors.primary.copy(alpha = 0.2f), 21.dp.toPx(), point)
            drawCircle(if (chosen) colors.primary else colors.onSurface, 6.dp.toPx(), point)
        }
    }
}
