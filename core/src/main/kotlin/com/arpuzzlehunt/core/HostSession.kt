package com.arpuzzlehunt.core

/** What the transport should do after the host handles something. */
sealed interface Effect {
    /** [endpoint] null means every joined guest. */
    data class Send(val message: Message, val endpoint: String? = null) : Effect
    data class Kick(val endpoint: String) : Effect
}

/**
 * The host is the single authority: it decides who got a piece first and when the hunt ends.
 * Not thread safe; call from one thread. [now] is any monotonic millisecond clock.
 */
class HostSession(
    private val code: String,
    private val hostId: String,
    hostName: String,
    private val now: () -> Long,
) {
    private var players = listOf(Player(hostId, hostName, isHost = true, ready = true))
    private var phase = Phase.LOBBY
    private var config: HuntConfig? = null
    private var pieces = emptyList<Piece>()
    private var collected = emptyMap<Int, String>()
    private var winners = emptyList<String>()
    private var deadline = 0L
    private val endpoints = mutableMapOf<String, String>() // endpoint to playerId

    val state: GameState
        get() = GameState(phase, players, config, pieces, collected, remaining(), winners)

    val joinedEndpoints: Set<String> get() = endpoints.keys.toSet()

    val canStart: Boolean get() = phase == Phase.LOBBY && players.all { it.ready && it.connected }

    fun onMessage(endpoint: String, message: Message): List<Effect> {
        if (message is Message.Join) return join(endpoint, message)
        val playerId = endpoints[endpoint] ?: return emptyList() // must JOIN first
        return when (message) {
            is Message.Ready -> {
                update(playerId) { it.copy(ready = message.ready) }
                listOf(Effect.Send(scoreUpdate()))
            }
            is Message.Pose -> (endpoints.keys - endpoint).map { Effect.Send(message.copy(playerId = playerId), it) }
            is Message.PieceCollected ->
                // The sender is identified by its connection, not by what the message says.
                if (message.seed == config?.seed) collect(playerId, message.pieceId, endpoint)
                else listOf(Effect.Send(scoreUpdate(), endpoint))
            else -> emptyList()
        }
    }

    private fun join(endpoint: String, join: Message.Join): List<Effect> {
        if (join.code != code || join.version != Protocol.VERSION || join.playerId == hostId) {
            return listOf(Effect.Kick(endpoint))
        }
        val known = players.any { it.id == join.playerId }
        if (!known && (phase != Phase.LOBBY || players.size >= MAX_PLAYERS)) return listOf(Effect.Kick(endpoint))
        endpoints.values.removeAll { it == join.playerId }
        endpoints[endpoint] = join.playerId
        if (known) update(join.playerId) { it.copy(connected = true, name = join.name) }
        else players = players + Player(join.playerId, join.name.take(20), isHost = false)

        val effects = mutableListOf<Effect>()
        config?.let { effects += Effect.Send(Message.Config(it, remaining()), endpoint) }
        effects += Effect.Send(scoreUpdate())
        if (phase == Phase.ENDED) effects += Effect.Send(Message.HuntEnd(winners, collected), endpoint)
        return effects
    }

    fun onDisconnected(endpoint: String): List<Effect> {
        val playerId = endpoints.remove(endpoint) ?: return emptyList()
        if (phase == Phase.LOBBY) players = players.filterNot { it.id == playerId }
        else update(playerId) { it.copy(connected = false) }
        return listOf(Effect.Send(scoreUpdate()))
    }

    fun start(newConfig: HuntConfig): List<Effect> {
        if (!canStart) return emptyList()
        config = newConfig
        pieces = PieceGenerator.generate(newConfig)
        collected = emptyMap()
        winners = emptyList()
        deadline = now() + newConfig.timeLimitSec * 1000L
        phase = Phase.HUNT
        return listOf(Effect.Send(Message.Config(newConfig, remaining())), Effect.Send(scoreUpdate()))
    }

    fun collectByHost(pieceId: Int): List<Effect> = collect(hostId, pieceId, null)

    private fun collect(playerId: String, pieceId: Int, from: String?): List<Effect> {
        val expired = tick()
        if (phase != Phase.HUNT || pieces.none { it.id == pieceId } || pieceId in collected) {
            // Lost the race or stale: send the truth back to whoever asked.
            return expired + listOfNotNull(from?.let { Effect.Send(scoreUpdate(), it) })
        }
        collected = collected + (pieceId to playerId)
        val effects = mutableListOf<Effect>(
            Effect.Send(Message.PieceCollected(config!!.seed, pieceId, playerId)),
            Effect.Send(scoreUpdate()),
        )
        if (collected.size == pieces.size) effects += end()
        return effects
    }

    /** Call about once a second to enforce the race time limit. */
    fun tick(): List<Effect> =
        if (phase == Phase.HUNT && timed() && now() >= deadline) end() else emptyList()

    fun rematch(): List<Effect> {
        if (phase != Phase.ENDED) return emptyList()
        phase = Phase.LOBBY
        config = null
        pieces = emptyList()
        collected = emptyMap()
        winners = emptyList()
        players = players.filter { it.connected }.map { it.copy(ready = it.isHost) }
        return listOf(Effect.Send(scoreUpdate()))
    }

    private fun end(): List<Effect> {
        phase = Phase.ENDED
        val current = state
        winners = if (config?.mode == Mode.RACE) {
            val best = players.maxOf { current.score(it.id) }
            players.filter { current.score(it.id) == best }.map { it.id }
        } else {
            players.map { it.id }
        }
        return listOf(Effect.Send(scoreUpdate()), Effect.Send(Message.HuntEnd(winners, collected)))
    }

    private fun timed() = config?.let { it.mode == Mode.RACE && it.timeLimitSec > 0 } == true

    private fun remaining(): Long = when {
        !timed() -> -1
        phase == Phase.HUNT -> (deadline - now()).coerceAtLeast(0)
        else -> 0
    }

    private fun scoreUpdate() = Message.ScoreUpdate(phase, players, collected, remaining())

    private fun update(playerId: String, change: (Player) -> Player) {
        players = players.map { if (it.id == playerId) change(it) else it }
    }

    companion object {
        const val MAX_PLAYERS = 4
    }
}
