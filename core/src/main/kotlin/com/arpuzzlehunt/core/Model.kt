package com.arpuzzlehunt.core

enum class Mode { COOP, RACE }

/** HARD also makes pieces collectable only in number order. */
enum class Difficulty { EASY, MEDIUM, HARD }

enum class Phase { LOBBY, HUNT, ENDED }

data class HuntConfig(
    val seed: Long,
    val origin: LatLng,
    val radiusM: Int,
    val pieceCount: Int,
    val mode: Mode,
    val timeLimitSec: Int,
    val difficulty: Difficulty = Difficulty.EASY,
)

/** [index] is the slot on the puzzle board. */
data class Piece(val id: Int, val index: Int, val location: LatLng)

data class Player(
    val id: String,
    val name: String,
    val isHost: Boolean,
    val ready: Boolean = false,
    val connected: Boolean = true,
)

data class GameState(
    val phase: Phase = Phase.LOBBY,
    val players: List<Player> = emptyList(),
    val config: HuntConfig? = null,
    val pieces: List<Piece> = emptyList(),
    /** pieceId to the id of the player who collected it. */
    val collected: Map<Int, String> = emptyMap(),
    /** Race time left when this state was produced. -1 means no time limit. */
    val remainingMs: Long = -1,
    val winners: List<String> = emptyList(),
) {
    val uncollected: List<Piece> get() = pieces.filter { it.id !in collected }
    fun score(playerId: String): Int = collected.values.count { it == playerId }
    fun player(playerId: String?): Player? = players.firstOrNull { it.id == playerId }
    /** The pieces that can be collected now. [pending] are claims still waiting for the host. */
    fun targets(pending: Set<Int> = emptySet()): List<Piece> {
        val open = uncollected.filter { it.id !in pending }
        return if (config?.difficulty == Difficulty.HARD) open.take(1) else open
    }
    fun nearest(from: LatLng, pending: Set<Int> = emptySet()): Piece? =
        targets(pending).minByOrNull { Geo.distanceMeters(from, it.location) }
}
