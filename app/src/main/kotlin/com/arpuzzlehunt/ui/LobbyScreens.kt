package com.arpuzzlehunt.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.arpuzzlehunt.GameViewModel
import com.arpuzzlehunt.Role
import com.arpuzzlehunt.Screen
import com.arpuzzlehunt.core.Difficulty
import com.arpuzzlehunt.core.Mode

@Composable
fun HomeScreen(model: GameViewModel) = Page {
    var code by remember { mutableStateOf("") }
    Title("AR Puzzle Hunt")
    Text("Play outdoors, in an open area away from roads.")
    OutlinedTextField(
        model.playerName, { model.playerName = it.take(20) },
        label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    BigButton("Host a hunt") { model.createRoom() }
    HorizontalDivider()
    OutlinedTextField(
        code, { code = it.filter(Char::isDigit).take(4) },
        label = { Text("Room code") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    BigButton("Join", enabled = code.length == 4) { model.joinRoom(code) }
}

@Composable
fun LobbyScreen(model: GameViewModel) = Page {
    Text("Room code")
    Text(model.roomCode, style = MaterialTheme.typography.displayLarge)
    Text(model.status)
    model.game.players.forEach { p ->
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp)) {
                Text(p.name + if (p.isHost) " (host)" else "", Modifier.weight(1f))
                Text(if (p.ready) "Ready" else "Not ready")
            }
        }
    }
    if (model.role == Role.HOST) {
        if (model.game.players.size == 1) Text("You can start alone to test.")
        BigButton("Set up hunt", enabled = model.canStart) { model.screen = Screen.SETUP }
    } else {
        val me = model.game.player(model.playerId)
        if (me != null) {
            BigButton(if (me.ready) "Not ready" else "I'm ready", enabled = model.linked) { model.setReady(!me.ready) }
        } else {
            CircularProgressIndicator()
        }
    }
    TextButton({ model.leave() }) { Text("Leave") }
}

@Composable
fun SetupScreen(model: GameViewModel) = Page {
    var radius by remember { mutableIntStateOf(100) }
    var count by remember { mutableIntStateOf(5) }
    var mode by remember { mutableStateOf(Mode.COOP) }
    var minutes by remember { mutableIntStateOf(10) }
    var level by remember { mutableStateOf(Difficulty.MEDIUM) }
    val fix = model.fix

    Title("Set up hunt")
    Text("Radius")
    Choices(listOf(50, 100, 200, 400), radius, { "$it m" }) { radius = it }
    Text("Pieces: $count")
    Slider(count.toFloat(), { count = it.toInt() }, valueRange = 5f..15f, steps = 9)
    Text("Difficulty")
    Choices(Difficulty.entries, level, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { level = it }
    Text(
        when (level) {
            Difficulty.EASY -> "Arrow and distance always shown. Tap to collect."
            Difficulty.MEDIUM -> "Arrow shows 5 seconds out of every 15. Hold your aim for 3 seconds to collect."
            Difficulty.HARD -> "No arrow or distance, only hot and cold, plus 3 radar uses. " +
                "Pieces must be found in order, and each one has a colour lock."
        },
    )
    Choices(Mode.entries, mode, { if (it == Mode.COOP) "Co-op" else "Race" }) { mode = it }
    if (mode == Mode.RACE) {
        Text("Time limit")
        Choices(listOf(5, 10, 20), minutes, { "$it min" }) { minutes = it }
    }
    Text(
        when {
            fix == null -> "Waiting for GPS. Go outside and turn Location on."
            else -> "GPS accuracy ±${fix.accuracyM.toInt()} m. Pieces are centred on where you stand now."
        },
    )
    if (!model.hasCompass) Text("This phone has no rotation sensor, so the arrow will not work.")
    BigButton("Start hunt", enabled = model.canStart && fix != null && fix.accuracyM <= 25) {
        model.startHunt(radius, count, mode, minutes, level)
    }
    if (fix != null && fix.accuracyM > 25) Text("Start unlocks at ±25 m or better.")
    TextButton({ model.screen = Screen.LOBBY }) { Text("Back") }
}

@Composable
private fun <T> Choices(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onPick(it) }, { Text(label(it)) }) }
    }
}
