package com.neon.turf

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.math.roundToInt

enum class NetRole { NONE, HOST, CLIENT }

enum class NetPhase {
    IDLE,
    HOSTING,
    DISCOVERING,
    CONNECTING,
    LOBBY,
    IN_MATCH,
    ERROR
}

data class PeerProfile(
    val peerId: String,
    val slot: Int,
    val nickname: String,
    val designId: String,
    val colorId: String,
    val stickerId: String,
    val engineLv: Int = 1,
    val widthLv: Int = 1,
    val nitroLv: Int = 1,
    val magnetLv: Int = 1,
    val ready: Boolean = false,
    val isHost: Boolean = false
)

data class DiscoveredRoom(
    val endpointId: String,
    val hostName: String
)

data class NetCarState(
    val slot: Int,
    val x: Float,
    val y: Float,
    val angle: Float,
    val steer: Float,
    val boost: Float,
    val freeze: Float,
    val mega: Float
)

data class NetPowerUpState(
    val x: Float,
    val y: Float,
    val typeOrdinal: Int
)

data class NetSnapshot(
    val timeLeft: Float,
    val countdown: Float,
    val cars: List<NetCarState>,
    val powerUps: List<NetPowerUpState>,
    val scores: IntArray,
    val gridDeltas: IntArray
)

data class NetClientInput(
    val slot: Int,
    val active: Boolean,
    val dx: Float,
    val dy: Float,
    val action: String? = null
)

data class NetGameEvent(
    val type: String,
    val slot: Int,
    val x: Float,
    val y: Float
)

data class NearbyUiState(
    val role: NetRole = NetRole.NONE,
    val phase: NetPhase = NetPhase.IDLE,
    val statusText: String = "Offline ready",
    val myPeerId: String = "",
    val mySlot: Int = 0,
    val discoveredRooms: List<DiscoveredRoom> = emptyList(),
    val roster: List<PeerProfile> = emptyList(),
    val errorText: String? = null
)

interface NearbyGameListener {
    fun onMatchStart(roster: List<PeerProfile>, mySlot: Int, roundSec: Float)
    fun onClientInput(input: NetClientInput)
    fun onHostSnapshot(snapshot: NetSnapshot)
    fun onGameEvent(event: NetGameEvent)
    fun onPeerAvatar(slot: Int, jpegBytes: ByteArray)
}

class NearbyMultiplayer(private val context: Context) {

