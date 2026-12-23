package com.neon.turf

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*
import kotlin.random.Random

// ------------------------------------------------------------
// CONSTANTS & GAME CATALOG
// ------------------------------------------------------------

private const val ARENA_W = 1000f
private const val ARENA_H = 1520f
private const val GRID_COLS = 18
private const val GRID_ROWS = 26
private const val TOTAL_CELLS = GRID_COLS * GRID_ROWS
private const val ROUND_DURATION_SEC = 60f
private const val COUNTDOWN_SEC = 2.4f
private const val MAX_UPGRADE_LEVEL = 5

private const val WIFI_TCP_PORT = 45678
private const val WIFI_UDP_PORT = 45679
private const val BT_SERVICE_NAME = "NeonTurfGame"
private val BT_APP_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")

private const val COST_TURBO_SINGLE = 60
private const val COST_TURBO_PACK = 150
private const val COST_FREEZE_SINGLE = 80
private const val COST_FREEZE_PACK = 200
private const val TURBO_COOLDOWN_SEC = 6.5f
private const val FREEZE_COOLDOWN_SEC = 10.0f

enum class GameScreen { LOGIN, MENU, LOBBY, GARAGE, PLAYING, GAME_OVER }
enum class PlayMode { SOLO, MULTIPLAYER }
enum class ConnectivityType(val label: String, val tag: String) {
    WIFI("WI-FI", "LAN / Hotspot"),
    BLUETOOTH("BLUETOOTH", "Paired Phones"),
    INTERNET("INTERNET", "Room Code")
}
enum class GarageTab { DESIGN, COLOR, STICKERS, UPGRADE, ITEMS }

enum class Difficulty(
    val label: String,
    val coinMult: Float,
    val botSpeedFactor: Float,
    val botSmartness: Float
) {
    ROOKIE("ROOKIE 1x", 1.0f, 0.88f, 0.45f),
    PRO("PRO 1.5x", 1.5f, 1.00f, 0.72f),
    TURBO("TURBO 2x", 2.0f, 1.12f, 0.95f)
}

enum class CarDesign(val id: String, val title: String, val tag: String, val cost: Int) {
    APEX_GT("APEX_GT", "APEX GT", "Widebody Supercar", 0),
    DRIFT_X("DRIFT_X", "DRIFT X", "Street Muscle Coupe", 250),
    HYPER_V("HYPER_V", "HYPER V", "Wedge Aero Hypercar", 600),
    CYBER_RX("CYBER_RX", "CYBER RX", "Plasma Prototype", 1000);

    companion object {
        fun fromId(id: String?): CarDesign = entries.firstOrNull { it.id == id } ?: APEX_GT
    }
}

enum class CarColor(
    val id: String,
    val title: String,
    val primary: Color,
    val bright: Color,
    val dark: Color,
    val cost: Int
) {
    CYAN("CYAN", "Cyber Cyan", Color(0xFF00E5FF), Color(0xFF8CFFFF), Color(0xFF007B9E), 0),
    PINK("PINK", "Solar Pink", Color(0xFFFF1E8E), Color(0xFFFF8BC6), Color(0xFF9E0052), 180),
    MINT("MINT", "Plasma Mint", Color(0xFF00F59B), Color(0xFF9EFFDB), Color(0xFF008F5A), 260),
    GOLD("GOLD", "Toxic Gold", Color(0xFFFFD000), Color(0xFFFFF08A), Color(0xFFA67C00), 340),
    VIOLET("VIOLET", "Hyper Violet", Color(0xFFA83BFF), Color(0xFFE0B3FF), Color(0xFF5D00A8), 420),
    CRIMSON("CRIMSON", "Nitro Red", Color(0xFFFF334B), Color(0xFFFF9AA7), Color(0xFF99001A), 500);

    companion object {
        fun fromId(id: String?): CarColor = entries.firstOrNull { it.id == id } ?: CYAN
    }
}

enum class CarSticker(val id: String, val title: String, val desc: String, val cost: Int, val color: Color) {
    NONE("NONE", "CLEAN", "No decal on hood/roof", 0, Color(0xFF8B98BA)),
    BOLT("BOLT", "CYBER BOLT", "Electric strike decal", 80, Color(0xFFFFD000)),
    STAR("STAR", "APEX STAR", "Glowing racer emblem", 100, Color(0xFFFFFFFF)),
    FLAME("FLAME", "NITRO FLAME", "Blazing turbo badge", 140, Color(0xFFFF6D00)),
    SKULL("SKULL", "NEON SKULL", "Street drift icon", 180, Color(0xFFFF4DA6)),
    SHIELD("SHIELD", "SHIELD CREST", "Cyber armor mark", 200, Color(0xFF00E5FF)),
    CROWN("CROWN", "KING CROWN", "Champion roof decal", 280, Color(0xFFFFD000)),
    FANG("FANG", "CYBER FANG", "Twin claw racing mark", 350, Color(0xFF00F59B));

    companion object {
        fun fromId(id: String?): CarSticker = entries.firstOrNull { it.id == id } ?: NONE
    }
}

enum class UpgradeStat(val id: String, val title: String, val desc: String) {
    ENGINE("ENGINE", "TURBO ENGINE", "Faster base speed & nitro peak"),
    WIDTH("PAINT ROLLER", "PAINT WIDTH", "Wider neon trail across tiles"),
    NITRO("NITRO TANK", "NITRO & BLAST", "Longer boost & bigger bomb"),
    MAGNET("MAGNET CORE", "POWER MAGNET", "Pulls nearby power-ups in")
}

enum class PowerUpType(val label: String, val color: Color, val accent: Color) {
    PAINT_BOMB("BOOM!", Color(0xFFFF1E8E), Color(0xFFFF9ED1)),
    NITRO_BOOST("NITRO!", Color(0xFFFFD000), Color(0xFFFFF394)),
    EMP_FREEZE("FREEZE!", Color(0xFF00E5FF), Color(0xFFB3FAFF)),
    MEGA_PAINT("MEGA!", Color(0xFF00F59B), Color(0xFFB3FFE1))
}

