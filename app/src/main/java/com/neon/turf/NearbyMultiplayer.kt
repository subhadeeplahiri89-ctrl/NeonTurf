package com.neon.turf

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

enum class NearbyRole { IDLE, HOST, CLIENT }

data class DiscoveredRoom(
    val endpointId: String,
    val hostName: String
)

class NearbyMultiplayer(context: Context) {
    private val serviceId = "com.neon.turf.p2p"
    private val strategy = Strategy.P2P_STAR
    private val client = Nearby.getConnectionsClient(context.applicationContext)

    var role by mutableStateOf(NearbyRole.IDLE)
    var statusText by mutableStateOf("Choose Host or Join")
    var isConnecting by mutableStateOf(false)
    var connectedHostName by mutableStateOf("")
    var localSlotId by mutableIntStateOf(0)

    val discoveredRooms = mutableStateListOf<DiscoveredRoom>()
    val lobbyPlayers = mutableStateListOf<LobbyPlayer>()

    private val connectedClients = LinkedHashMap<String, LobbyPlayer>()
    private val clientToSlot = HashMap<String, Int>()
    private var hostProfileCache: PlayerProgress? = null
    private var localProfileCache: PlayerProgress? = null
    private var targetHostEndpointId: String? = null
    private var inMatch: Boolean = false

