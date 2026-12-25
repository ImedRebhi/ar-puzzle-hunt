package com.arpuzzlehunt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.arpuzzlehunt.core.Difficulty
import kotlin.random.Random
import kotlinx.coroutines.delay

/** What the player has to do to take a piece that is in their sights. */
@Composable
fun CollectControl(level: Difficulty, ready: Boolean, onCollect: () -> Unit) {
    val collect by rememberUpdatedState(onCollect)
    when (level) {
        Difficulty.EASY -> if (ready) BigButton("Collect") { collect() }
        Difficulty.MEDIUM -> HoldAim(ready) { collect() }
        Difficulty.HARD -> {
            var open by remember { mutableStateOf(false) }
            if (ready) BigButton("Open the lock") { open = true }
            if (open) ColourLock(onCancel = { open = false }) { open = false; collect() }
        }
    }
}

/** Fills over 3 seconds while aimed and drains when not, so a small shake does not restart it. */
@Composable
private fun HoldAim(ready: Boolean, onDone: () -> Unit) {
    val aimed by rememberUpdatedState(ready)
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(100)
            progress = (progress + if (aimed) 1f / 30 else -1f / 30).coerceIn(0f, 1f)
            if (progress >= 0.999f) {
                onDone()
                progress = 0f
                delay(2000)
            }
        }
    }
    if (ready || progress > 0f) {
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text("Hold your aim")
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private val LOCK_COLOURS = listOf("Red" to Color(0xFFD32F2F), "Green" to Color(0xFF2E7D32), "Blue" to Color(0xFF1565C0), "Yellow" to Color(0xFFF9A825))

/** Watch five colours, then repeat them. A mistake gives a new code. */
@Composable
private fun ColourLock(onCancel: () -> Unit, onOpen: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val code = remember(attempt) { List(5) { Random.nextInt(LOCK_COLOURS.size) } }
    var showing by remember(attempt) { mutableStateOf<Int?>(null) }
    var watching by remember(attempt) { mutableStateOf(true) }
    var typed by remember(attempt) { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        delay(600)
        for (colour in code) {
            showing = colour
            delay(600)
            showing = null
            delay(250)
        }
        watching = false
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (watching) "Watch the code" else "Repeat it: $typed of ${code.size}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (attempt > 0) Text("Wrong colour. Here is a new code.")
                val lit = showing?.let { LOCK_COLOURS[it] }
                Box(Modifier.fillMaxWidth().height(90.dp).background(lit?.second ?: Color.DarkGray))
                Text(lit?.first ?: " ")
                LOCK_COLOURS.indices.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { i ->
                            Button(
                                onClick = {
                                    if (i != code[typed]) attempt++
                                    else if (++typed == code.size) onOpen()
                                },
                                modifier = Modifier.weight(1f).height(56.dp),
                                enabled = !watching && typed < code.size,
                                colors = ButtonDefaults.buttonColors(containerColor = LOCK_COLOURS[i].second),
                            ) { Text(LOCK_COLOURS[i].first) }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}
