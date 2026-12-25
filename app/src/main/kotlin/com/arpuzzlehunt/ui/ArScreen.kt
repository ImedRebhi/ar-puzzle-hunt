package com.arpuzzlehunt.ui

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.arpuzzlehunt.GameViewModel
import com.arpuzzlehunt.Screen
import com.arpuzzlehunt.core.*
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Size
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberMaterialLoader
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What the AR overlay needs, refreshed a few times a second from the camera frames. */
private data class View3d(val piece: Vec3, val aimError: Double, val turn: Double)

/** Keeps the GPS/compass to AR-world alignment between frames. Not Compose state on purpose. */
private class Anchoring {
    var northOffset: AngleSmoother = AngleSmoother(0.05)
    var offset: Double? = null
    var position: Vec3? = null
    var pieceId = -1
    var lastUpdate = 0L

    fun update(frame: Frame, compass: Double?, fix: LatLng, accuracyM: Float, piece: Piece): View3d? {
        if (frame.camera.trackingState != TrackingState.TRACKING) {
            // Tracking loss can move the AR world origin, so align again from scratch.
            offset = null; position = null; northOffset = AngleSmoother(0.05)
            return null
        }
        val pose = frame.camera.displayOrientedPose
        val camera = Vec3(pose.tx(), pose.ty(), pose.tz())
        val up = pose.yAxis
        val z = pose.zAxis
        val forward = Vec3(-z[0], -z[1], -z[2])
        // Same formula as the compass, in AR coordinates (east = +X, north = -Z).
        val arHeading = headingFromAxes(up[0], -up[2], forward.x, -forward.z)
        if (compass != null && arHeading != null) offset = northOffset.add(wrapDegrees(compass - arHeading))
        val north = offset ?: return null

        val distance = Geo.distanceMeters(fix, piece.location)
        val now = SystemClock.elapsedRealtime()
        // Close to the piece, GPS bearing is mostly noise: leave the piece where it is.
        val frozen = position != null && pieceId == piece.id && distance < maxOf(6.0, accuracyM.toDouble())
        if (position == null || pieceId != piece.id || (!frozen && now - lastUpdate > 500)) {
            val wanted = ArMath.place(camera, Geo.bearingDegrees(fix, piece.location), north, distance)
            val old = position
            position = if (old == null || pieceId != piece.id) wanted else Vec3(
                old.x + (wanted.x - old.x) * 0.3f, old.y + (wanted.y - old.y) * 0.3f, old.z + (wanted.z - old.z) * 0.3f,
            )
            pieceId = piece.id
            lastUpdate = now
        }
        val p = position ?: return null
        val turn = wrapDegrees(
            ArMath.yawDegrees(p.x - camera.x, p.z - camera.z) - ArMath.yawDegrees(forward.x, forward.z),
        )
        return View3d(p, ArMath.aimErrorDegrees(camera, forward, p), turn)
    }
}

/** Uses ARCore where the phone supports it, and a plain camera with a compass overlay where it does not. */
@Composable
fun ArScreen(model: GameViewModel) {
    val context = LocalContext.current
    var simple by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        val arCore = ArCoreApk.getInstance()
        var availability = arCore.checkAvailability(context)
        var tries = 0
        while (availability.isTransient && tries++ < 25) {
            delay(200)
            availability = arCore.checkAvailability(context)
        }
        if (simple == null) simple = availability == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE
    }
    when (simple) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        true -> CameraScreen(model)
        false -> ArCoreScreen(model, onUseSimpleCamera = { simple = true })
    }
}

