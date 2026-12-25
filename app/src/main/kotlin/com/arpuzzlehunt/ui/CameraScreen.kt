package com.arpuzzlehunt.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arpuzzlehunt.GameViewModel
import com.arpuzzlehunt.Screen
import com.arpuzzlehunt.core.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** Rough half of the horizontal field of view of a phone's main camera held upright. */
private const val HALF_FOV_DEG = 28.0

@Composable
private fun CameraPreview(onError: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    DisposableEffect(owner) {
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build()
        future.addListener({
            if (!disposed) runCatching {
                preview.setSurfaceProvider(previewView.surfaceProvider)
                provider = future.get().also {
                    it.unbindAll()
                    it.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                }
            }.onFailure { onError("The camera could not start.") }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            provider?.unbind(preview)
        }
    }
    AndroidView({ previewView }, Modifier.fillMaxSize())
}

@Composable
fun CameraScreen(model: GameViewModel) {
    val game = model.game
    val fix = model.fix
    val target = fix?.let { f ->
        game.targets(model.pendingClaims)
            .minByOrNull { Geo.distanceMeters(f.location, it.location) }
    }
    val distance = if (fix != null && target != null) Geo.distanceMeters(fix.location, target.location) else null
    val inRange = distance != null && distance <= Rules.AR_RANGE_M
    val canCollect = fix != null && distance != null && distance <= Rules.collectRadius(fix.accuracyM)

    // Close to the piece, GPS bearing is mostly noise, so keep the last one.
    var bearing by remember(target?.id) { mutableStateOf<Double?>(null) }
    if (fix != null && target != null && distance != null &&
        (bearing == null || distance >= maxOf(6.0, fix.accuracyM.toDouble()))
    ) {
        bearing = Geo.bearingDegrees(fix.location, target.location)
    }
    val heading = model.heading
    val wanted = bearing
    // Without a compass there is no direction to check: show the piece straight ahead.
    val turn = when {
        !model.hasCompass -> 0.0
        heading != null && wanted != null -> wrapDegrees(wanted - heading)
        else -> null
    }
    val aimed = turn != null && abs(turn) <= Rules.AIM_TOLERANCE_DEG
    val ready = inRange && canCollect && aimed
    val level = game.config?.difficulty ?: Difficulty.EASY
    val collect by rememberUpdatedState { if (level == Difficulty.EASY && ready && target != null) model.collect(target.id) }

    var problem by remember { mutableStateOf<String?>(null) }
    val bob by rememberInfiniteTransition(label = "float").animateFloat(
        -1f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "bob",
    )

    Box(Modifier.fillMaxSize()) {
        CameraPreview { problem = it }

        Canvas(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { collect() } }) {
            if (target != null && inRange && turn != null && abs(turn) < HALF_FOV_DEG * 1.3) {
                val side = 120.dp.toPx()
                val x = size.width / 2 + (turn / HALF_FOV_DEG).toFloat() * size.width / 2 - side / 2
                val y = size.height / 2 - side / 2 + bob * 14.dp.toPx()
                translate(x, y) {
                    val shape = jigsaw(0f, 0f, side, true, true, true, true)
                    drawPath(shape, pieceColor(target.index))
                    drawPath(shape, Color.White, style = Stroke(4.dp.toPx()))
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val hint = when {
                problem != null -> problem!!
                distance == null -> "No piece nearby"
                !inRange -> "${distance.roundToInt()} m: walk closer"
                !canCollect -> "${distance.roundToInt()} m: a few more steps"
                turn == null -> "Waiting for the compass"
                aimed -> "Got it in your sights"
                level != Difficulty.EASY -> "Look around for the piece"
                turn > 0 -> "Turn right →"
                else -> "← Turn left"
            }
            Surface(color = Color.Black.copy(alpha = 0.6f), shape = MaterialTheme.shapes.medium) {
                Text(hint, Modifier.padding(12.dp), color = Color.White)
            }
            ConnectionBanner(model)
        }

        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).safeDrawingPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (problem == null && target != null) key(target.id) { CollectControl(level, ready) { model.collect(target.id) } }
            // If the camera fails, the hunt can still be finished.
            if (problem != null && canCollect && target != null) key(target.id) { CollectControl(level, true) { model.collect(target.id) } }
            FilledTonalButton({ model.screen = Screen.HUD }, Modifier.fillMaxWidth()) { Text("Back to compass") }
        }
    }
}
