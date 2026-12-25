package com.arpuzzlehunt.core

/** A guest's mirror of the host's state, plus claims the host has not answered yet. */
class ClientSession(private val playerId: String) {
    var state = GameState()
        private set

    /** Pieces this player tapped while waiting for the host, for example during a dropped link. */
    var pending = emptySet<Int>()
        private set

    fun claim(pieceId: Int): Message.PieceCollected? {
        val config = state.config ?: return null
        if (state.phase != Phase.HUNT || pieceId in state.collected || state.pieces.none { it.id == pieceId }) return null
        pending = pending + pieceId
        return Message.PieceCollected(config.seed, pieceId, playerId)
    }

    /** Claims to send again after rejoining. */
    fun pendingClaims(): List<Message.PieceCollected> {
        val seed = state.config?.seed ?: return emptyList()
        return pending.map { Message.PieceCollected(seed, it, playerId) }
    }

    fun onMessage(message: Message) {
        when (message) {
            is Message.Config -> {
                if (message.config.seed != state.config?.seed) {
                    pending = emptySet()
                    state = state.copy(
                        config = message.config,
                        pieces = PieceGenerator.generate(message.config),
                        collected = emptyMap(),
                        winners = emptyList(),
                    )
                }
                state = state.copy(phase = Phase.HUNT, remainingMs = message.remainingMs)
            }
            is Message.ScoreUpdate -> {
                state = if (message.phase == Phase.LOBBY) {
                    pending = emptySet()
                    GameState(players = message.players)
                } else {
                    state.copy(
                        phase = if (state.config == null) state.phase else message.phase,
                        players = message.players,
                        collected = message.collected,
                        remainingMs = message.remainingMs,
                    )
                }
                pending = pending - state.collected.keys
            }
            is Message.PieceCollected -> if (message.seed == state.config?.seed) {
                state = state.copy(collected = state.collected + (message.pieceId to message.playerId))
                pending = pending - message.pieceId
            }
            is Message.HuntEnd -> if (state.config != null) {
                pending = emptySet()
                state = state.copy(phase = Phase.ENDED, winners = message.winners, collected = message.collected)
            }
            else -> Unit
        }
    }
}