data class PlayerProgress(
    val isLoggedIn: Boolean = false,
    val email: String = "",
    val passwordHash: String = "",
    val passwordSalt: String = "",
    val nickname: String = "RACER",
    val hasProfilePic: Boolean = false,
    val firebaseUrl: String = "",
    val coins: Int = 220,
    val turboCharges: Int = 1,
    val freezeCharges: Int = 1,
    val wins: Int = 0,
    val matches: Int = 0,
    val streak: Int = 0,
    val bestTurf: Int = 0,
    val soundEnabled: Boolean = true,
    val selectedDesign: CarDesign = CarDesign.APEX_GT,
    val selectedColor: CarColor = CarColor.CYAN,
    val selectedSticker: CarSticker = CarSticker.NONE,
    val unlockedDesigns: Set<String> = setOf(CarDesign.APEX_GT.id),
    val unlockedColors: Set<String> = setOf(CarColor.CYAN.id),
    val unlockedStickers: Set<String> = setOf(CarSticker.NONE.id),
    val upgradeEngine: Int = 1,
    val upgradeWidth: Int = 1,
    val upgradeNitro: Int = 1,
    val upgradeMagnet: Int = 1
) {
    fun levelOf(stat: UpgradeStat): Int = when (stat) {
        UpgradeStat.ENGINE -> upgradeEngine
        UpgradeStat.WIDTH -> upgradeWidth
        UpgradeStat.NITRO -> upgradeNitro
        UpgradeStat.MAGNET -> upgradeMagnet
    }

    fun canAffordAnything(): Boolean {
        val nextUpgradeCost = UpgradeStat.entries
            .map { levelOf(it) }
            .filter { it < MAX_UPGRADE_LEVEL }
            .minOfOrNull { upgradeCost(it) } ?: Int.MAX_VALUE
        val nextCarCost = CarDesign.entries
            .filter { it.id !in unlockedDesigns }
            .minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val nextColorCost = CarColor.entries
            .filter { it.id !in unlockedColors }
            .minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val nextStickerCost = CarSticker.entries
            .filter { it.id !in unlockedStickers }
            .minOfOrNull { it.cost } ?: Int.MAX_VALUE
        return coins >= min(
            min(nextUpgradeCost, nextCarCost),
            min(min(nextColorCost, nextStickerCost), COST_TURBO_SINGLE)
        )
    }
}

private fun upgradeCost(currentLevel: Int): Int = when (currentLevel) {
    1 -> 100
    2 -> 220
    3 -> 400
    4 -> 650
    else -> Int.MAX_VALUE
}

data class LobbyPlayer(
    val slot: Int,
    val name: String,
    val design: CarDesign,
    val color: CarColor,
    val sticker: CarSticker,
    val isRemoteHuman: Boolean,
    val isBot: Boolean = false
)

data class MatchResult(
    val rankings: List<RankedPlayer>,
    val playerRank: Int,
    val playerTurfPercent: Int,
    val rankBonus: Int,
    val turfBonus: Int,
    val streakBonus: Int,
    val difficultyMult: Float,
    val totalCoinsEarned: Int,
    val difficultyLabel: String,
    val modeLabel: String
)

data class RankedPlayer(
    val slot: Int,
    val label: String,
    val color: CarColor,
    val design: CarDesign,
    val percent: Int,
    val isLocalPlayer: Boolean
)

class Vehicle(
    val id: Int,
    var name: String,
    var isHuman: Boolean,
    var isLocalControl: Boolean,
    var design: CarDesign,
    var color: CarColor,
    var sticker: CarSticker,
    var x: Float,
    var y: Float,
    var angle: Float,
    var steerVisual: Float = 0f,
    var freezeTimer: Float = 0f,
    var boostTimer: Float = 0f,
    var megaTimer: Float = 0f,
    var targetX: Float = ARENA_W / 2f,
    var targetY: Float = ARENA_H / 2f,
    var retargetTimer: Float = 0f,
    var trailTimer: Float = 0f
)

class PowerUp(
    var x: Float,
    var y: Float,
    val type: PowerUpType,
    var age: Float = 0f,
    var pulledByPlayer: Boolean = false
)

class Shockwave(
    val x: Float,
    val y: Float,
    val color: Color,
    var radius: Float,
    val maxRadius: Float,
    var alpha: Float = 1f,
    val thickness: Float = 14f
)

class Particle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    val color: Color,
    val size: Float,
    var life: Float,
    val maxLife: Float
)

class FloatingText(
    var x: Float,
    var y: Float,
    val text: String,
    val color: Color,
    var life: Float = 1.1f,
    val maxLife: Float = 1.1f
)

// ------------------------------------------------------------
// PASSWORD HASHING & SANITIZATION HELPERS
// ------------------------------------------------------------

private fun generateSalt(): String {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.NO_WRAP)
}

private fun hashPassword(password: String, salt: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    val digest = md.digest("$salt:$password".toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(digest, Base64.NO_WRAP)
}

private fun cleanNick(raw: String): String {
    val stripped = raw.replace(Regex("[|,;\\n\\r]"), "").trim()
    return if (stripped.isEmpty()) "RACER" else stripped.take(12).uppercase()
}

private fun shadeColor(c: Color, factor: Float): Color = Color(
    red = (c.red * factor).coerceIn(0f, 1f),
    green = (c.green * factor).coerceIn(0f, 1f),
    blue = (c.blue * factor).coerceIn(0f, 1f),
    alpha = c.alpha
)

private fun getLocalIpAddress(): String {
    try {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
        var fallback = ""
        for (intf in interfaces) {
            if (!intf.isUp || intf.isLoopback) continue
            for (addr in intf.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (intf.name.startsWith("wlan") || intf.name.startsWith("ap") || ip.startsWith("192.168.")) {
                        return ip
                    }
                    if (fallback.isEmpty()) fallback = ip
                }
            }
        }
        if (fallback.isNotEmpty()) return fallback
    } catch (_: Throwable) {
    }
    return "Not found"
}

