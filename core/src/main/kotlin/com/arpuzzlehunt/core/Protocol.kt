package com.arpuzzlehunt.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

sealed interface Message {
    /** Guest to host. */
    data class Join(val playerId: String, val name: String, val code: String, val version: Int) : Message
    /** Guest to host. */
    data class Ready(val ready: Boolean) : Message
    /** Host to guests: a hunt is running. */
    data class Config(val config: HuntConfig, val remainingMs: Long) : Message
    data class Pose(val playerId: String, val location: LatLng, val accuracyM: Float) : Message
    /** Guest to host it is a claim; host to guests it is the confirmed result. */
    data class PieceCollected(val seed: Long, val pieceId: Int, val playerId: String) : Message
    /** Host to guests: the authoritative roster, scores and collected pieces. */
    data class ScoreUpdate(
        val phase: Phase,
        val players: List<Player>,
        val collected: Map<Int, String>,
        val remainingMs: Long,
    ) : Message
    data class HuntEnd(val winners: List<String>, val collected: Map<Int, String>) : Message
}

/** Compact binary codec. Type names: JOIN, READY, HUNT_CONFIG, PLAYER_POSE, PIECE_COLLECTED, SCORE_UPDATE, HUNT_END. */
object Protocol {
    const val VERSION = 2
    private const val JOIN = 1
    private const val READY = 2
    private const val HUNT_CONFIG = 3
    private const val PLAYER_POSE = 4
    private const val PIECE_COLLECTED = 5
    private const val SCORE_UPDATE = 6
    private const val HUNT_END = 7
    private const val MAX_ITEMS = 64

    fun encode(message: Message): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            when (message) {
                is Message.Join -> {
                    o.writeByte(JOIN); o.writeUTF(message.playerId); o.writeUTF(message.name)
                    o.writeUTF(message.code); o.writeInt(message.version)
                }
                is Message.Ready -> { o.writeByte(READY); o.writeBoolean(message.ready) }
                is Message.Config -> {
                    val c = message.config
                    o.writeByte(HUNT_CONFIG); o.writeLong(c.seed)
                    o.writeDouble(c.origin.lat); o.writeDouble(c.origin.lng)
                    o.writeInt(c.radiusM); o.writeInt(c.pieceCount); o.writeByte(c.mode.ordinal)
                    o.writeInt(c.timeLimitSec); o.writeByte(c.difficulty.ordinal); o.writeLong(message.remainingMs)
                }
                is Message.Pose -> {
                    o.writeByte(PLAYER_POSE); o.writeUTF(message.playerId)
                    o.writeDouble(message.location.lat); o.writeDouble(message.location.lng)
                    o.writeFloat(message.accuracyM)
                }
                is Message.PieceCollected -> {
                    o.writeByte(PIECE_COLLECTED); o.writeLong(message.seed)
                    o.writeInt(message.pieceId); o.writeUTF(message.playerId)
                }
                is Message.ScoreUpdate -> {
                    o.writeByte(SCORE_UPDATE); o.writeByte(message.phase.ordinal)
                    o.writeInt(message.players.size)
                    message.players.forEach {
                        o.writeUTF(it.id); o.writeUTF(it.name); o.writeBoolean(it.isHost)
                        o.writeBoolean(it.ready); o.writeBoolean(it.connected)
                    }
                    o.writeCollected(message.collected); o.writeLong(message.remainingMs)
                }
                is Message.HuntEnd -> {
                    o.writeByte(HUNT_END); o.writeInt(message.winners.size)
                    message.winners.forEach(o::writeUTF)
                    o.writeCollected(message.collected)
                }
            }
        }
        return bytes.toByteArray()
    }

    /** Returns null for anything malformed, so a bad packet can never crash the app. */
    fun decode(data: ByteArray): Message? = runCatching {
        val i = DataInputStream(ByteArrayInputStream(data))
        when (i.readUnsignedByte()) {
            JOIN -> Message.Join(i.readUTF(), i.readUTF(), i.readUTF(), i.readInt())
            READY -> Message.Ready(i.readBoolean())
            HUNT_CONFIG -> {
                val config = HuntConfig(
                    i.readLong(), LatLng(i.readDouble(), i.readDouble()), i.readInt(), i.readInt(),
                    Mode.entries[i.readUnsignedByte()], i.readInt(), Difficulty.entries[i.readUnsignedByte()],
                )
                require(config.radiusM in 20..1000 && config.pieceCount in 1..MAX_ITEMS)
                Message.Config(config, i.readLong())
            }
            PLAYER_POSE -> Message.Pose(i.readUTF(), LatLng(i.readDouble(), i.readDouble()), i.readFloat())
            PIECE_COLLECTED -> Message.PieceCollected(i.readLong(), i.readInt(), i.readUTF())
            SCORE_UPDATE -> Message.ScoreUpdate(
                Phase.entries[i.readUnsignedByte()],
                List(i.readCount()) {
                    Player(i.readUTF(), i.readUTF(), i.readBoolean(), i.readBoolean(), i.readBoolean())
                },
                i.readCollected(), i.readLong(),
            )
            HUNT_END -> Message.HuntEnd(List(i.readCount()) { i.readUTF() }, i.readCollected())
            else -> null
        }
    }.getOrNull()

    private fun DataOutputStream.writeCollected(map: Map<Int, String>) {
        writeInt(map.size)
        map.forEach { (piece, player) -> writeInt(piece); writeUTF(player) }
    }

    private fun DataInputStream.readCount(): Int = readInt().also { require(it in 0..MAX_ITEMS) }

    private fun DataInputStream.readCollected(): Map<Int, String> =
        buildMap { repeat(readCount()) { put(readInt(), readUTF()) } }
}