    companion object {
        private const val SERVICE_ID = "com.neon.turf.nearby.v3"
        private const val ROOM_PREFIX = "NT|"
        private const val MAX_CLIENTS = 3
        private const val MAX_AVATAR_BYTES = 10_000

        fun requiredPermissions(): Array<String> {
            return when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.NEARBY_WIFI_DEVICES,
                    Manifest.permission.ACCESS_FINE_LOCATION
                )
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION
                )
                else -> arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION
                )
            }
        }
    }

    private val client by lazy { Nearby.getConnectionsClient(context) }
    private val localPeerId: String = UUID.randomUUID().toString().take(12)
    private val strategy = Strategy.P2P_STAR

    private val _state = MutableStateFlow(NearbyUiState(myPeerId = localPeerId))
    val state: StateFlow<NearbyUiState> = _state.asStateFlow()

    private var listener: NearbyGameListener? = null
    private var localProfile: PeerProfile = PeerProfile(
        peerId = localPeerId,
        slot = 0,
        nickname = "Player",
        designId = "APEX_GT",
        colorId = "CYAN",
        stickerId = "NONE",
        ready = true,
        isHost = false
    )

    private var role: NetRole = NetRole.NONE
    private var hostEndpointId: String? = null
    private val endpointToProfile = LinkedHashMap<String, PeerProfile>()
    private val discoveredMap = LinkedHashMap<String, DiscoveredRoom>()
    private val pendingSlotByEndpoint = HashMap<String, Int>()
    private val slotToEndpoint = HashMap<Int, String>()
    private var cachedAvatarBytes: ByteArray? = null

    fun setListener(next: NearbyGameListener?) {
        listener = next
    }

    fun hasPermissions(): Boolean {
        return requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun updateLocalProfile(
        nickname: String,
        designId: String,
        colorId: String,
        stickerId: String,
        engineLv: Int,
        widthLv: Int,
        nitroLv: Int,
        magnetLv: Int,
        avatarBytes: ByteArray? = null
    ) {
        val cleanName = nickname.trim().take(14).ifEmpty { "Player" }
        cachedAvatarBytes = avatarBytes?.takeIf { it.size in 1..MAX_AVATAR_BYTES }
        localProfile = localProfile.copy(
            nickname = cleanName,
            designId = designId,
            colorId = colorId,
            stickerId = stickerId,
            engineLv = engineLv,
            widthLv = widthLv,
            nitroLv = nitroLv,
            magnetLv = magnetLv
        )
        if (role == NetRole.HOST) {
            localProfile = localProfile.copy(slot = 0, isHost = true, ready = true)
            pushRosterUpdate()
        } else if (role == NetRole.CLIENT && hostEndpointId != null) {
            sendHelloToHost()
        }
    }

    fun startHosting() {
        if (!hasPermissions()) {
            reportError("Grant Bluetooth & Wi-Fi permissions first.")
            return
        }
        leaveSession()
        role = NetRole.HOST
        localProfile = localProfile.copy(slot = 0, isHost = true, ready = true)
        updateState {
            it.copy(
                role = NetRole.HOST,
                phase = NetPhase.HOSTING,
                mySlot = 0,
                statusText = "Starting room...",
                roster = listOf(localProfile),
                discoveredRooms = emptyList(),
                errorText = null
            )
        }

        val options = AdvertisingOptions.Builder()
            .setStrategy(strategy)
            .build()

        client.startAdvertising(
            "$ROOM_PREFIX${localProfile.nickname}",
            SERVICE_ID,
            lifecycleCallback,
            options
        ).addOnSuccessListener {
            updateState {
                it.copy(
                    phase = NetPhase.LOBBY,
                    statusText = "Hosting as ${localProfile.nickname} (waiting for friends)"
                )
            }
        }.addOnFailureListener { ex ->
            reportError("Could not host room: ${ex.localizedMessage ?: "unknown error"}")
        }
    }

    fun startDiscovery() {
        if (!hasPermissions()) {
            reportError("Grant Bluetooth & Wi-Fi permissions first.")
            return
        }
        leaveSession()
        role = NetRole.CLIENT
        localProfile = localProfile.copy(isHost = false, ready = true)
        updateState {
            it.copy(
                role = NetRole.CLIENT,
                phase = NetPhase.DISCOVERING,
                statusText = "Scanning nearby Wi-Fi / Bluetooth...",
                discoveredRooms = emptyList(),
                roster = emptyList(),
                errorText = null
            )
        }

        val options = DiscoveryOptions.Builder()
            .setStrategy(strategy)
            .build()

        client.startDiscovery(
            SERVICE_ID,
            discoveryCallback,
            options
        ).addOnFailureListener { ex ->
            reportError("Could not scan nearby: ${ex.localizedMessage ?: "unknown error"}")
        }
    }

    fun joinRoom(endpointId: String) {
        val room = discoveredMap[endpointId] ?: return
        updateState {
            it.copy(
                phase = NetPhase.CONNECTING,
                statusText = "Connecting to ${room.hostName}...",
                errorText = null
            )
        }
        client.requestConnection(
            "$ROOM_PREFIX${localProfile.nickname}",
            endpointId,
            lifecycleCallback
        ).addOnFailureListener { ex ->
            reportError("Join failed: ${ex.localizedMessage ?: "try again"}")
        }
    }

    fun setClientReady(ready: Boolean) {
        localProfile = localProfile.copy(ready = ready)
        if (role == NetRole.CLIENT && hostEndpointId != null) {
            sendHelloToHost()
        } else if (role == NetRole.HOST) {
            pushRosterUpdate()
        }
    }

    fun broadcastMatchStart(roundSec: Float) {
        if (role != NetRole.HOST) return
        client.stopAdvertising()
        val roster = buildHostRoster()
        val arr = JSONArray()
        roster.forEach { arr.put(encodeProfile(it)) }

        val msg = JSONObject()
            .put("t", "START")
            .put("rs", roundSec.toDouble())
            .put("r", arr)

        sendJsonToClients(msg)
        updateState { it.copy(phase = NetPhase.IN_MATCH, roster = roster, statusText = "Race live") }
        listener?.onMatchStart(roster, 0, roundSec)
    }

    fun sendClientInput(active: Boolean, dx: Float, dy: Float, action: String? = null) {
        if (role != NetRole.CLIENT) return
        val hostId = hostEndpointId ?: return
        val msg = JSONObject()
            .put("t", "IN")
            .put("s", _state.value.mySlot)
            .put("a", active)
            .put("x", round2(dx))
            .put("y", round2(dy))
        if (action != null) {
            msg.put("act", action)
        }
        sendJson(hostId, msg)
    }

    fun broadcastSnapshot(snapshot: NetSnapshot) {
        if (role != NetRole.HOST || slotToEndpoint.isEmpty()) return

        val carsArr = JSONArray()
        for (c in snapshot.cars) {
            carsArr.put(
                JSONArray()
                    .put(c.slot)
                    .put(round1(c.x))
                    .put(round1(c.y))
                    .put(round2(c.angle))
                    .put(round2(c.steer))
                    .put(round1(c.boost))
                    .put(round1(c.freeze))
                    .put(round1(c.mega))
            )
        }

        val pArr = JSONArray()
        for (p in snapshot.powerUps) {
            pArr.put(
                JSONArray()
                    .put(round1(p.x))
                    .put(round1(p.y))
                    .put(p.typeOrdinal)
            )
        }

        val sArr = JSONArray()
        snapshot.scores.forEach { sArr.put(it) }

        val gArr = JSONArray()
        snapshot.gridDeltas.forEach { gArr.put(it) }

        val msg = JSONObject()
            .put("t", "SNAP")
            .put("tm", round1(snapshot.timeLeft))
            .put("cd", round1(snapshot.countdown))
            .put("c", carsArr)
            .put("p", pArr)
            .put("s", sArr)
            .put("g", gArr)

        sendJsonToClients(msg)
    }

    fun broadcastEvent(event: NetGameEvent) {
        if (role != NetRole.HOST || slotToEndpoint.isEmpty()) return
        val msg = JSONObject()
            .put("t", "EVT")
            .put("et", event.type)
            .put("s", event.slot)
            .put("x", round1(event.x))
            .put("y", round1(event.y))
        sendJsonToClients(msg)
    }

    fun broadcastLocalAvatar() {
        val bytes = cachedAvatarBytes ?: return
        if (bytes.isEmpty() || bytes.size > MAX_AVATAR_BYTES) return
        val msg = JSONObject()
            .put("t", "AVATAR")
            .put("s", _state.value.mySlot)
            .put("b", Base64.encodeToString(bytes, Base64.NO_WRAP))
        if (role == NetRole.HOST) {
            sendJsonToClients(msg)
        } else {
            hostEndpointId?.let { sendJson(it, msg) }
        }
    }

    fun leaveSession() {
        try {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        } catch (_: Throwable) {
            // Safe ignore if Play Services not yet connected
        }
        role = NetRole.NONE
        hostEndpointId = null
        endpointToProfile.clear()
        discoveredMap.clear()
        pendingSlotByEndpoint.clear()
        slotToEndpoint.clear()
        updateState {
            NearbyUiState(
                myPeerId = localPeerId,
                statusText = "Offline ready"
            )
        }
    }

    // ------------------------------------------------------------
    // NEARBY CALLBACKS
    // ------------------------------------------------------------

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (!info.endpointName.startsWith(ROOM_PREFIX)) return
            val label = info.endpointName.removePrefix(ROOM_PREFIX).ifBlank { "Host" }
            discoveredMap[endpointId] = DiscoveredRoom(endpointId, label)
            updateState {
                it.copy(
                    discoveredRooms = discoveredMap.values.toList(),
                    statusText = "${discoveredMap.size} room(s) found nearby"
                )
            }
        }

        override fun onEndpointLost(endpointId: String) {
            discoveredMap.remove(endpointId)
            updateState {
                it.copy(discoveredRooms = discoveredMap.values.toList())
            }
        }
    }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (role == NetRole.HOST) {
                val activeCount = endpointToProfile.size + pendingSlotByEndpoint.size
                if (activeCount >= MAX_CLIENTS) {
                    client.rejectConnection(endpointId)
                    return
                }
                val slot = allocateNextSlot()
                if (slot == -1) {
                    client.rejectConnection(endpointId)
                    return
                }
                pendingSlotByEndpoint[endpointId] = slot
            }
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.statusCode != ConnectionsStatusCodes.STATUS_OK) {
                pendingSlotByEndpoint.remove(endpointId)
                if (role == NetRole.CLIENT) {
                    updateState {
                        it.copy(
                            phase = NetPhase.DISCOVERING,
                            statusText = "Connection rejected — try again"
                        )
                    }
                }
                return
            }

            if (role == NetRole.HOST) {
                val assignedSlot = pendingSlotByEndpoint.remove(endpointId) ?: allocateNextSlot()
                if (assignedSlot == -1) {
                    client.disconnectFromEndpoint(endpointId)
                    return
                }
                slotToEndpoint[assignedSlot] = endpointId
                endpointToProfile[endpointId] = PeerProfile(
                    peerId = endpointId,
                    slot = assignedSlot,
                    nickname = "Player ${assignedSlot + 1}",
                    designId = "DRIFT_X",
                    colorId = defaultBotColorForSlot(assignedSlot),
                    stickerId = "NONE",
                    ready = true,
                    isHost = false
                )
                pushRosterUpdate()
                broadcastLocalAvatar()
            } else if (role == NetRole.CLIENT) {
                client.stopDiscovery()
                hostEndpointId = endpointId
                updateState {
                    it.copy(
                        phase = NetPhase.LOBBY,
                        statusText = "Joined room — syncing car..."
                    )
                }
                sendHelloToHost()
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (role == NetRole.HOST) {
                pendingSlotByEndpoint.remove(endpointId)
                val removed = endpointToProfile.remove(endpointId)
                if (removed != null) {
                    slotToEndpoint.remove(removed.slot)
                }
                pushRosterUpdate()
            } else if (role == NetRole.CLIENT && endpointId == hostEndpointId) {
                hostEndpointId = null
                reportError("Host disconnected.")
            }
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val rawBytes = payload.asBytes() ?: return
            val text = String(rawBytes, StandardCharsets.UTF_8)
            val json = try {
                JSONObject(text)
            } catch (_: Throwable) {
                return
            }

            when (json.optString("t")) {
                "HELLO" -> handleHello(endpointId, json)
                "LOBBY" -> handleLobby(json)
                "START" -> handleStart(json)
                "IN" -> handleClientInput(json)
                "SNAP" -> handleSnapshot(json)
                "EVT" -> handleEvent(json)
                "AVATAR" -> handleAvatar(endpointId, json)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            // No progress UI needed for compact JSON packets
        }
    }

    // ------------------------------------------------------------
    // PACKET HANDLERS
    // ------------------------------------------------------------

    private fun handleHello(endpointId: String, json: JSONObject) {
        if (role != NetRole.HOST) return
        val existing = endpointToProfile[endpointId] ?: return
        val incoming = decodeProfile(json).copy(
            slot = existing.slot,
            isHost = false
        )
        endpointToProfile[endpointId] = incoming
        pushRosterUpdate()
        broadcastLocalAvatar()
    }

    private fun handleLobby(json: JSONObject) {
        if (role != NetRole.CLIENT) return
        val roster = decodeRoster(json.optJSONArray("r"))
        val myEntry = roster.firstOrNull { it.peerId == localPeerId }
        val mySlot = myEntry?.slot ?: _state.value.mySlot
        if (mySlot != localProfile.slot) {
            localProfile = localProfile.copy(slot = mySlot)
            broadcastLocalAvatar()
        }
        updateState {
            it.copy(
                phase = NetPhase.LOBBY,
                mySlot = mySlot,
                roster = roster,
                statusText = "${roster.size}/4 players in room"
            )
        }
    }

    private fun handleStart(json: JSONObject) {
        if (role != NetRole.CLIENT) return
        val roundSec = json.optDouble("rs", 60.0).toFloat()
        val roster = decodeRoster(json.optJSONArray("r"))
        val mySlot = roster.firstOrNull { it.peerId == localPeerId }?.slot ?: _state.value.mySlot
        updateState {
            it.copy(
                phase = NetPhase.IN_MATCH,
                mySlot = mySlot,
                roster = roster,
                statusText = "Race live"
            )
        }
        listener?.onMatchStart(roster, mySlot, roundSec)
    }

    private fun handleClientInput(json: JSONObject) {
        if (role != NetRole.HOST) return
        val act = json.optString("act", "").takeIf { it.isNotEmpty() }
        listener?.onClientInput(
            NetClientInput(
                slot = json.optInt("s", 1).coerceIn(1, 3),
                active = json.optBoolean("a", false),
                dx = json.optDouble("x", 0.0).toFloat(),
                dy = json.optDouble("y", 0.0).toFloat(),
                action = act
            )
        )
    }

    private fun handleSnapshot(json: JSONObject) {
        if (role != NetRole.CLIENT) return
        val cars = ArrayList<NetCarState>(4)
        val cArr = json.optJSONArray("c")
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val row = cArr.optJSONArray(i) ?: continue
                if (row.length() < 8) continue
                cars.add(
                    NetCarState(
                        slot = row.optInt(0, i).coerceIn(0, 3),
                        x = row.optDouble(1, 0.0).toFloat(),
                        y = row.optDouble(2, 0.0).toFloat(),
                        angle = row.optDouble(3, 0.0).toFloat(),
                        steer = row.optDouble(4, 0.0).toFloat(),
                        boost = row.optDouble(5, 0.0).toFloat(),
                        freeze = row.optDouble(6, 0.0).toFloat(),
                        mega = row.optDouble(7, 0.0).toFloat()
                    )
                )
            }
        }

        val powerUps = ArrayList<NetPowerUpState>(6)
        val pArr = json.optJSONArray("p")
        if (pArr != null) {
            for (i in 0 until pArr.length()) {
                val row = pArr.optJSONArray(i) ?: continue
                if (row.length() < 3) continue
                powerUps.add(
                    NetPowerUpState(
                        x = row.optDouble(0, 0.0).toFloat(),
                        y = row.optDouble(1, 0.0).toFloat(),
                        typeOrdinal = row.optInt(2, 0)
                    )
                )
            }
        }

        val scores = IntArray(4)
        val sArr = json.optJSONArray("s")
        if (sArr != null) {
            for (i in 0 until minOf(4, sArr.length())) {
                scores[i] = sArr.optInt(i, 0)
            }
        }

        val gArr = json.optJSONArray("g")
        val deltas = if (gArr != null) {
            IntArray(gArr.length()) { idx -> gArr.optInt(idx, -1) }
        } else {
            IntArray(0)
        }

        listener?.onHostSnapshot(
            NetSnapshot(
                timeLeft = json.optDouble("tm", 60.0).toFloat(),
                countdown = json.optDouble("cd", 0.0).toFloat(),
                cars = cars,
                powerUps = powerUps,
                scores = scores,
                gridDeltas = deltas
            )
        )
    }

    private fun handleEvent(json: JSONObject) {
        if (role != NetRole.CLIENT) return
        listener?.onGameEvent(
            NetGameEvent(
                type = json.optString("et", ""),
                slot = json.optInt("s", 0).coerceIn(0, 3),
                x = json.optDouble("x", 0.0).toFloat(),
                y = json.optDouble("y", 0.0).toFloat()
            )
        )
    }

    private fun handleAvatar(senderEndpointId: String, json: JSONObject) {
        val slot = json.optInt("s", -1)
        val b64 = json.optString("b", "")
        if (slot !in 0..3 || b64.isEmpty()) return
        val bytes = try {
            Base64.decode(b64, Base64.NO_WRAP)
        } catch (_: Throwable) {
            return
        }
        if (bytes.size > MAX_AVATAR_BYTES) return
        listener?.onPeerAvatar(slot, bytes)

        // Host relays each client's avatar to all other clients
        if (role == NetRole.HOST) {
            val others = endpointToProfile.keys.filter { it != senderEndpointId }
            if (others.isNotEmpty()) {
                val payloadBytes = json.toString().toByteArray(StandardCharsets.UTF_8)
                try {
                    client.sendPayload(others, Payload.fromBytes(payloadBytes))
                } catch (_: Throwable) {
                }
            }
        }
    }

    // ------------------------------------------------------------
    // HELPERS
    // ------------------------------------------------------------

    private fun sendHelloToHost() {
        val hostId = hostEndpointId ?: return
        val msg = encodeProfile(localProfile).put("t", "HELLO")
        sendJson(hostId, msg)
    }

    private fun pushRosterUpdate() {
        val roster = buildHostRoster()
        val arr = JSONArray()
        roster.forEach { arr.put(encodeProfile(it)) }
        val msg = JSONObject()
            .put("t", "LOBBY")
            .put("r", arr)
        sendJsonToClients(msg)
        updateState {
            it.copy(
                roster = roster,
                statusText = "${roster.size}/4 players ready"
            )
        }
    }

    private fun buildHostRoster(): List<PeerProfile> {
        val list = ArrayList<PeerProfile>(4)
        list.add(localProfile.copy(slot = 0, isHost = true, ready = true))
        endpointToProfile.values
            .sortedBy { it.slot }
            .forEach { list.add(it) }
        return list
    }

    private fun allocateNextSlot(): Int {
        val used = HashSet<Int>()
        endpointToProfile.values.forEach { used.add(it.slot) }
        pendingSlotByEndpoint.values.forEach { used.add(it) }
        for (slot in 1..MAX_CLIENTS) {
            if (slot !in used) return slot
        }
        return -1
    }

    private fun encodeProfile(p: PeerProfile): JSONObject {
        return JSONObject()
            .put("id", p.peerId)
            .put("s", p.slot)
            .put("n", p.nickname)
            .put("d", p.designId)
            .put("c", p.colorId)
            .put("st", p.stickerId)
            .put("e", p.engineLv)
            .put("w", p.widthLv)
            .put("ni", p.nitroLv)
            .put("m", p.magnetLv)
            .put("rd", p.ready)
            .put("h", p.isHost)
    }

    private fun decodeProfile(o: JSONObject): PeerProfile {
        return PeerProfile(
            peerId = o.optString("id", UUID.randomUUID().toString().take(8)),
            slot = o.optInt("s", 1).coerceIn(0, 3),
            nickname = o.optString("n", "Racer").take(14),
            designId = o.optString("d", "APEX_GT"),
            colorId = o.optString("c", "PINK"),
            stickerId = o.optString("st", "NONE"),
            engineLv = o.optInt("e", 1).coerceIn(1, 5),
            widthLv = o.optInt("w", 1).coerceIn(1, 5),
            nitroLv = o.optInt("ni", 1).coerceIn(1, 5),
            magnetLv = o.optInt("m", 1).coerceIn(1, 5),
            ready = o.optBoolean("rd", true),
            isHost = o.optBoolean("h", false)
        )
    }

    private fun decodeRoster(arr: JSONArray?): List<PeerProfile> {
        if (arr == null) return emptyList()
        val list = ArrayList<PeerProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(decodeProfile(obj))
        }
        return list.sortedBy { it.slot }
    }

    private fun sendJson(endpointId: String, json: JSONObject) {
        try {
            val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
            client.sendPayload(endpointId, Payload.fromBytes(bytes))
        } catch (_: Throwable) {
        }
    }

    private fun sendJsonToClients(json: JSONObject) {
        val targets = endpointToProfile.keys.toList()
        if (targets.isEmpty()) return
        try {
            val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
            client.sendPayload(targets, Payload.fromBytes(bytes))
        } catch (_: Throwable) {
        }
    }

    private fun defaultBotColorForSlot(slot: Int): String = when (slot) {
        1 -> "PINK"
        2 -> "MINT"
        else -> "GOLD"
    }

    private fun round1(v: Float): Double {
        if (!v.isFinite()) return 0.0
        return (v * 10f).roundToInt() / 10.0
    }

    private fun round2(v: Float): Double {
        if (!v.isFinite()) return 0.0
        return (v * 100f).roundToInt() / 100.0
    }

    private fun reportError(msg: String) {
        updateState {
            it.copy(
                phase = NetPhase.ERROR,
                statusText = msg,
                errorText = msg
            )
        }
    }

    private inline fun updateState(transform: (NearbyUiState) -> NearbyUiState) {
        _state.value = transform(_state.value)
    }
}