@Composable
private fun ArCoreScreen(model: GameViewModel, onUseSimpleCamera: () -> Unit) {
    val game = model.game
    val fix = model.fix
    val target = fix?.let { f ->
        game.targets(model.pendingClaims)
            .minByOrNull { Geo.distanceMeters(f.location, it.location) }
    }
    val distance = if (fix != null && target != null) Geo.distanceMeters(fix.location, target.location) else null
    val inArRange = distance != null && distance <= Rules.AR_RANGE_M

    var view by remember { mutableStateOf<View3d?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var offerFallback by remember { mutableStateOf(false) }
    val anchoring = remember { Anchoring() }
    var lastPublished by remember { mutableLongStateOf(0L) }

    LaunchedEffect(view == null) {
        offerFallback = false
        if (view == null) {
            delay(10_000)
            offerFallback = true
        }
    }

    val canCollect = fix != null && distance != null && distance <= Rules.collectRadius(fix.accuracyM)
    val aimed = view?.let { it.aimError <= Rules.AIM_TOLERANCE_DEG } == true
    val level = game.config?.difficulty ?: Difficulty.EASY
    // Tapping the screen only collects on Easy; the other levels have a challenge.
    val collectNow = {
        if (level == Difficulty.EASY && target != null && inArRange && canCollect && aimed) model.collect(target.id)
    }
    // The AR callbacks can outlive a recomposition, so they read the latest values through these.
    val latestCollect by rememberUpdatedState(collectNow)
    val latestTarget by rememberUpdatedState(target)

    val engine = rememberEngine()
    val materials = rememberMaterialLoader(engine)

    Box(Modifier.fillMaxSize()) {
        ARSceneView(
            modifier = Modifier.fillMaxSize(),
            engine = engine,
            materialLoader = materials,
            planeRenderer = false,
            sessionConfiguration = { _, config ->
                config.planeFindingMode = Config.PlaneFindingMode.DISABLED
            },
            onSessionFailure = { problem = "AR could not start on this phone." },
            onSessionUpdated = { _, frame ->
                val f = model.fix
                val piece = latestTarget
                val now = SystemClock.elapsedRealtime()
                if (f != null && piece != null && now - lastPublished >= 100) {
                    lastPublished = now
                    view = anchoring.update(frame, model.heading, f.location, f.accuracyM, piece)
                }
            },
            onTouchEvent = { event, _ ->
                if (event.action == MotionEvent.ACTION_UP) latestCollect()
                true
            },
        ) {
            val v = view
            if (v != null && target != null && inArRange) {
                val color = pieceColor(target.index)
                val material = remember(materials, target.index) { materials.createColorInstance(color) }
                var spin by remember { mutableFloatStateOf(0f) }
                LaunchedEffect(Unit) {
                    while (true) withFrameMillis { spin = (it % 6000) * 0.06f }
                }
                // A jigsaw piece: a flat square with a knob on top and on the right.
                Node(position = Position(v.piece.x, v.piece.y, v.piece.z), rotation = Rotation(y = spin)) {
                    CubeNode(size = Size(0.4f, 0.4f, 0.08f), materialInstance = material)
                    SphereNode(radius = 0.09f, materialInstance = material, position = Position(y = 0.25f))
                    SphereNode(radius = 0.09f, materialInstance = material, position = Position(x = 0.25f))
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val hint = when {
                problem != null -> problem!!
                target == null || distance == null -> "No piece nearby"
                !inArRange -> "${distance.roundToInt()} m: walk closer"
                !canCollect -> "${distance.roundToInt()} m: a few more steps"
                view == null -> "Starting AR: move the phone slowly"
                aimed -> "Got it in your sights"
                level != Difficulty.EASY -> "Look around for the piece"
                view!!.turn > 15 -> "Turn right →"
                view!!.turn < -15 -> "← Turn left"
                else -> "Aim up or down"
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
            if (target != null) key(target.id) {
                CollectControl(level, inArRange && canCollect && aimed) { model.collect(target.id) }
            }
            // For when AR is declined, fails, or tracking never settles.
            if (view == null && (offerFallback || problem != null)) {
                BigButton("Use simple camera") { onUseSimpleCamera() }
            }
            FilledTonalButton({ model.screen = Screen.HUD }, Modifier.fillMaxWidth()) { Text("Back to compass") }
        }
    }
}
