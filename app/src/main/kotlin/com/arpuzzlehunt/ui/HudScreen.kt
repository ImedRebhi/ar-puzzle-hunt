package com.arpuzzlehunt.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.arpuzzlehunt.GameViewModel
import com.arpuzzlehunt.Screen
import com.arpuzzlehunt.core.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun HudScreen(model: GameViewModel) = Page {
    val game = model.game
    val fix = model.fix
    val target = fix?.let { game.nearest(it.location, model.pendingClaims) }
    val level = game.config?.difficulty ?: Difficulty.EASY
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(250)
            value = SystemClock.elapsedRealtime()
        }
    }
    val arrowShown = when (level) {
        Difficulty.EASY -> true
        Difficulty.MEDIUM -> now % 15_000 < 5_000
        Difficulty.HARD -> now < model.radarUntil
    }

    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF5D4200))) {
        Text("Look up while walking. Do not stare at the phone.", Modifier.padding(12.dp))
    }
    ConnectionBanner(model)
    Text(
        "Score ${game.score(model.playerId)}  •  ${game.uncollected.size} left" + timeLeft(model.remainingMs),
        style = MaterialTheme.typography.titleLarge,
    )

    if (fix == null || target == null) {
        CircularProgressIndicator()
        Text("Waiting for GPS")
    } else {
        val distance = Geo.distanceMeters(fix.location, target.location)
        val heat = Rules.heat(distance)
        val heading = model.heading
        if (level == Difficulty.HARD) Text("Find piece number ${target.id + 1}")
        // Compare with the distance a few metres ago, so GPS jitter does not flip the message.
        var mark by remember(target.id) { mutableStateOf(distance) }
        var trend by remember(target.id) { mutableStateOf("Start walking") }
        SideEffect {
            if (kotlin.math.abs(distance - mark) >= 4) {
                trend = if (distance < mark) "Getting closer" else "Going away"
                mark = distance
            }
        }
        if (!arrowShown) {
            Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
                Text("?", style = MaterialTheme.typography.displayLarge, color = heatColor(heat))
            }
        } else if (heading != null) {
            Arrow((Geo.bearingDegrees(fix.location, target.location) - heading).toFloat(), heatColor(heat))
        }
        if (level != Difficulty.HARD) Text("${distance.roundToInt()} m", style = MaterialTheme.typography.displayLarge)
        Text(heat.name, color = heatColor(heat), style = MaterialTheme.typography.headlineSmall)
        if (level == Difficulty.HARD) {
            Text(trend, style = MaterialTheme.typography.titleLarge)
            OutlinedButton({ model.useRadar() }, enabled = model.radarLeft > 0) { Text("Radar (${model.radarLeft} left)") }
        }
        Text("GPS accuracy ±${fix.accuracyM.toInt()} m")
        if (model.compassNeedsCalibration) Text("Compass is unsure: wave the phone in a figure 8.")
        BigButton(
            if (distance <= Rules.AR_RANGE_M) "Open AR camera" else "AR unlocks within ${Rules.AR_RANGE_M.toInt()} m",
            enabled = distance <= Rules.AR_RANGE_M,
        ) { model.screen = Screen.AR }
    }

    model.otherPoses.forEach { (id, pose) ->
        val name = game.player(id)?.name
        if (name != null && fix != null) {
            Text("$name is about ${Geo.distanceMeters(fix.location, pose.location).roundToInt()} m away")
        }
    }
    OutlinedButton({ model.screen = Screen.BOARD }, Modifier.fillMaxWidth()) { Text("Puzzle board") }
}

@Composable
fun ConnectionBanner(model: GameViewModel) {
    val lost = when (model.role) {
        com.arpuzzlehunt.Role.GUEST ->
            if (model.linked) null else "Lost the host. Reconnecting; collections are saved and sent later."
        else -> model.game.players.filterNot { it.connected }.takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "Disconnected: ") { it.name }
    }
    if (lost != null) Text(lost, color = MaterialTheme.colorScheme.error)
}

private fun timeLeft(ms: Long) = if (ms < 0) "" else "  •  %d:%02d".format(ms / 60000, ms / 1000 % 60)

private fun heatColor(heat: Heat) = when (heat) {
    Heat.FREEZING -> Color(0xFF90CAF9)
    Heat.COLD -> Color(0xFF4FC3F7)
    Heat.WARM -> Color(0xFFFFD54F)
    Heat.HOT -> Color(0xFFFF8A65)
    Heat.BURNING -> Color(0xFFFF5252)
}

@Composable
private fun Arrow(degrees: Float, color: Color) {
    Canvas(Modifier.size(200.dp)) {
        rotate(degrees) {
            val w = size.width
            val h = size.height
            drawPath(
                Path().apply {
                    moveTo(w / 2, 0f); lineTo(w * 0.85f, h * 0.9f); lineTo(w / 2, h * 0.7f)
                    lineTo(w * 0.15f, h * 0.9f); close()
                },
                color,
            )
        }
    }
}
