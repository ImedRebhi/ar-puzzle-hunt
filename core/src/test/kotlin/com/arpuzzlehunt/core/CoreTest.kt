package com.arpuzzlehunt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private val ORIGIN = LatLng(34.95, 8.58)

private fun config(seed: Long = 1, radius: Int = 100, count: Int = 5, mode: Mode = Mode.COOP, limit: Int = 0, level: Difficulty = Difficulty.EASY) =
    HuntConfig(seed, ORIGIN, radius, count, mode, limit, level)

/** Wires a host and one guest together through the real codec. */
private class Table {
    var time = 0L
    val host = HostSession("1234", "h", "Host") { time }
    val guest = ClientSession("g")
    var linked = true

    fun deliver(effects: List<Effect>) = effects.forEach {
        if (it is Effect.Send && linked && (it.endpoint == null || it.endpoint == "ep")) {
            guest.onMessage(Protocol.decode(Protocol.encode(it.message))!!)
        }
    }

    fun send(message: Message) = deliver(host.onMessage("ep", Protocol.decode(Protocol.encode(message))!!))

    fun join() = send(Message.Join("g", "Guest", "1234", Protocol.VERSION))

    fun startHunt(c: HuntConfig = config()) {
        join()
        send(Message.Ready(true))
        deliver(host.start(c))
    }
}

class CoreTest {
    @Test fun distanceAndBearingMatchOffsets() {
        val east = Geo.offset(ORIGIN, 100.0, 0.0)
        val south = Geo.offset(ORIGIN, 0.0, -50.0)
        assertEquals(100.0, Geo.distanceMeters(ORIGIN, east), 0.2)
        assertEquals(90.0, Geo.bearingDegrees(ORIGIN, east), 0.1)
        assertEquals(180.0, Geo.bearingDegrees(ORIGIN, south), 0.1)
        assertEquals(-10.0, wrapDegrees(350.0), 1e-9)
        assertEquals(-180.0, wrapDegrees(180.0), 1e-9)
    }

    @Test fun sameSeedSamePieces() {
        assertEquals(PieceGenerator.generate(config(42)), PieceGenerator.generate(config(42)))
        assertFalse(PieceGenerator.generate(config(42)) == PieceGenerator.generate(config(43)))
    }

    @Test fun placementRespectsLimitsForEverySetting() {
        for (radius in listOf(50, 100, 200, 400)) for (count in 5..15) for (seed in 0L until 500) {
            val pieces = PieceGenerator.generate(config(seed, radius, count))
            assertEquals(count, pieces.size)
            assertEquals((0 until count).toList(), pieces.map { it.index })
            for (p in pieces) {
                val d = Geo.distanceMeters(ORIGIN, p.location)
                assertTrue("$d in $radius", d >= PieceGenerator.minStartDistance(radius) - 0.2 && d <= radius + 0.2)
                for (q in pieces) if (p.id < q.id) {
                    // allows two rounds of relaxation in crowded layouts
                    assertTrue(Geo.distanceMeters(p.location, q.location) >= PieceGenerator.minSpacing(radius) * 0.8)
                }
            }
        }
    }

    @Test fun headingWorksFlatUprightAndTilted() {
        assertEquals(90.0, headingFromAxes(1f, 0f, 0f, 0f)!!, 1e-6) // flat, top points east
        assertEquals(90.0, headingFromAxes(0f, 0f, 1f, 0f)!!, 1e-6) // upright, camera looks east
        assertEquals(90.0, headingFromAxes(0.7f, 0f, 0.7f, 0f)!!, 1e-6)
        assertNull(headingFromAxes(1f, 0f, -1f, 0f))
    }

    @Test fun smootherCrossesNorthWithoutSpinning() {
        val s = AngleSmoother(0.5)
        s.add(350.0)
        assertEquals(0.0, wrapDegrees(s.add(10.0)), 1e-6)
    }

    @Test fun arPlacementPointsTheRightWay() {
        val cam = Vec3(0f, 0f, 0f)
        // Session started facing east (offset 90): a piece due east is straight ahead on -Z.
        val ahead = ArMath.place(cam, bearingDeg = 90.0, northOffsetDeg = 90.0, distanceM = 4.0)
        assertEquals(0f, ahead.x, 1e-4f)
        assertEquals(-4f, ahead.z, 1e-4f)
        // Due south is then to the right, on +X.
        assertEquals(4f, ArMath.place(cam, 180.0, 90.0, 4.0).x, 1e-4f)
        assertEquals(90.0, ArMath.yawDegrees(1f, 0f), 1e-6)
        assertEquals(0.0, ArMath.aimErrorDegrees(cam, Vec3(0f, 0f, -1f), ahead), 0.1)
        assertEquals(180.0, ArMath.aimErrorDegrees(cam, Vec3(0f, 0f, 1f), ahead), 0.1)
    }