private fun loadAndSaveAvatar(context: Context, uri: Uri): Bitmap? {
    return try {
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        val decoded = BitmapFactory.decodeStream(stream)
        stream.close()
        if (decoded == null) return null

        // Center crop square & scale to 256x256
        val side = min(decoded.width, decoded.height)
        val xOff = (decoded.width - side) / 2
        val yOff = (decoded.height - side) / 2
        val cropped = Bitmap.createBitmap(decoded, xOff, yOff, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, 256, 256, true)

        val outFile = File(context.filesDir, "profile_avatar.jpg")
        FileOutputStream(outFile).use { fos ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, fos)
        }
        if (cropped != decoded && cropped != scaled) cropped.recycle()
        if (decoded != scaled) decoded.recycle()
        scaled
    } catch (_: Throwable) {
        null
    }
}

private fun loadSavedAvatar(context: Context): Bitmap? {
    return try {
        val file = File(context.filesDir, "profile_avatar.jpg")
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    } catch (_: Throwable) {
        null
    }
}

// ------------------------------------------------------------
// PERSISTENT SAVE MANAGER
// ------------------------------------------------------------

class SaveManager(context: Context) {
    private val prefs = context.getSharedPreferences("neon_turf_v3_prefs", Context.MODE_PRIVATE)

