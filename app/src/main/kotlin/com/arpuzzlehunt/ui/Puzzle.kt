package com.arpuzzlehunt.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.arpuzzlehunt.GameViewModel
import com.arpuzzlehunt.Screen
import com.arpuzzlehunt.core.Mode
import com.arpuzzlehunt.core.Phase
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlinx.coroutines.delay

fun pieceColor(index: Int): Color = Color.hsv((index * 137f) % 360f, 0.65f, 0.95f)

/** A square cell at ([left], [top]) with a knob wherever there is a neighbour to the right or below. */
internal fun jigsaw(left: Float, top: Float, s: Float, knobRight: Boolean, knobBottom: Boolean, holeLeft: Boolean, holeTop: Boolean): Path {
    fun circle(cx: Float, cy: Float) = Path().apply { addOval(Rect(Offset(cx, cy), s * 0.16f)) }
    var path = Path().apply { addRect(Rect(left, top, left + s, top + s)) }
    fun combine(other: Path, operation: PathOperation) {
        path = Path().apply { op(path, other, operation) }
    }
    if (knobRight) combine(circle(left + s + s * 0.08f, top + s / 2), PathOperation.Union)
    if (knobBottom) combine(circle(left + s / 2, top + s + s * 0.08f), PathOperation.Union)
    if (holeLeft) combine(circle(left + s * 0.08f, top + s / 2), PathOperation.Difference)
    if (holeTop) combine(circle(left + s / 2, top + s * 0.08f), PathOperation.Difference)
    return path
}

private fun DrawScope.board(count: Int, collected: Set<Int>) {
    val columns = ceil(sqrt(count.toDouble())).toInt()
    val rows = (count + columns - 1) / columns
    val s = minOf(size.width / (columns + 0.3f), size.height / (rows + 0.3f))
    for (i in 0 until count) {
        val c = i % columns
        val r = i / columns
        val path = jigsaw(
            c * s, r * s, s,
            knobRight = c < columns - 1 && i + 1 < count,
            knobBottom = i + columns < count,
            holeLeft = c > 0,
            holeTop = r > 0,
        )
        if (i in collected) drawPath(path, pieceColor(i))
        drawPath(path, Color.Gray, style = Stroke(3f))
    }
}

@Composable
fun PuzzleBoard(model: GameViewModel, modifier: Modifier = Modifier) {
    val game = model.game
    val done = game.pieces.filter { it.id in game.collected }.map { it.index }.toSet()
    Canvas(modifier.fillMaxWidth().height(320.dp)) { board(game.pieces.size, done) }
}

@Composable
private fun Scores(model: GameViewModel) {
    model.game.players.sortedByDescending { model.game.score(it.id) }.forEach {
        Text("${it.name}: ${model.game.score(it.id)}", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun BoardScreen(model: GameViewModel) = Page {
    Title("Puzzle board")
    PuzzleBoard(model)
    Text("${model.game.collected.size} of ${model.game.pieces.size} collected")
    Scores(model)
    BigButton("Back to hunt") { model.screen = Screen.HUD }
}

@Composable
fun EndScreen(model: GameViewModel) = Page {
    val game = model.game
    val race = game.config?.mode == Mode.RACE
    val winners = game.winners.mapNotNull { game.player(it)?.name }
    Title(
        when {
            !race -> "Hunt Complete"
            winners.size > 1 -> "It's a tie!"
            game.winners.singleOrNull() == model.playerId -> "You win!"
            else -> "${winners.firstOrNull() ?: "Nobody"} wins"
        },
    )
    PuzzleBoard(model)
    Scores(model)
    if (model.role == com.arpuzzlehunt.Role.HOST) BigButton("Rematch") { model.rematch() }
    else Text("The host can start a rematch.")
    TextButton({ model.leave() }) { Text("Leave") }
}

/** Sound, haptic and animation for a piece the host has confirmed as yours. */
@Composable
fun CollectedOverlay(model: GameViewModel) {
    val id = model.celebration ?: return
    val index = model.game.pieces.firstOrNull { it.id == id }?.index ?: return
    val view = LocalView.current
    val scale = remember { Animatable(0f) }

    LaunchedEffect(id) {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
        )
        // ToneGenerator needs no sound files and no permission.
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull()
        try {
            tone?.startTone(ToneGenerator.TONE_PROP_ACK, 300)
            scale.snapTo(0f)
            scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
            delay(1200)
        } finally {
            tone?.release()
        }
        model.celebration = null
        // Leave the camera once nothing else is close; the HUD points to the next piece.
        if (model.game.phase == Phase.HUNT && model.screen == Screen.AR) model.screen = Screen.HUD
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size((180 * scale.value).dp)) {
                drawPath(jigsaw(0f, 0f, size.width * 0.75f, true, true, true, true), pieceColor(index))
            }
            Surface(shape = MaterialTheme.shapes.medium) {
                Text("Piece collected!", Modifier.padding(12.dp), style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}
