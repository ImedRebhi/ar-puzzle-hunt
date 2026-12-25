package com.arpuzzlehunt

import android.app.Application
import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arpuzzlehunt.core.*
import com.arpuzzlehunt.net.NearbyTransport
import com.arpuzzlehunt.sensors.CompassSource
import com.arpuzzlehunt.sensors.LocationSource
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Role { NONE, HOST, GUEST }

enum class Screen { HOME, LOBBY, SETUP, HUD, AR, BOARD, END }

data class Fix(val location: LatLng, val accuracyM: Float)

class GameViewModel(app: Application) : AndroidViewModel(app), NearbyTransport.Listener {
    private val prefs = app.getSharedPreferences("player", 0)

    /** Stable across reconnects so scores are kept. */
    val playerId: String = prefs.getString("id", null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }

    var playerName by mutableStateOf(prefs.getString("name", "") ?: "")
    var role by mutableStateOf(Role.NONE)
        private set
    var screen by mutableStateOf(Screen.HOME)
    var game by mutableStateOf(GameState())
        private set
    var roomCode by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var linked by mutableStateOf(false)
        private set
    var fix by mutableStateOf<Fix?>(null)
        private set
    var heading by mutableStateOf<Double?>(null)
        private set
    var compassNeedsCalibration by mutableStateOf(false)
        private set
    var otherPoses by mutableStateOf<Map<String, Fix>>(emptyMap())
        private set
    var pendingClaims by mutableStateOf<Set<Int>>(emptySet())
        private set
    var remainingMs by mutableStateOf(-1L)
        private set
    /** Set briefly after a confirmed collection, to drive sound and animation. */
    var celebration by mutableStateOf<Int?>(null)

    /** Hard mode: how many times the arrow can still be revealed, and until when it is showing. */
    var radarLeft by mutableStateOf(3)
        private set
    var radarUntil by mutableStateOf(0L)
        private set

    fun useRadar() {
        if (radarLeft <= 0 || SystemClock.elapsedRealtime() < radarUntil) return
        radarLeft--
        radarUntil = SystemClock.elapsedRealtime() + 5000
    }

    private val transport = NearbyTransport(app, this)
    private var host: HostSession? = null
    private var client: ClientSession? = null
    private var hostEndpoint: String? = null
    private var deadline = -1L
    private var lastPoseSent = 0L

    private val locationSource = LocationSource(app) { onFix(it) }
    private val compass: CompassSource = CompassSource(app) { heading = it }
    val hasCompass: Boolean get() = compass.available