    @Test fun collectRadiusIsBounded() {
        assertEquals(10.0, Rules.collectRadius(3f), 0.0)
        assertEquals(12.0, Rules.collectRadius(12f), 0.0)
        assertEquals(15.0, Rules.collectRadius(80f), 0.0)
    }

    @Test fun badPacketsAreIgnored() {
        assertNull(Protocol.decode(ByteArray(0)))
        assertNull(Protocol.decode(byteArrayOf(99)))
        assertNull(Protocol.decode(byteArrayOf(6, 0, 127, 127, 127, 127)))
        val random = Random(7)
        repeat(20_000) { Protocol.decode(random.nextBytes(random.nextInt(60))) } // must not throw
    }

    @Test fun wrongCodeOrLateStrangerIsKicked() {
        val t = Table()
        assertTrue(t.host.onMessage("x", Message.Join("x", "X", "0000", Protocol.VERSION)).single() is Effect.Kick)
        t.startHunt()
        assertTrue(t.host.onMessage("y", Message.Join("y", "Y", "1234", Protocol.VERSION)).single() is Effect.Kick)
    }

    @Test fun cannotStartUntilGuestIsReady() {
        val t = Table()
        t.join()
        assertFalse(t.host.canStart)
        assertTrue(t.host.start(config()).isEmpty())
        t.send(Message.Ready(true))
        assertTrue(t.host.canStart)
    }

    @Test fun bothSidesSeeTheSameHuntAndFinishIt() {
        val t = Table()
        t.startHunt()
        assertEquals(t.host.state.pieces, t.guest.state.pieces)
        t.deliver(t.host.collectByHost(0))
        assertEquals("h", t.guest.state.collected[0])
        for (id in 1..4) t.send(t.guest.claim(id)!!)
        assertEquals(Phase.ENDED, t.host.state.phase)
        assertEquals(Phase.ENDED, t.guest.state.phase)
        assertEquals(1, t.guest.state.score("h"))
        assertEquals(4, t.guest.state.score("g"))
        assertEquals(listOf("h", "g"), t.guest.state.winners)
    }

    @Test fun firstClaimWins() {
        val t = Table()
        t.startHunt()
        val late = t.guest.claim(2)!!
        t.linked = false
        t.deliver(t.host.collectByHost(2))
        t.linked = true
        t.send(late)
        assertEquals("h", t.host.state.collected[2])
        assertEquals("h", t.guest.state.collected[2])
        assertTrue(t.guest.pending.isEmpty())
    }

    @Test fun reconnectKeepsScoreAndDeliversPendingClaim() {
        val t = Table()
        t.startHunt()
        t.send(t.guest.claim(0)!!)
        t.linked = false
        t.host.onDisconnected("ep")
        assertFalse(t.host.state.player("g")!!.connected)
        t.guest.claim(1)
        t.linked = true
        t.join()
        t.guest.pendingClaims().forEach { t.send(it) }
        assertEquals(2, t.host.state.score("g"))
        assertEquals(2, t.guest.state.score("g"))
        assertTrue(t.host.state.player("g")!!.connected)
    }

    @Test fun raceEndsOnTimeAndRematchResets() {
        val t = Table()
        t.startHunt(config(mode = Mode.RACE, limit = 60))
        t.send(t.guest.claim(3)!!)
        t.time = 59_000
        assertTrue(t.host.tick().isEmpty())
        t.time = 60_000
        t.deliver(t.host.tick())
        assertEquals(listOf("g"), t.guest.state.winners)
        t.deliver(t.host.rematch())
        assertEquals(Phase.LOBBY, t.guest.state.phase)
        assertTrue(t.guest.state.collected.isEmpty())
        assertFalse(t.host.canStart)
    }

    @Test fun hardModeOnlyAcceptsTheNextPiece() {
        val t = Table()
        t.startHunt(config(level = Difficulty.HARD))
        assertEquals(Difficulty.HARD, t.guest.state.config!!.difficulty)
        assertNull(t.guest.claim(2))
        t.deliver(t.host.collectByHost(3))
        assertTrue(t.host.state.collected.isEmpty())
        t.linked = false
        t.guest.claim(0)!!
        t.guest.claim(1)!! // allowed: piece 0 is already pending
        t.linked = true
        t.guest.pendingClaims().forEach { t.send(it) }
        assertEquals(setOf(0, 1), t.host.state.collected.keys)
        assertEquals(listOf(2), t.guest.state.targets().map { it.id })
    }

    @Test fun staleClaimFromPreviousHuntIsRejected() {
        val t = Table()
        t.startHunt(config(seed = 1))
        val stale = t.guest.claim(0)!!
        (0..4).forEach { t.deliver(t.host.collectByHost(it)) }
        t.deliver(t.host.rematch())
        t.send(Message.Ready(true))
        t.deliver(t.host.start(config(seed = 2)))
        t.send(stale)
        assertTrue(t.host.state.collected.isEmpty())
    }
}
