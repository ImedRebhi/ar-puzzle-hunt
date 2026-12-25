package com.arpuzzlehunt.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*

/** Thin wrapper over Nearby Connections. All callbacks arrive on the main thread. */
class NearbyTransport(context: Context, private val listener: Listener) {
    interface Listener {
        fun onConnected(endpoint: String)
        fun onDisconnected(endpoint: String)
        fun onBytes(endpoint: String, bytes: ByteArray)
        fun onStatus(message: String)
    }

    private val client = Nearby.getConnectionsClient(context.applicationContext)
    private val handler = Handler(Looper.getMainLooper())
    private val strategy = Strategy.P2P_STAR
    private val serviceId = "com.arpuzzlehunt.HUNT"
    private var localName = ""
    private var wantedCode: String? = null
    private var connecting = false
    private val connected = mutableSetOf<String>()
    private var generation = 0

    fun host(code: String, hostName: String) {
        stop()
        localName = "APH|$code|$hostName"
        val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
        client.startAdvertising(localName, serviceId, lifecycle, options)
            .addOnSuccessListener { listener.onStatus("Waiting for players") }
            .addOnFailureListener { listener.onStatus("Could not host: ${it.message}. Check Bluetooth and Wi-Fi are on.") }
    }

    fun join(code: String, playerName: String) {
        stop()
        localName = playerName
        wantedCode = code
        discover()
    }

    private fun discover() {
        val code = wantedCode ?: return
        val mine = generation
        connecting = false
        client.stopDiscovery()
        listener.onStatus("Searching for room $code")
        val options = DiscoveryOptions.Builder().setStrategy(strategy).build()
        client.startDiscovery(serviceId, discovery, options).addOnFailureListener {
            listener.onStatus("Search failed: ${it.message}. Check Bluetooth, Wi-Fi and Location are on.")
            retry(mine)
        }
    }

    /** [mine] stops a retry scheduled before stop() from restarting an abandoned session. */
    private fun retry(mine: Int) {
        handler.postDelayed({ if (mine == generation && connected.isEmpty()) discover() }, 3000)
    }

    fun send(endpoint: String, bytes: ByteArray) {
        client.sendPayload(endpoint, Payload.fromBytes(bytes))
    }

    fun disconnect(endpoint: String) {
        client.disconnectFromEndpoint(endpoint)
        connected -= endpoint
    }

    fun stop() {
        generation++
        wantedCode = null
        connecting = false
        connected.clear()
        handler.removeCallbacksAndMessages(null)
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpoint: String, info: DiscoveredEndpointInfo) {
            val code = wantedCode ?: return
            if (connecting || !info.endpointName.startsWith("APH|$code|")) return
            connecting = true
            val mine = generation
            listener.onStatus("Found room $code, connecting")
            client.requestConnection(localName, endpoint, lifecycle).addOnFailureListener {
                listener.onStatus("Connection failed, retrying")
                retry(mine)
            }
        }

        override fun onEndpointLost(endpoint: String) = Unit
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpoint: String, info: ConnectionInfo) {
            // Auto-accept: the room code filters who connects, and the host checks it again in JOIN.
            // It is not a security boundary.
            client.acceptConnection(endpoint, payloads)
        }

        override fun onConnectionResult(endpoint: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                connected += endpoint
                if (wantedCode != null) client.stopDiscovery()
                listener.onConnected(endpoint)
            } else if (wantedCode != null) {
                retry(generation)
            }
        }

        override fun onDisconnected(endpoint: String) {
            connected -= endpoint
            listener.onDisconnected(endpoint)
            if (wantedCode != null) retry(generation)
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpoint: String, payload: Payload) {
            payload.asBytes()?.let { listener.onBytes(endpoint, it) }
        }

        override fun onPayloadTransferUpdate(endpoint: String, update: PayloadTransferUpdate) = Unit
    }
}