    init {
        viewModelScope.launch {
            while (true) {
                delay(500)
                host?.let { dispatch(it.tick()) }
                remainingMs = if (deadline < 0) -1 else (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
                compassNeedsCalibration = compass.needsCalibration
            }
        }
    }

    fun startSensors() {
        locationSource.start()
        compass.start()
    }

    fun stopSensors() {
        locationSource.stop()
        compass.stop()
    }

    private fun cleanName(fallback: String): String {
        val name = playerName.replace("|", "").trim().take(20).ifEmpty { fallback }
        prefs.edit().putString("name", name).apply()
        return name
    }

    fun createRoom() {
        leave()
        val name = cleanName("Host")
        roomCode = Random.nextInt(1000, 10000).toString()
        role = Role.HOST
        host = HostSession(roomCode, playerId, name, SystemClock::elapsedRealtime)
        publish()
        screen = Screen.LOBBY
        transport.host(roomCode, name)
    }

    fun joinRoom(code: String) {
        leave()
        val name = cleanName("Guest")
        roomCode = code
        role = Role.GUEST
        client = ClientSession(playerId)
        screen = Screen.LOBBY
        transport.join(code, name)
    }

    fun leave() {
        transport.stop()
        host = null
        client = null
        hostEndpoint = null
        role = Role.NONE
        game = GameState()
        linked = false
        status = ""
        roomCode = ""
        otherPoses = emptyMap()
        pendingClaims = emptySet()
        celebration = null
        deadline = -1
        screen = Screen.HOME
    }

    fun setReady(ready: Boolean) {
        val endpoint = hostEndpoint ?: return
        transport.send(endpoint, Protocol.encode(Message.Ready(ready)))
    }

    val canStart: Boolean get() = host?.canStart == true

    fun startHunt(radiusM: Int, pieceCount: Int, mode: Mode, minutes: Int, difficulty: Difficulty) {
        val origin = fix?.location ?: return
        val session = host ?: return
        val config = HuntConfig(
            Random.nextLong(), origin, radiusM, pieceCount, mode,
            if (mode == Mode.RACE) minutes * 60 else 0, difficulty,
        )
        dispatch(session.start(config))
    }

    fun collect(pieceId: Int) {
        host?.let {
            dispatch(it.collectByHost(pieceId))
            return
        }
        val session = client ?: return
        val claim = session.claim(pieceId) ?: return
        pendingClaims = session.pending
        hostEndpoint?.let { transport.send(it, Protocol.encode(claim)) }
    }

    fun rematch() {
        host?.let { dispatch(it.rematch()) }
    }

    private fun onFix(location: Location) {
        compass.updateLocation(location)
        val new = Fix(LatLng(location.latitude, location.longitude), location.accuracy)
        fix = new
        val now = SystemClock.elapsedRealtime()
        if (game.phase != Phase.HUNT || now - lastPoseSent < 2000) return
        lastPoseSent = now
        val bytes = Protocol.encode(Message.Pose(playerId, new.location, new.accuracyM))
        val targets = host?.joinedEndpoints ?: listOfNotNull(hostEndpoint)
        targets.forEach { transport.send(it, bytes) }
    }

    private fun dispatch(effects: List<Effect>) {
        val session = host ?: return
        for (effect in effects) when (effect) {
            is Effect.Kick -> transport.disconnect(effect.endpoint)
            is Effect.Send -> {
                val bytes = Protocol.encode(effect.message)
                val targets = effect.endpoint?.let(::listOf) ?: session.joinedEndpoints
                targets.forEach { transport.send(it, bytes) }
            }
        }
        if (effects.isNotEmpty()) publish()
    }

    /** Copies session state into Compose state and moves between screens when the phase changes. */
    private fun publish() {
        val new = host?.state ?: client?.state ?: return
        val old = game
        game = new
        if (new.config?.seed != old.config?.seed) {
            radarLeft = 3
            radarUntil = 0
        }
        pendingClaims = client?.pending ?: emptySet()
        deadline = if (new.phase == Phase.HUNT && new.remainingMs >= 0) SystemClock.elapsedRealtime() + new.remainingMs else -1
        val gained = new.collected.filter { it.key !in old.collected && it.value == playerId }.keys
        if (gained.isNotEmpty() && old.phase == Phase.HUNT) celebration = gained.first()
        if (new.phase != old.phase) {
            screen = when (new.phase) {
                Phase.LOBBY -> Screen.LOBBY
                Phase.HUNT -> Screen.HUD
                Phase.ENDED -> Screen.END
            }
        }
    }

    override fun onConnected(endpoint: String) {
        if (role != Role.GUEST) return // the host waits for JOIN
        hostEndpoint = endpoint
        linked = true
        status = "Connected"
        transport.send(endpoint, Protocol.encode(Message.Join(playerId, cleanName("Guest"), roomCode, Protocol.VERSION)))
    }

    override fun onDisconnected(endpoint: String) {
        val session = host
        if (session != null) {
            dispatch(session.onDisconnected(endpoint))
            status = "A player disconnected"
        } else if (endpoint == hostEndpoint) {
            hostEndpoint = null
            linked = false
        }
    }

    override fun onBytes(endpoint: String, bytes: ByteArray) {
        val message = Protocol.decode(bytes) ?: return
        if (message is Message.Pose) otherPoses = otherPoses + (message.playerId to Fix(message.location, message.accuracyM))
        val session = host
        if (session != null) {
            dispatch(session.onMessage(endpoint, message))
        } else if (endpoint == hostEndpoint) {
            val guest = client ?: return
            guest.onMessage(message)
            publish()
            // After a rejoin, the host's Config has arrived: deliver anything collected while offline.
            if (message is Message.Config) {
                guest.pendingClaims().forEach { transport.send(endpoint, Protocol.encode(it)) }
            }
        }
    }

    override fun onStatus(message: String) {
        status = message
    }

    override fun onCleared() {
        stopSensors()
        transport.stop()
    }
}