    // Callbacks wired by the root app
    var onStartMatch: ((localSlotId: Int, difficulty: Difficulty, roster: List<LobbyPlayer>) -> Unit)? = null
    var onStateReceived: ((String) -> Unit)? = null
    var onEventReceived: ((type: String, x: Float, y: Float, ownerId: Int) -> Unit)? = null
    var onGameOverReceived: ((List<Pair<Int, Int>>) -> Unit)? = null
    var onRemoteInput: ((slotId: Int, angleRad: Float, active: Boolean, useTurbo: Boolean, useFreeze: Boolean) -> Unit)? = null
    var onClientLeftMidMatch: ((slotId: Int) -> Unit)? = null
    var onHostDisconnected: (() -> Unit)? = null
    var onReturnToLobby: (() -> Unit)? = null

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val bytes = payload.asBytes() ?: return
            val msg = String(bytes, Charsets.UTF_8)
            handleMessage(endpointId, msg)
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (role != NearbyRole.CLIENT) return
            val name = sanitizeNickname(info.endpointName)
            if (discoveredRooms.none { it.endpointId == endpointId }) {
                discoveredRooms.add(DiscoveredRoom(endpointId, name))
            }
            statusText = "Found ${discoveredRooms.size} room(s) nearby"
        }

        override fun onEndpointLost(endpointId: String) {
            discoveredRooms.removeAll { it.endpointId == endpointId }
            if (discoveredRooms.isEmpty() && targetHostEndpointId == null && role == NearbyRole.CLIENT) {
                statusText = "Searching for rooms via Bluetooth / Wi-Fi..."
            }
        }
    }

    private val connectionCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            when (role) {
                NearbyRole.HOST -> {
                    if (connectedClients.size < 3 && !inMatch) {
                        client.acceptConnection(endpointId, payloadCallback)
                        statusText = "Connecting ${sanitizeNickname(info.endpointName)}..."
                    } else {
                        client.rejectConnection(endpointId)
                    }
                }
                NearbyRole.CLIENT -> {
                    if (endpointId == targetHostEndpointId) {
                        connectedHostName = sanitizeNickname(info.endpointName)
                        client.acceptConnection(endpointId, payloadCallback)
                        statusText = "Joining $connectedHostName..."
                    } else {
                        client.rejectConnection(endpointId)
                    }
                }
                NearbyRole.IDLE -> client.rejectConnection(endpointId)
            }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            isConnecting = false
            if (result.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                when (role) {
                    NearbyRole.HOST -> {
                        val slot = connectedClients.size + 1
                        val placeholder = LobbyPlayer(
                            slotId = slot,
                            endpointId = endpointId,
                            nickname = "PLAYER ${slot + 1}",
                            design = CarDesign.DRIFT_X,
                            color = CarColor.PINK,
                            sticker = CarSticker.NONE,
                            isHost = false,
                            isBot = false
                        )
                        connectedClients[endpointId] = placeholder
                        rebuildHostLobbyAndBroadcast()
                        statusText = "${connectedClients.size + 1}/4 players connected"
                    }
                    NearbyRole.CLIENT -> {
                        statusText = "Connected to $connectedHostName! Waiting for Host..."
                        val p = localProfileCache ?: PlayerProgress()
                        val hello = "HELLO|${sanitizeNickname(p.nickname)}|${p.selectedDesign.id}|${p.selectedColor.id}|${p.selectedSticker.id}"
                        sendBytes(endpointId, hello)
                    }
                    NearbyRole.IDLE -> {}
                }
            } else {
                if (role == NearbyRole.CLIENT) {
                    targetHostEndpointId = null
                    statusText = "Could not connect. Try again."
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            when (role) {
                NearbyRole.HOST -> {
                    val slotLeft = clientToSlot.remove(endpointId)
                    connectedClients.remove(endpointId)
                    if (inMatch && slotLeft != null) {
                        onClientLeftMidMatch?.invoke(slotLeft)
                    } else {
                        rebuildHostLobbyAndBroadcast()
                    }
                    statusText = "${connectedClients.size + 1}/4 players connected"
                }
                NearbyRole.CLIENT -> {
                    if (endpointId == targetHostEndpointId) {
                        targetHostEndpointId = null
                        inMatch = false
                        connectedHostName = ""
                        lobbyPlayers.clear()
                        statusText = "Host disconnected"
                        onHostDisconnected?.invoke()
                    }
                }
                NearbyRole.IDLE -> {}
            }
        }
    }

    fun startHosting(profile: PlayerProgress) {
        stopAll()
        role = NearbyRole.HOST
        localSlotId = 0
        hostProfileCache = profile
        localProfileCache = profile
        inMatch = false
        statusText = "Advertising room '${sanitizeNickname(profile.nickname)}'..."
        rebuildHostLobbyAndBroadcast()

        val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
        client.startAdvertising(
            sanitizeNickname(profile.nickname),
            serviceId,
            connectionCallback,
            options
        ).addOnSuccessListener {
            statusText = "Room open! Waiting for friends via BT / Wi-Fi..."
        }.addOnFailureListener {
            statusText = "Hosting failed. Turn on Bluetooth & Location."
        }
    }

    fun startDiscovering() {
        stopAll()
        role = NearbyRole.CLIENT
        inMatch = false
        statusText = "Searching for rooms via Bluetooth / Wi-Fi..."
        val options = DiscoveryOptions.Builder().setStrategy(strategy).build()
        client.startDiscovery(serviceId, discoveryCallback, options)
            .addOnFailureListener {
                statusText = "Scan failed. Turn on Bluetooth & Location."
            }
    }

    fun joinRoom(room: DiscoveredRoom, profile: PlayerProgress) {
        if (role != NearbyRole.CLIENT) return
        localProfileCache = profile
        targetHostEndpointId = room.endpointId
        isConnecting = true
        statusText = "Requesting to join ${room.hostName}..."
        client.stopDiscovery()
        client.requestConnection(
            sanitizeNickname(profile.nickname),
            room.endpointId,
            connectionCallback
        ).addOnFailureListener {
            isConnecting = false
            targetHostEndpointId = null
            statusText = "Join failed. Rescanning..."
            startDiscovering()
        }
    }

    fun hostLaunchMatch(difficulty: Difficulty, hostProfile: PlayerProgress): List<LobbyPlayer> {
        hostProfileCache = hostProfile
        inMatch = true
        client.stopAdvertising()

        val usedColors = mutableSetOf<CarColor>()
        val finalRoster = ArrayList<LobbyPlayer>(4)
        clientToSlot.clear()

        // Slot 0 = Host
        usedColors.add(hostProfile.selectedColor)
        finalRoster.add(
            LobbyPlayer(
                slotId = 0,
                endpointId = "HOST",
                nickname = sanitizeNickname(hostProfile.nickname),
                design = hostProfile.selectedDesign,
                color = hostProfile.selectedColor,
                sticker = hostProfile.selectedSticker,
                isHost = true,
                isBot = false
            )
        )

        // Slots 1..k = Connected human friends
        for ((epId, p) in connectedClients) {
            val slot = finalRoster.size
            if (slot >= 4) break
            val assignedColor = if (p.color !in usedColors) p.color
            else CarColor.entries.first { it !in usedColors }
            usedColors.add(assignedColor)
            clientToSlot[epId] = slot
            finalRoster.add(
                p.copy(slotId = slot, color = assignedColor, isHost = false, isBot = false)
            )
        }

        // Fill remaining slots with AI bots
        val botNames = listOf("VEX", "NOVA", "BLITZ")
        val botDesigns = listOf(CarDesign.DRIFT_X, CarDesign.HYPER_V, CarDesign.CYBER_RX)
        var bIdx = 0
        while (finalRoster.size < 4) {
            val slot = finalRoster.size
            val col = CarColor.entries.first { it !in usedColors }
            usedColors.add(col)
            finalRoster.add(
                LobbyPlayer(
                    slotId = slot,
                    endpointId = "BOT_$slot",
                    nickname = botNames[bIdx % botNames.size],
                    design = botDesigns[bIdx % botDesigns.size],
                    color = col,
                    sticker = CarSticker.NONE,
                    isHost = false,
                    isBot = true
                )
            )
            bIdx++
        }

        val serializedRoster = finalRoster.joinToString(";") {
            "${it.slotId},${it.endpointId},${sanitizeNickname(it.nickname)},${it.design.id},${it.color.id},${it.sticker.id},${if (it.isBot) 1 else 0}"
        }

        // Send personalized START packet to each client with its exact assigned slot ID
        for ((epId, slot) in clientToSlot) {
            sendBytes(epId, "START|$slot|${difficulty.name}|$serializedRoster")
        }

        return finalRoster
    }

    fun sendHostState(statePayload: String) {
        if (role != NearbyRole.HOST || connectedClients.isEmpty()) return
        val bytes = Payload.fromBytes("STATE|$statePayload".toByteArray(Charsets.UTF_8))
        try {
            client.sendPayload(connectedClients.keys.toList(), bytes)
        } catch (_: Throwable) {
        }
    }

    fun sendHostEvent(type: String, x: Float, y: Float, ownerId: Int) {
        if (role != NearbyRole.HOST || connectedClients.isEmpty()) return
        val msg = "EVT|$type|${x.toInt()}|${y.toInt()}|$ownerId"
        val bytes = Payload.fromBytes(msg.toByteArray(Charsets.UTF_8))
        try {
            client.sendPayload(connectedClients.keys.toList(), bytes)
        } catch (_: Throwable) {
        }
    }

    fun sendHostGameOver(pairs: List<Pair<Int, Int>>) {
        if (role != NearbyRole.HOST || connectedClients.isEmpty()) return
        val body = pairs.joinToString(";") { "${it.first},${it.second}" }
        val bytes = Payload.fromBytes("OVER|$body".toByteArray(Charsets.UTF_8))
        try {
            client.sendPayload(connectedClients.keys.toList(), bytes)
        } catch (_: Throwable) {
        }
    }

    fun sendHostReturnToLobby() {
        inMatch = false
        if (role == NearbyRole.HOST) {
            val hp = hostProfileCache
            if (hp != null) {
                val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
                client.startAdvertising(sanitizeNickname(hp.nickname), serviceId, connectionCallback, options)
            }
            rebuildHostLobbyAndBroadcast()
            if (connectedClients.isNotEmpty()) {
                val bytes = Payload.fromBytes("BACK".toByteArray(Charsets.UTF_8))
                try {
                    client.sendPayload(connectedClients.keys.toList(), bytes)
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun sendClientInput(angleRad: Float, active: Boolean, useTurbo: Boolean, useFreeze: Boolean) {
        val hostEp = targetHostEndpointId ?: return
        if (role != NearbyRole.CLIENT) return
        val angStr = "%.2f".format(java.util.Locale.US, angleRad)
        val msg = "INPUT|$angStr|${if (active) 1 else 0}|${if (useTurbo) 1 else 0}|${if (useFreeze) 1 else 0}"
        sendBytes(hostEp, msg)
    }

    fun stopMatchKeepLobby() {
        inMatch = false
    }

    fun stopAll() {
        try {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        } catch (_: Throwable) {
        }
        connectedClients.clear()
        clientToSlot.clear()
        discoveredRooms.clear()
        lobbyPlayers.clear()
        targetHostEndpointId = null
        connectedHostName = ""
        isConnecting = false
        inMatch = false
        role = NearbyRole.IDLE
        localSlotId = 0
        statusText = "Choose Host or Join"
    }

    private fun rebuildHostLobbyAndBroadcast() {
        val hp = hostProfileCache ?: return
        val list = ArrayList<LobbyPlayer>(4)
        list.add(
            LobbyPlayer(
                slotId = 0,
                endpointId = "HOST",
                nickname = sanitizeNickname(hp.nickname),
                design = hp.selectedDesign,
                color = hp.selectedColor,
                sticker = hp.selectedSticker,
                isHost = true,
                isBot = false
            )
        )
        connectedClients.values.forEachIndexed { i, p ->
            list.add(p.copy(slotId = i + 1))
        }
        lobbyPlayers.clear()
        lobbyPlayers.addAll(list)

        if (connectedClients.isNotEmpty()) {
            val serialized = list.joinToString(";") {
                "${it.slotId},${it.endpointId},${sanitizeNickname(it.nickname)},${it.design.id},${it.color.id},${it.sticker.id},${if (it.isHost) 1 else 0}"
            }
            val bytes = Payload.fromBytes("LOBBY|$serialized".toByteArray(Charsets.UTF_8))
            try {
                client.sendPayload(connectedClients.keys.toList(), bytes)
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleMessage(endpointId: String, msg: String) {
        try {
            val parts = msg.split("|")
            if (parts.isEmpty()) return
            when (parts[0]) {
                "HELLO" -> {
                    if (role == NearbyRole.HOST && parts.size >= 5) {
                        val existing = connectedClients[endpointId] ?: return
                        connectedClients[endpointId] = existing.copy(
                            nickname = sanitizeNickname(parts[1]),
                            design = CarDesign.fromId(parts[2]),
                            color = CarColor.fromId(parts[3]),
                            sticker = CarSticker.fromId(parts[4])
                        )
                        rebuildHostLobbyAndBroadcast()
                        statusText = "${connectedClients.size + 1}/4 players ready"
                    }
                }
                "LOBBY" -> {
                    if (role == NearbyRole.CLIENT && parts.size >= 2 && parts[1].isNotEmpty()) {
                        val parsed = parts[1].split(";").mapNotNull { row ->
                            val f = row.split(",")
                            if (f.size < 7) null
                            else LobbyPlayer(
                                slotId = f[0].toIntOrNull() ?: 0,
                                endpointId = f[1],
                                nickname = sanitizeNickname(f[2]),
                                design = CarDesign.fromId(f[3]),
                                color = CarColor.fromId(f[4]),
                                sticker = CarSticker.fromId(f[5]),
                                isHost = f[6] == "1",
                                isBot = false
                            )
                        }
                        lobbyPlayers.clear()
                        lobbyPlayers.addAll(parsed)
                        statusText = "Lobby ready (${parsed.size}/4 players)"
                    }
                }
                "START" -> {
                    if (role == NearbyRole.CLIENT && parts.size >= 4) {
                        val assignedSlot = parts[1].toIntOrNull() ?: 1
                        val diff = Difficulty.entries.firstOrNull { it.name == parts[2] } ?: Difficulty.PRO
                        val roster = parts[3].split(";").mapNotNull { row ->
                            val f = row.split(",")
                            if (f.size < 7) null
                            else LobbyPlayer(
                                slotId = f[0].toIntOrNull() ?: 0,
                                endpointId = f[1],
                                nickname = sanitizeNickname(f[2]),
                                design = CarDesign.fromId(f[3]),
                                color = CarColor.fromId(f[4]),
                                sticker = CarSticker.fromId(f[5]),
                                isHost = f[0] == "0",
                                isBot = f[6] == "1"
                            )
                        }
                        localSlotId = assignedSlot
                        inMatch = true
                        onStartMatch?.invoke(assignedSlot, diff, roster)
                    }
                }
                "INPUT" -> {
                    if (role == NearbyRole.HOST && parts.size >= 5) {
                        val slot = clientToSlot[endpointId] ?: return
                        val ang = parts[1].toFloatOrNull() ?: 0f
                        val active = parts[2] == "1"
                        val useTurbo = parts[3] == "1"
                        val useFreeze = parts[4] == "1"
                        onRemoteInput?.invoke(slot, ang, active, useTurbo, useFreeze)
                    }
                }
                "STATE" -> {
                    if (role == NearbyRole.CLIENT && parts.size >= 2) {
                        onStateReceived?.invoke(msg.removePrefix("STATE|"))
                    }
                }
                "EVT" -> {
                    if (role == NearbyRole.CLIENT && parts.size >= 5) {
                        onEventReceived?.invoke(
                            parts[1],
                            parts[2].toFloatOrNull() ?: ARENA_W / 2f,
                            parts[3].toFloatOrNull() ?: ARENA_H / 2f,
                            parts[4].toIntOrNull() ?: 0
                        )
                    }
                }
                "OVER" -> {
                    if (role == NearbyRole.CLIENT && parts.size >= 2) {
                        val pairs = parts[1].split(";").mapNotNull { row ->
                            val f = row.split(",")
                            if (f.size < 2) null
                            else (f[0].toIntOrNull() ?: 0) to (f[1].toIntOrNull() ?: 0)
                        }
                        inMatch = false
                        onGameOverReceived?.invoke(pairs)
                    }
                }
                "BACK" -> {
                    if (role == NearbyRole.CLIENT) {
                        inMatch = false
                        onReturnToLobby?.invoke()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun sendBytes(endpointId: String, text: String) {
        try {
            client.sendPayload(endpointId, Payload.fromBytes(text.toByteArray(Charsets.UTF_8)))
        } catch (_: Throwable) {
        }
    }
}