    fun load(): PlayerProgress {
        val designs = prefs.getStringSet("unlocked_designs", null)
            ?.toHashSet()?.apply { add(CarDesign.APEX_GT.id) }
            ?: setOf(CarDesign.APEX_GT.id)
        val colors = prefs.getStringSet("unlocked_colors", null)
            ?.toHashSet()?.apply { add(CarColor.CYAN.id) }
            ?: setOf(CarColor.CYAN.id)
        val stickers = prefs.getStringSet("unlocked_stickers", null)
            ?.toHashSet()?.apply { add(CarSticker.NONE.id) }
            ?: setOf(CarSticker.NONE.id)

        return PlayerProgress(
            isLoggedIn = prefs.getBoolean("logged_in", false),
            email = prefs.getString("email", "") ?: "",
            passwordHash = prefs.getString("pw_hash", "") ?: "",
            passwordSalt = prefs.getString("pw_salt", "") ?: "",
            nickname = prefs.getString("nickname", "RACER") ?: "RACER",
            hasProfilePic = prefs.getBoolean("has_pic", false),
            firebaseUrl = prefs.getString("firebase_url", "") ?: "",
            coins = prefs.getInt("coins", 220),
            turboCharges = prefs.getInt("turbo_charges", 1),
            freezeCharges = prefs.getInt("freeze_charges", 1),
            wins = prefs.getInt("wins", 0),
            matches = prefs.getInt("matches", 0),
            streak = prefs.getInt("streak", 0),
            bestTurf = prefs.getInt("best_turf", 0),
            soundEnabled = prefs.getBoolean("sound_enabled", true),
            selectedDesign = CarDesign.fromId(prefs.getString("selected_design", CarDesign.APEX_GT.id)),
            selectedColor = CarColor.fromId(prefs.getString("selected_color", CarColor.CYAN.id)),
            selectedSticker = CarSticker.fromId(prefs.getString("selected_sticker", CarSticker.NONE.id)),
            unlockedDesigns = designs,
            unlockedColors = colors,
            unlockedStickers = stickers,
            upgradeEngine = prefs.getInt("up_engine", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeWidth = prefs.getInt("up_width", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeNitro = prefs.getInt("up_nitro", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeMagnet = prefs.getInt("up_magnet", 1).coerceIn(1, MAX_UPGRADE_LEVEL)
        )
    }

    fun save(p: PlayerProgress) {
        prefs.edit()
            .putBoolean("logged_in", p.isLoggedIn)
            .putString("email", p.email)
            .putString("pw_hash", p.passwordHash)
            .putString("pw_salt", p.passwordSalt)
            .putString("nickname", p.nickname)
            .putBoolean("has_pic", p.hasProfilePic)
            .putString("firebase_url", p.firebaseUrl)
            .putInt("coins", p.coins)
            .putInt("turbo_charges", p.turboCharges)
            .putInt("freeze_charges", p.freezeCharges)
            .putInt("wins", p.wins)
            .putInt("matches", p.matches)
            .putInt("streak", p.streak)
            .putInt("best_turf", p.bestTurf)
            .putBoolean("sound_enabled", p.soundEnabled)
            .putString("selected_design", p.selectedDesign.id)
            .putString("selected_color", p.selectedColor.id)
            .putString("selected_sticker", p.selectedSticker.id)
            .putStringSet("unlocked_designs", HashSet(p.unlockedDesigns))
            .putStringSet("unlocked_colors", HashSet(p.unlockedColors))
            .putStringSet("unlocked_stickers", HashSet(p.unlockedStickers))
            .putInt("up_engine", p.upgradeEngine)
            .putInt("up_width", p.upgradeWidth)
            .putInt("up_nitro", p.upgradeNitro)
            .putInt("up_magnet", p.upgradeMagnet)
            .apply()
    }
}

// ------------------------------------------------------------
// MULTIPLAYER NETWORK MANAGER (WI-FI LAN / BLUETOOTH / INTERNET RTDB)
// ------------------------------------------------------------

class NetManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val incoming = ConcurrentLinkedQueue<String>()
    private val running = AtomicBoolean(false)

    @Volatile var role: String = "NONE" // NONE, HOST, CLIENT
    @Volatile var activeType: ConnectivityType = ConnectivityType.WIFI
    @Volatile var status: String = "Ready"
    @Volatile var localSlot: Int = 0
    @Volatile var discoveredHosts: List<Pair<String, String>> = emptyList() // (hostName, ip)
    @Volatile var lobbyRoster: List<LobbyPlayer> = emptyList()
    @Volatile var matchStartSignal: Boolean = false

    private var serverSocket: ServerSocket? = null
    private var btServerSocket: BluetoothServerSocket? = null
    private var udpBeaconSocket: DatagramSocket? = null
    private var udpListenSocket: DatagramSocket? = null
    private var clientWriter: PrintWriter? = null
    private var clientSocket: Socket? = null
    private var btClientSocket: BluetoothSocket? = null
    private val hostWriters = ConcurrentHashMap<Int, PrintWriter>()
    private val remoteInputMap = ConcurrentHashMap<Int, Triple<Float, Float, String>>() // dx, dy, action
    private val slotRosterMap = ConcurrentHashMap<Int, LobbyPlayer>()
    private var nextSlot = AtomicInteger(1)

    // Firebase RTDB REST state (Internet mode)
    @Volatile private var inetBaseUrl: String = ""
    @Volatile private var inetRoomCode: String = ""

    fun pollMessages(): List<String> {
        val list = ArrayList<String>()
        while (true) {
            val m = incoming.poll() ?: break
            list.add(m)
        }
        return list
    }

    fun consumeRemoteInput(slot: Int): Triple<Float, Float, String> {
        val current = remoteInputMap[slot] ?: return Triple(0f, 0f, "NONE")
        if (current.third != "NONE") {
            remoteInputMap[slot] = Triple(current.first, current.second, "NONE")
        }
        return current
    }

    fun startWifiHost(hostPlayer: LobbyPlayer) {
        stop()
        role = "HOST"
        activeType = ConnectivityType.WIFI
        localSlot = 0
        running.set(true)
        slotRosterMap.clear()
        slotRosterMap[0] = hostPlayer
        syncRosterSnapshot()
        val ip = getLocalIpAddress()
        status = "Hosting on Wi-Fi • IP: $ip"

        // TCP Accept loop
        scope.launch {
            try {
                val ss = ServerSocket(WIFI_TCP_PORT)
                serverSocket = ss
                while (running.get()) {
                    val sock = ss.accept()
                    handleAcceptedStream(sock.getInputStream().bufferedReader(), PrintWriter(sock.getOutputStream(), true))
                }
            } catch (e: Throwable) {
                if (running.get()) status = "Wi-Fi Host closed: ${e.message ?: "error"}"
            }
        }

        // UDP Discovery Beacon (helps phones on same Wi-Fi/Hotspot auto-find room)
        scope.launch {
            try {
                val ds = DatagramSocket()
                ds.broadcast = true
                udpBeaconSocket = ds
                while (running.get()) {
                    val payload = "NEONTURF|${cleanNick(hostPlayer.name)}|${getLocalIpAddress()}".toByteArray(Charsets.UTF_8)
                    val pkt = DatagramPacket(payload, payload.size, InetAddress.getByName("255.255.255.255"), WIFI_UDP_PORT)
                    try { ds.send(pkt) } catch (_: Throwable) {}
                    Thread.sleep(1100)
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun startWifiDiscovery() {
        if (role == "HOST") return
        activeType = ConnectivityType.WIFI
        running.set(true)
        status = "Scanning Wi-Fi for hosted rooms..."
        scope.launch {
            val found = LinkedHashMap<String, String>()
            try {
                val ds = DatagramSocket(WIFI_UDP_PORT)
                ds.soTimeout = 1500
                udpListenSocket = ds
                val buf = ByteArray(256)
                while (running.get() && role != "CLIENT") {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        ds.receive(pkt)
                        val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val parts = msg.split("|")
                        if (parts.size >= 3 && parts[0] == "NEONTURF") {
                            val ip = if (parts[2] == "Not found") pkt.address.hostAddress ?: "" else parts[2]
                            if (ip.isNotEmpty()) {
                                found[ip] = parts[1]
                                discoveredHosts = found.entries.map { it.value to it.key }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun joinWifiHost(ip: String, me: LobbyPlayer) {
        stop()
        role = "CLIENT"
        activeType = ConnectivityType.WIFI
        running.set(true)
        status = "Connecting to $ip..."
        scope.launch {
            try {
                val sock = Socket(ip.trim(), WIFI_TCP_PORT)
                clientSocket = sock
                val writer = PrintWriter(sock.getOutputStream(), true)
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                clientWriter = writer
                writer.println("HELLO|${cleanNick(me.name)}|${me.design.id}|${me.color.id}|${me.sticker.id}")
                status = "Connected! Waiting for host to start..."
                readClientLoop(reader)
            } catch (e: Throwable) {
                status = "Wi-Fi connect failed: ${e.message ?: "Check IP & Wi-Fi"}"
                role = "NONE"
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startBluetoothHost(adapter: BluetoothAdapter?, hostPlayer: LobbyPlayer) {
        if (adapter == null || !adapter.isEnabled) {
            status = "Turn on Bluetooth first"
            return
        }
        stop()
        role = "HOST"
        activeType = ConnectivityType.BLUETOOTH
        localSlot = 0
        running.set(true)
        slotRosterMap.clear()
        slotRosterMap[0] = hostPlayer
        syncRosterSnapshot()
        status = "Hosting Bluetooth • Waiting for paired phones..."

        scope.launch {
            try {
                val bss = adapter.listenUsingRfcommWithServiceRecord(BT_SERVICE_NAME, BT_APP_UUID)
                btServerSocket = bss
                while (running.get() && nextSlot.get() < 4) {
                    val sock = bss.accept()
                    handleAcceptedStream(
                        BufferedReader(InputStreamReader(sock.inputStream)),
                        PrintWriter(sock.outputStream, true)
                    )
                }
            } catch (e: Throwable) {
                if (running.get()) status = "Bluetooth Host stopped: ${e.message ?: "error"}"
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun joinBluetoothDevice(device: BluetoothDevice, me: LobbyPlayer) {
        stop()
        role = "CLIENT"
        activeType = ConnectivityType.BLUETOOTH
        running.set(true)
        status = "Connecting to ${device.name ?: "phone"}..."
        scope.launch {
            try {
                val sock = device.createRfcommSocketToServiceRecord(BT_APP_UUID)
                btClientSocket = sock
                sock.connect()
                val writer = PrintWriter(sock.outputStream, true)
                val reader = BufferedReader(InputStreamReader(sock.inputStream))
                clientWriter = writer
                writer.println("HELLO|${cleanNick(me.name)}|${me.design.id}|${me.color.id}|${me.sticker.id}")
                status = "Connected via Bluetooth! Waiting for host..."
                readClientLoop(reader)
            } catch (e: Throwable) {
                status = "BT failed: Make sure host started first"
                role = "NONE"
            }
        }
    }

    fun startInternetHost(baseUrl: String, roomCode: String, hostPlayer: LobbyPlayer) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://")) {
            status = "Enter a valid https:// Firebase RTDB URL"
            return
        }
        val code = roomCode.trim().uppercase().take(8).ifEmpty { "NT${Random.nextInt(10, 99)}" }
        stop()
        role = "HOST"
        activeType = ConnectivityType.INTERNET
        inetBaseUrl = cleanUrl
        inetRoomCode = code
        localSlot = 0
        running.set(true)
        slotRosterMap.clear()
        slotRosterMap[0] = hostPlayer
        syncRosterSnapshot()
        status = "Online Room $code • Ready"

        scope.launch {
            httpPut("$inetBaseUrl/neonturf/$inetRoomCode/state.json", JSONObject().put("v", "LOBBY|${encodeRoster()}").toString())
            while (running.get()) {
                try {
                    val body = httpGet("$inetBaseUrl/neonturf/$inetRoomCode/joins.json")
                    if (body != null && body != "null" && body.startsWith("{")) {
                        val obj = JSONObject(body)
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val j = obj.optJSONObject(k) ?: continue
                            val n = cleanNick(j.optString("n", "RIVAL"))
                            if (slotRosterMap.values.none { it.name == n } && nextSlot.get() < 4) {
                                val slot = nextSlot.getAndIncrement()
                                slotRosterMap[slot] = LobbyPlayer(
                                    slot = slot,
                                    name = n,
                                    design = CarDesign.fromId(j.optString("d")),
                                    color = CarColor.fromId(j.optString("c")),
                                    sticker = CarSticker.fromId(j.optString("s")),
                                    isRemoteHuman = true
                                )
                                syncRosterSnapshot()
                            }
                            val dx = j.optDouble("dx", 0.0).toFloat()
                            val dy = j.optDouble("dy", 0.0).toFloat()
                            val act = j.optString("act", "NONE")
                            val sIdx = slotRosterMap.entries.firstOrNull { it.value.name == n }?.key
                            if (sIdx != null) remoteInputMap[sIdx] = Triple(dx, dy, act)
                        }
                    }
                } catch (_: Throwable) {
                }
                Thread.sleep(160)
            }
        }
    }

    fun joinInternetRoom(baseUrl: String, roomCode: String, me: LobbyPlayer) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://")) {
            status = "Enter a valid https:// Firebase RTDB URL"
            return
        }
        val code = roomCode.trim().uppercase().take(8)
        if (code.isEmpty()) {
            status = "Enter the Host's Room Code"
            return
        }
        stop()
        role = "CLIENT"
        activeType = ConnectivityType.INTERNET
        inetBaseUrl = cleanUrl
        inetRoomCode = code
        running.set(true)
        status = "Joining Online Room $code..."
        scope.launch {
            val safeKey = cleanNick(me.name)
            httpPut(
                "$inetBaseUrl/neonturf/$inetRoomCode/joins/$safeKey.json",
                JSONObject()
                    .put("n", safeKey)
                    .put("d", me.design.id)
                    .put("c", me.color.id)
                    .put("s", me.sticker.id)
                    .put("dx", 0.0).put("dy", 0.0).put("act", "NONE").toString()
            )
            while (running.get()) {
                try {
                    val raw = httpGet("$inetBaseUrl/neonturf/$inetRoomCode/state.json")
                    if (raw != null && raw != "null" && raw.startsWith("{")) {
                        val v = JSONObject(raw).optString("v", "")
                        if (v.isNotEmpty()) {
                            handleClientLine(v)
                            status = "Online Room $code • Synced"
                        }
                    }
                } catch (_: Throwable) {
                }
                Thread.sleep(160)
            }
        }
    }

    private fun handleAcceptedStream(reader: BufferedReader, writer: PrintWriter) {
        scope.launch {
            var assigned = -1
            try {
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val parts = line.split("|")
                    if (parts[0] == "HELLO" && parts.size >= 5) {
                        val slot = nextSlot.getAndIncrement()
                        if (slot >= 4) {
                            writer.println("FULL")
                            break
                        }
                        assigned = slot
                        val p = LobbyPlayer(
                            slot = slot,
                            name = cleanNick(parts[1]),
                            design = CarDesign.fromId(parts[2]),
                            color = CarColor.fromId(parts[3]),
                            sticker = CarSticker.fromId(parts[4]),
                            isRemoteHuman = true
                        )
                        slotRosterMap[slot] = p
                        hostWriters[slot] = writer
                        writer.println("ASSIGN|$slot")
                        syncRosterSnapshot()
                        broadcast("LOBBY|${encodeRoster()}")
                        status = "${slotRosterMap.size} player(s) in lobby"
                    } else if (parts[0] == "IN" && parts.size >= 5) {
                        val s = parts[1].toIntOrNull() ?: assigned
                        val dx = parts[2].toFloatOrNull() ?: 0f
                        val dy = parts[3].toFloatOrNull() ?: 0f
                        val act = parts[4]
                        if (s in 1..3) remoteInputMap[s] = Triple(dx, dy, act)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                if (assigned in 1..3) {
                    hostWriters.remove(assigned)
                    slotRosterMap.remove(assigned)
                    syncRosterSnapshot()
                    broadcast("LOBBY|${encodeRoster()}")
                }
            }
        }
    }

    private fun readClientLoop(reader: BufferedReader) {
        try {
            while (running.get()) {
                val line = reader.readLine() ?: break
                handleClientLine(line)
            }
        } catch (_: Throwable) {
        } finally {
            if (running.get()) status = "Disconnected from host"
        }
    }

    private fun handleClientLine(line: String) {
        val parts = line.split("|")
        when (parts[0]) {
            "ASSIGN" -> if (parts.size >= 2) localSlot = parts[1].toIntOrNull() ?: 1
            "LOBBY" -> if (parts.size >= 2) {
                val parsed = decodeRoster(parts[1])
                if (parsed.isNotEmpty()) lobbyRoster = parsed
            }
            "START" -> {
                if (parts.size >= 2) {
                    val parsed = decodeRoster(parts[1])
                    if (parsed.isNotEmpty()) lobbyRoster = parsed
                }
                matchStartSignal = true
                incoming.add(line)
            }
            "STATE", "END" -> incoming.add(line)
        }
    }

    fun sendClientInput(dx: Float, dy: Float, action: String, meName: String) {
        if (role != "CLIENT") return
        val msg = "IN|$localSlot|${"%.2f".format(dx)}|${"%.2f".format(dy)}|$action"
        if (activeType == ConnectivityType.INTERNET) {
            val safeKey = cleanNick(meName)
            scope.launch {
                try {
                    httpPut(
                        "$inetBaseUrl/neonturf/$inetRoomCode/joins/$safeKey.json",
                        JSONObject().put("n", safeKey).put("dx", dx.toDouble()).put("dy", dy.toDouble()).put("act", action).toString()
                    )
                } catch (_: Throwable) {
                }
            }
        } else {
            scope.launch {
                try {
                    clientWriter?.println(msg)
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun broadcast(line: String) {
        if (role != "HOST") return
        if (activeType == ConnectivityType.INTERNET) {
            scope.launch {
                try {
                    httpPut("$inetBaseUrl/neonturf/$inetRoomCode/state.json", JSONObject().put("v", line).toString())
                } catch (_: Throwable) {
                }
            }
        } else {
            hostWriters.values.forEach { w ->
                scope.launch {
                    try { w.println(line) } catch (_: Throwable) {}
                }
            }
        }
    }

    fun encodeRoster(): String {
        return slotRosterMap.values.sortedBy { it.slot }
            .joinToString(";") { "${it.slot},${cleanNick(it.name)},${it.design.id},${it.color.id},${it.sticker.id},${if (it.isRemoteHuman) 1 else 0}" }
    }

    private fun decodeRoster(encoded: String): List<LobbyPlayer> {
        val out = ArrayList<LobbyPlayer>()
        for (entry in encoded.split(";")) {
            val f = entry.split(",")
            if (f.size >= 6) {
                out.add(
                    LobbyPlayer(
                        slot = f[0].toIntOrNull() ?: continue,
                        name = cleanNick(f[1]),
                        design = CarDesign.fromId(f[2]),
                        color = CarColor.fromId(f[3]),
                        sticker = CarSticker.fromId(f[4]),
                        isRemoteHuman = f[5] == "1"
                    )
                )
            }
        }
        return out
    }

    private fun syncRosterSnapshot() {
        lobbyRoster = slotRosterMap.values.sortedBy { it.slot }
    }

    private fun httpPut(urlStr: String, body: String) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "PUT"
        conn.connectTimeout = 3500
        conn.readTimeout = 3500
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        conn.responseCode
        conn.disconnect()
    }

    private fun httpGet(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.connectTimeout = 3500
        conn.readTimeout = 3500
        val res = if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader().use { it.readText() }
        } else null
        conn.disconnect()
        return res
    }

    fun stop() {
        running.set(false)
        matchStartSignal = false
        try { serverSocket?.close() } catch (_: Throwable) {}
        try { btServerSocket?.close() } catch (_: Throwable) {}
        try { udpBeaconSocket?.close() } catch (_: Throwable) {}
        try { udpListenSocket?.close() } catch (_: Throwable) {}
        try { clientSocket?.close() } catch (_: Throwable) {}
        try { btClientSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        btServerSocket = null
        udpBeaconSocket = null
        udpListenSocket = null
        clientSocket = null
        btClientSocket = null
        clientWriter = null
        hostWriters.clear()
        remoteInputMap.clear()
        slotRosterMap.clear()
        discoveredHosts = emptyList()
        nextSlot.set(1)
        role = "NONE"
        localSlot = 0
    }

    fun release() {
        stop()
        scope.cancel()
    }
}

// ------------------------------------------------------------
// ZERO-ASSET PROCEDURAL SYNTH AUDIO
// ------------------------------------------------------------

class SynthAudio {
    private val sampleRate = 22050
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeTracks = AtomicInteger(0)

    var enabled: Boolean = true

    fun playClick() = playTone(760.0, 980.0, 55, 0.22f, false)
    fun playUpgrade() = playSequence(listOf(523.0 to 70, 659.0 to 70, 784.0 to 120), 0.30f)
    fun playCountdown(isGo: Boolean) {
        if (isGo) playTone(660.0, 990.0, 220, 0.35f, false)
        else playTone(440.0, 420.0, 110, 0.26f, false)
    }
    fun playBomb() = playTone(165.0, 42.0, 270, 0.42f, true)
    fun playBoost() = playTone(260.0, 820.0, 230, 0.28f, false)
    fun playFreeze() = playTone(1240.0, 480.0, 240, 0.26f, false)
    fun playMega() = playSequence(listOf(440.0 to 65, 587.0 to 65, 880.0 to 130), 0.28f)
    fun playWin() = playSequence(listOf(523.0 to 90, 659.0 to 90, 784.0 to 90, 1046.0 to 220), 0.32f)
    fun playFinish() = playSequence(listOf(392.0 to 120, 330.0 to 120, 261.0 to 220), 0.28f)

    private fun playTone(startHz: Double, endHz: Double, ms: Int, volume: Float, addNoise: Boolean) {
        if (!enabled || activeTracks.get() >= 5) return
        scope.launch {
            val count = (sampleRate * (ms / 1000.0)).toInt().coerceAtLeast(1)
            val data = ShortArray(count)
            var phase = 0.0
            for (i in 0 until count) {
                val t = i.toFloat() / count
                val freq = startHz + (endHz - startHz) * t
                phase += 2.0 * PI * freq / sampleRate
                val env = (1f - t).pow(1.25f) * volume
                val wave = if (addNoise) sin(phase) * 0.65 + (Random.nextDouble() * 2.0 - 1.0) * 0.35
                else sin(phase)
                data[i] = (wave * env * 28000.0).toInt().coerceIn(-32767, 32767).toShort()
            }
            emitPcm(data, ms)
        }
    }

    private fun playSequence(notes: List<Pair<Double, Int>>, volume: Float) {
        if (!enabled || activeTracks.get() >= 5) return
        scope.launch {
            val totalSamples = notes.sumOf { (sampleRate * (it.second / 1000.0)).toInt() }
            val data = ShortArray(totalSamples.coerceAtLeast(1))
            var idx = 0
            var totalMs = 0
            for ((hz, ms) in notes) {
                val count = (sampleRate * (ms / 1000.0)).toInt()
                totalMs += ms
                var phase = 0.0
                for (i in 0 until count) {
                    if (idx >= data.size) break
                    val t = i.toFloat() / count
                    phase += 2.0 * PI * hz / sampleRate
                    val env = min(1f, i / 80f) * (1f - t * 0.7f) * volume
                    data[idx++] = (sin(phase) * env * 28000.0).toInt().coerceIn(-32767, 32767).toShort()
                }
            }
            emitPcm(data, totalMs)
        }
    }

    private fun emitPcm(data: ShortArray, durationMs: Int) {
        activeTracks.incrementAndGet()
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size * 2)
                .build()
            track.write(data, 0, data.size)
            track.play()
            Thread.sleep((durationMs + 50).toLong())
        } catch (_: Throwable) {
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Throwable) {}
            activeTracks.decrementAndGet()
        }
    }

    fun release() {
        scope.cancel()
    }
}

// ------------------------------------------------------------
// ARENA SIMULATION ENGINE
// ------------------------------------------------------------

class ArenaSimulation {
    val grid = IntArray(TOTAL_CELLS) { -1 }
    val vehicles = ArrayList<Vehicle>(4)
    val powerUps = ArrayList<PowerUp>(6)
    val shockwaves = ArrayList<Shockwave>(12)
    val particles = ArrayList<Particle>(180)
    val popups = ArrayList<FloatingText>(12)
    val scores = IntArray(4)

    var isDemo: Boolean = true
    var isMultiplayer: Boolean = false
    var localPlayerSlot: Int = 0
    var difficulty: Difficulty = Difficulty.PRO
    var timeRemaining: Float = ROUND_DURATION_SEC
    var countdownRemaining: Float = 0f
    var lastBeepSecond: Int = 4
    var demoElapsed: Float = 0f
    var spawnTimer: Float = 0f
    var screenShake: Float = 0f
    var simTime: Float = 0f
    var leaderId: Int = -1

    private var playerEngineLv = 1
    private var playerWidthLv = 1
    private var playerNitroLv = 1
    private var playerMagnetLv = 1

    fun reset(
        demo: Boolean,
        progress: PlayerProgress,
        diff: Difficulty,
        multiplayer: Boolean = false,
        roster: List<LobbyPlayer> = emptyList(),
        mySlot: Int = 0
    ) {
        isDemo = demo
        isMultiplayer = multiplayer
        localPlayerSlot = mySlot
        difficulty = diff
        playerEngineLv = progress.upgradeEngine
        playerWidthLv = progress.upgradeWidth
        playerNitroLv = progress.upgradeNitro
        playerMagnetLv = progress.upgradeMagnet

        grid.fill(-1)
        vehicles.clear()
        powerUps.clear()
        shockwaves.clear()
        particles.clear()
        popups.clear()
        scores.fill(0)

        timeRemaining = ROUND_DURATION_SEC
        countdownRemaining = if (demo) 0f else COUNTDOWN_SEC
        lastBeepSecond = 4
        demoElapsed = 0f
        spawnTimer = 1.6f
        screenShake = 0f
        leaderId = -1

        val spawns = listOf(
            Triple(180f, 1260f, -PI.toFloat() / 2f),
            Triple(820f, 260f, PI.toFloat() / 2f),
            Triple(180f, 260f, 0.2f),
            Triple(820f, 1260f, PI.toFloat() + 0.2f)
        )
        val botNames = listOf("VEX", "NOVA", "BLITZ", "KYRO")
        val botDesigns = listOf(CarDesign.DRIFT_X, CarDesign.HYPER_V, CarDesign.CYBER_RX, CarDesign.APEX_GT)
        val usedColors = mutableSetOf<CarColor>()

        for (slot in 0..3) {
            val sp = spawns[slot]
            val matching = roster.firstOrNull { it.slot == slot }
            if (slot == 0 && matching == null) {
                usedColors.add(progress.selectedColor)
                vehicles.add(
                    Vehicle(
                        id = 0,
                        name = cleanNick(progress.nickname),
                        isHuman = !demo,
                        isLocalControl = !demo && mySlot == 0,
                        design = progress.selectedDesign,
                        color = progress.selectedColor,
                        sticker = progress.selectedSticker,
                        x = sp.first,
                        y = sp.second,
                        angle = sp.third
                    )
                )
            } else if (matching != null) {
                val chosenColor = if (matching.color in usedColors) {
                    CarColor.entries.first { it !in usedColors }
                } else matching.color
                usedColors.add(chosenColor)
                vehicles.add(
                    Vehicle(
                        id = slot,
                        name = cleanNick(matching.name),
                        isHuman = !demo && !matching.isBot,
                        isLocalControl = !demo && slot == mySlot,
                        design = matching.design,
                        color = chosenColor,
                        sticker = matching.sticker,
                        x = sp.first,
                        y = sp.second,
                        angle = sp.third
                    )
                )
            } else {
                val chosenColor = CarColor.entries.firstOrNull { it !in usedColors } ?: CarColor.entries[slot]
                usedColors.add(chosenColor)
                vehicles.add(
                    Vehicle(
                        id = slot,
                        name = botNames[slot],
                        isHuman = false,
                        isLocalControl = false,
                        design = botDesigns[slot],
                        color = chosenColor,
                        sticker = CarSticker.NONE,
                        x = sp.first,
                        y = sp.second,
                        angle = sp.third
                    )
                )
            }
        }

        vehicles.forEach { v -> paintArea(v.x, v.y, 92f, v.id, emitSparks = false) }
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.42f, PowerUpType.PAINT_BOMB))
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.62f, PowerUpType.NITRO_BOOST))
        recalcScores()
    }

    fun activateTurboFor(slot: Int, onEvent: (PowerUpType?, Boolean, String?) -> Unit) {
        val v = vehicles.getOrNull(slot) ?: return
        val mult = if (slot == 0) 1f + (playerNitroLv - 1) * 0.18f else 1f
        v.boostTimer = max(v.boostTimer, 4.5f * mult)
        shockwaves.add(Shockwave(v.x, v.y, Color(0xFFFFD000), 18f, 130f, 1f, 11f))
        spawnParticles(v.x, v.y, Color(0xFFFFD000), 18, 280f)
        popups.add(FloatingText(v.x, v.y - 54f, "TURBO!", Color(0xFFFFF08A)))
        onEvent(PowerUpType.NITRO_BOOST, slot == localPlayerSlot, null)
    }

    fun activateFreezeFor(slot: Int, onEvent: (PowerUpType?, Boolean, String?) -> Unit) {
        val v = vehicles.getOrNull(slot) ?: return
        for (other in vehicles) {
            if (other.id != slot) {
                other.freezeTimer = max(other.freezeTimer, 3.2f)
                shockwaves.add(Shockwave(other.x, other.y, Color(0xFF8CFFFF), 18f, 95f, 0.95f, 9f))
            }
        }
        shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00E5FF), 26f, 680f, 0.9f, 14f))
        spawnParticles(v.x, v.y, Color(0xFF8CFFFF), 20, 320f)
        screenShake = max(screenShake, 10f)
        popups.add(FloatingText(v.x, v.y - 54f, "FREEZE!", Color(0xFFB3FAFF)))
        onEvent(PowerUpType.EMP_FREEZE, slot == localPlayerSlot, null)
    }

    fun step(
        dt: Float,
        joystickActive: Boolean,
        joystickVec: Offset,
        remoteInputs: (Int) -> Triple<Float, Float, String> = { Triple(0f, 0f, "NONE") },
        onEvent: (PowerUpType?, Boolean, String?) -> Unit
    ): Boolean {
        simTime += dt
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 42f)

        updateParticles(dt)
        updateShockwaves(dt)
        updatePopups(dt)

        if (isDemo) {
            demoElapsed += dt
            if (demoElapsed > 34f) {
                demoElapsed = 0f
                grid.fill(-1)
                vehicles.forEach { v -> paintArea(v.x, v.y, 88f, v.id, emitSparks = false) }
            }
        }

        if (!isDemo && countdownRemaining > 0f) {
            val prevCeil = ceil(countdownRemaining).toInt()
            countdownRemaining = max(0f, countdownRemaining - dt)
            val nowCeil = ceil(countdownRemaining).toInt()
            if (nowCeil != prevCeil && nowCeil in 1..2 && nowCeil < lastBeepSecond) {
                lastBeepSecond = nowCeil
                onEvent(null, false, "BEEP")
            }
            if (countdownRemaining == 0f) {
                val lv = vehicles.getOrNull(localPlayerSlot)
                if (lv != null) shockwaves.add(Shockwave(lv.x, lv.y, lv.color.bright, 24f, 220f, 1f, 14f))
                onEvent(null, false, "GO")
            }
            return false
        }

        if (!isDemo) {
            timeRemaining -= dt
            if (timeRemaining <= 0f) {
                timeRemaining = 0f
                recalcScores()
                return true
            }
        }

        spawnTimer -= dt
        if (spawnTimer <= 0f && powerUps.size < 4) {
            val px = Random.nextFloat() * (ARENA_W - 220f) + 110f
            val py = Random.nextFloat() * (ARENA_H - 280f) + 140f
            powerUps.add(PowerUp(px, py, PowerUpType.entries.random()))
            spawnTimer = if (isDemo) 3.0f else 3.4f
        }

        powerUps.forEach {
            it.age += dt
            it.pulledByPlayer = false
        }

        val pad = 38f
        for (v in vehicles) {
            if (v.freezeTimer > 0f) v.freezeTimer = max(0f, v.freezeTimer - dt)
            if (v.boostTimer > 0f) v.boostTimer = max(0f, v.boostTimer - dt)
            if (v.megaTimer > 0f) v.megaTimer = max(0f, v.megaTimer - dt)
            if (v.freezeTimer > 0f) continue

            val baseSpeed = if (v.isLocalControl) {
                295f + (playerEngineLv - 1) * 32f
            } else if (v.isHuman) {
                310f
            } else {
                275f * difficulty.botSpeedFactor
            }
            val currentSpeed = if (v.boostTimer > 0f) baseSpeed * 1.54f else baseSpeed

            if (v.isLocalControl) {
                if (joystickActive && joystickVec.getDistance() > 0.08f) {
                    steerToward(v, joystickVec.x, joystickVec.y, currentSpeed, dt, pad)
                } else {
                    v.steerVisual *= 0.8f
                    emitCarExhaust(v, dt, moving = false)
                }
            } else if (v.isHuman) {
                val (dx, dy, act) = remoteInputs(v.id)
                if (act == "TURBO") activateTurboFor(v.id, onEvent)
                if (act == "FREEZE") activateFreezeFor(v.id, onEvent)
                if (hypot(dx, dy) > 0.08f) {
                    steerToward(v, dx, dy, currentSpeed, dt, pad)
                } else {
                    v.steerVisual *= 0.8f
                    emitCarExhaust(v, dt, moving = false)
                }
            } else {
                updateBotSteering(v, dt, currentSpeed)
                v.x = (v.x + cos(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_W - pad)
                v.y = (v.y + sin(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_H - pad)
                emitCarExhaust(v, dt, moving = true)
            }

            val baseRadius = if (v.isLocalControl) 34f + (playerWidthLv - 1) * 14f else 38f
            val radius = if (v.megaTimer > 0f) baseRadius + 46f else baseRadius
            paintArea(v.x, v.y, radius, v.id, emitSparks = true)

            if (v.isLocalControl && playerMagnetLv > 1) {
                val pullRange = 90f +
