package com.neon.turf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HashSet
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*
import kotlin.random.Random

// ------------------------------------------------------------
// SHARED CONSTANTS & ECONOMY
// ------------------------------------------------------------

const val ARENA_W = 1000f
const val ARENA_H = 1520f
const val GRID_COLS = 18
const val GRID_ROWS = 26
const val TOTAL_CELLS = GRID_COLS * GRID_ROWS
const val ROUND_DURATION_SEC = 60f
const val COUNTDOWN_SEC = 2.4f
const val MAX_UPGRADE_LEVEL = 5

const val TURBO_CHARGE_COST = 60
const val FREEZE_CHARGE_COST = 80
const val MAX_CHARGES_PER_MATCH = 3
const val BOOSTER_COOLDOWN_SEC = 5.0f
const val MAX_BOOSTER_STOCK = 25
const val MAX_NET_AVATAR_BYTES = 9_500

// ------------------------------------------------------------
// ENUMS & CATALOG
// ------------------------------------------------------------

enum class GameScreen { WELCOME, MENU, LOBBY, GARAGE, PLAYING, GAME_OVER }
enum class PlayMode { SOLO, LOCAL_NEARBY, ONLINE }
enum class GarageTab { DESIGN, COLOR, STICKER, UPGRADE }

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

enum class CarSticker(val id: String, val title: String, val desc: String, val cost: Int) {
    NONE("NONE", "CLEAN", "Factory finish (no decal)", 0),
    BOLT("BOLT", "SHOCK BOLT", "Twin gold hood lightning", 90),
    FLAME("FLAME", "NITRO FLAME", "Sweeping fender blaze", 140),
    STAR("STAR", "APEX STAR", "White & gold rally star", 160),
    CHECKER("CHECKER", "FINISH FLAG", "Checkered speed stripe", 190),
    SHARK("SHARK", "APEX JAWS", "Front bumper teeth decal", 240),
    SKULL("SKULL", "PHANTOM", "Roof emblem crest", 300),
    CROSSHAIR("CROSSHAIR", "TARGET X", "Neon tactical reticle", 260);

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

fun upgradeCost(currentLevel: Int): Int = when (currentLevel) {
    1 -> 100
    2 -> 220
    3 -> 400
    4 -> 650
    else -> Int.MAX_VALUE
}

// ------------------------------------------------------------
// PLAYER PROFILE & PROGRESS
// ------------------------------------------------------------

data class PlayerProgress(
    val profileCompleted: Boolean = false,
    val nickname: String = "Racer",
    val email: String = "",
    val isGuest: Boolean = true,
    val passwordHash: String = "",
    val passwordSalt: String = "",
    val coins: Int = 220,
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
    val upgradeMagnet: Int = 1,
    val turboCharges: Int = 2,
    val freezeCharges: Int = 2
) {
    fun levelOf(stat: UpgradeStat): Int = when (stat) {
        UpgradeStat.ENGINE -> upgradeEngine
        UpgradeStat.WIDTH -> upgradeWidth
        UpgradeStat.NITRO -> upgradeNitro
        UpgradeStat.MAGNET -> upgradeMagnet
    }

    fun canAffordAnything(): Boolean {
        val nextUpgrade = UpgradeStat.entries
            .map { levelOf(it) }
            .filter { it < MAX_UPGRADE_LEVEL }
            .minOfOrNull { upgradeCost(it) } ?: Int.MAX_VALUE
        val nextCar = CarDesign.entries
            .filter { it.id !in unlockedDesigns }
            .minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val nextColor = CarColor.entries
            .filter { it.id !in unlockedColors }
            .minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val nextSticker = CarSticker.entries
            .filter { it.id !in unlockedStickers }
            .minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val nextBooster = min(
            if (turboCharges < MAX_BOOSTER_STOCK) TURBO_CHARGE_COST else Int.MAX_VALUE,
            if (freezeCharges < MAX_BOOSTER_STOCK) FREEZE_CHARGE_COST else Int.MAX_VALUE
        )
        return coins >= min(nextUpgrade, min(nextCar, min(nextColor, min(nextSticker, nextBooster))))
    }
}

data class RankedPlayer(
    val slot: Int,
    val label: String,
    val color: CarColor,
    val design: CarDesign,
    val sticker: CarSticker,
    val percent: Int,
    val isLocalHuman: Boolean,
    val isBot: Boolean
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
    val modeLabel: String
)

// ------------------------------------------------------------
// SIMULATION ENTITIES
// ------------------------------------------------------------

class Vehicle(
    val id: Int,
    var displayName: String,
    var isLocalHuman: Boolean,
    var isBot: Boolean,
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
    var trailTimer: Float = 0f,
    var netTargetX: Float = x,
    var netTargetY: Float = y,
    var netTargetAngle: Float = angle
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

data class SimEvent(
    val type: String,
    val slot: Int,
    val x: Float,
    val y: Float,
    val powerUp: PowerUpType? = null,
    val byLocalHuman: Boolean = false
)

// ------------------------------------------------------------
// PASSWORD HASHING (NEVER STORES RAW PASSWORD)
// ------------------------------------------------------------

object PasswordHasher {
    fun newSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun hash(password: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = "$salt:$password".toByteArray(Charsets.UTF_8)
        return Base64.encodeToString(digest.digest(input), Base64.NO_WRAP)
    }
}

// ------------------------------------------------------------
// PERSISTENT SAVE MANAGER (MIGRATES v2 -> v3 AUTOMATICALLY)
// ------------------------------------------------------------

class SaveManager(context: Context) {
    private val prefs = context.getSharedPreferences("neon_turf_v3_prefs", Context.MODE_PRIVATE)
    private val legacyPrefs = context.getSharedPreferences("neon_turf_v2_prefs", Context.MODE_PRIVATE)

    fun load(): PlayerProgress {
        val hasV3 = prefs.contains("coins") || prefs.contains("profile_completed")
        val src = if (hasV3) prefs else legacyPrefs

        val designs = src.getStringSet("unlocked_designs", null)
            ?.toHashSet()?.apply { add(CarDesign.APEX_GT.id) }
            ?: setOf(CarDesign.APEX_GT.id)
        val colors = src.getStringSet("unlocked_colors", null)
            ?.toHashSet()?.apply { add(CarColor.CYAN.id) }
            ?: setOf(CarColor.CYAN.id)
        val stickers = prefs.getStringSet("unlocked_stickers", null)
            ?.toHashSet()?.apply { add(CarSticker.NONE.id) }
            ?: setOf(CarSticker.NONE.id)

        return PlayerProgress(
            profileCompleted = prefs.getBoolean("profile_completed", false),
            nickname = prefs.getString("nickname", "Racer")?.trim()?.take(14).orEmpty().ifEmpty { "Racer" },
            email = prefs.getString("email", "").orEmpty(),
            isGuest = prefs.getBoolean("is_guest", true),
            passwordHash = prefs.getString("pw_hash", "").orEmpty(),
            passwordSalt = prefs.getString("pw_salt", "").orEmpty(),
            coins = src.getInt("coins", 220),
            wins = src.getInt("wins", 0),
            matches = src.getInt("matches", 0),
            streak = src.getInt("streak", 0),
            bestTurf = src.getInt("best_turf", 0),
            soundEnabled = src.getBoolean("sound_enabled", true),
            selectedDesign = CarDesign.fromId(src.getString("selected_design", CarDesign.APEX_GT.id)),
            selectedColor = CarColor.fromId(src.getString("selected_color", CarColor.CYAN.id)),
            selectedSticker = CarSticker.fromId(prefs.getString("selected_sticker", CarSticker.NONE.id)),
            unlockedDesigns = designs,
            unlockedColors = colors,
            unlockedStickers = stickers,
            upgradeEngine = src.getInt("up_engine", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeWidth = src.getInt("up_width", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeNitro = src.getInt("up_nitro", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeMagnet = src.getInt("up_magnet", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            turboCharges = prefs.getInt("turbo_charges", 2).coerceIn(0, MAX_BOOSTER_STOCK),
            freezeCharges = prefs.getInt("freeze_charges", 2).coerceIn(0, MAX_BOOSTER_STOCK)
        )
    }

    fun save(p: PlayerProgress) {
        prefs.edit()
            .putBoolean("profile_completed", p.profileCompleted)
            .putString("nickname", p.nickname.trim().take(14).ifEmpty { "Racer" })
            .putString("email", p.email.trim())
            .putBoolean("is_guest", p.isGuest)
            .putString("pw_hash", p.passwordHash)
            .putString("pw_salt", p.passwordSalt)
            .putInt("coins", p.coins)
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
            .putInt("turbo_charges", p.turboCharges)
            .putInt("freeze_charges", p.freezeCharges)
            .apply()
    }
}

// ------------------------------------------------------------
// PROFILE AVATAR STORE (INTERNAL APP STORAGE, NO PERMISSION)
// ------------------------------------------------------------

object AvatarStore {
    private fun localFile(context: Context) = File(context.filesDir, "profile_avatar.jpg")
    private fun netFile(context: Context) = File(context.filesDir, "profile_avatar_net.jpg")

    fun saveAvatarFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxSide = max(info.size.width, info.size.height)
                    if (maxSide > 768) {
                        val scale = 768f / maxSide
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                while (max(bounds.outWidth / sample, bounds.outHeight / sample) > 768) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            } ?: return false

            val localBmp = cropAndScaleSquare(decoded, 256)
            FileOutputStream(localFile(context)).use { out ->
                localBmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }

            // Produce a tiny <= 9.5 KB thumbnail for Nearby Wi-Fi/BT transfer
            val netBmp = cropAndScaleSquare(localBmp, 112)
            val baos = ByteArrayOutputStream()
            var q = 72
            while (q >= 24) {
                baos.reset()
                netBmp.compress(Bitmap.CompressFormat.JPEG, q, baos)
                if (baos.size() <= MAX_NET_AVATAR_BYTES) break
                q -= 12
            }
            if (baos.size() in 1..MAX_NET_AVATAR_BYTES) {
                netFile(context).writeBytes(baos.toByteArray())
            } else {
                val tiny = cropAndScaleSquare(netBmp, 72)
                baos.reset()
                tiny.compress(Bitmap.CompressFormat.JPEG, 45, baos)
                if (baos.size() in 1..MAX_NET_AVATAR_BYTES) {
                    netFile(context).writeBytes(baos.toByteArray())
                }
                if (tiny !== netBmp) tiny.recycle()
            }

            if (netBmp !== localBmp) netBmp.recycle()
            if (localBmp !== decoded) localBmp.recycle()
            decoded.recycle()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun loadAvatarBitmap(context: Context): Bitmap? {
        val f = localFile(context)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    fun loadAvatarBytesForNet(context: Context): ByteArray? {
        val f = netFile(context)
        if (!f.exists() || f.length() !in 1..MAX_NET_AVATAR_BYTES) return null
        return try {
            f.readBytes()
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeAvatarBytes(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_NET_AVATAR_BYTES) return null
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
    }

    fun clearAvatar(context: Context) {
        try {
            localFile(context).delete()
            netFile(context).delete()
        } catch (_: Throwable) {
        }
    }

    private fun cropAndScaleSquare(src: Bitmap, targetSize: Int): Bitmap {
        val side = min(src.width, src.height)
        val xOff = (src.width - side) / 2
        val yOff = (src.height - side) / 2
        val square = Bitmap.createBitmap(src, xOff, yOff, side, side)
        val scaled = if (side == targetSize) square
        else Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
        if (scaled !== square && square !== src) square.recycle()
        return scaled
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
            // Audio unavailable; fail silently
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Throwable) {
            }
            activeTracks.decrementAndGet()
        }
    }

    fun release() {
        scope.cancel()
    }
}

// ------------------------------------------------------------
// SIMULATION ENGINE (DEMO, SOLO, HOST MP, CLIENT MP)
// ------------------------------------------------------------

class ArenaSimulation {
    val grid = IntArray(TOTAL_CELLS) { -1 }
    val vehicles = ArrayList<Vehicle>(4)
    val powerUps = ArrayList<PowerUp>(6)
    val shockwaves = ArrayList<Shockwave>(16)
    val particles = ArrayList<Particle>(180)
    val popups = ArrayList<FloatingText>(14)
    val scores = IntArray(4)

    val engineLevels = IntArray(4) { 1 }
    val widthLevels = IntArray(4) { 1 }
    val nitroLevels = IntArray(4) { 1 }
    val magnetLevels = IntArray(4) { 1 }

    val turboUsedThisMatch = IntArray(4)
    val freezeUsedThisMatch = IntArray(4)
    val turboCooldown = FloatArray(4)
    val freezeCooldown = FloatArray(4)

    var isDemo: Boolean = true
    var isMultiplayer: Boolean = false
    var isHostAuthoritative: Boolean = true
    var localSlot: Int = 0
    var difficulty: Difficulty = Difficulty.PRO
    var timeRemaining: Float = ROUND_DURATION_SEC
    var countdownRemaining: Float = 0f
    var lastBeepSecond: Int = 4
    var demoElapsed: Float = 0f
    var spawnTimer: Float = 0f
    var screenShake: Float = 0f
    var simTime: Float = 0f
    var leaderId: Int = -1

    private val remoteActive = BooleanArray(4)
    private val remoteDx = FloatArray(4)
    private val remoteDy = FloatArray(4)
    private val dirtyCells = HashMap<Int, Int>(96)

    fun reset(
        demo: Boolean,
        progress: PlayerProgress,
        diff: Difficulty,
        multiplayerRoster: List<PeerProfile>? = null,
        mySlot: Int = 0,
        hostAuthoritative: Boolean = true,
        roundSec: Float = ROUND_DURATION_SEC
    ) {
        isDemo = demo
        isMultiplayer = !demo && multiplayerRoster != null
        isHostAuthoritative = demo || hostAuthoritative
        localSlot = if (demo) 0 else mySlot.coerceIn(0, 3)
        difficulty = diff

        grid.fill(-1)
        dirtyCells.clear()
        vehicles.clear()
        powerUps.clear()
        shockwaves.clear()
        particles.clear()
        popups.clear()
        scores.fill(0)
        remoteActive.fill(false)
        remoteDx.fill(0f)
        remoteDy.fill(0f)
        turboUsedThisMatch.fill(0)
        freezeUsedThisMatch.fill(0)
        turboCooldown.fill(0f)
        freezeCooldown.fill(0f)
        engineLevels.fill(1)
        widthLevels.fill(1)
        nitroLevels.fill(1)
        magnetLevels.fill(1)

        timeRemaining = roundSec
        countdownRemaining = if (demo) 0f else COUNTDOWN_SEC
        lastBeepSecond = 4
        demoElapsed = 0f
        spawnTimer = 1.6f
        screenShake = 0f
        leaderId = -1

        val spawns = arrayOf(
            Triple(180f, 1260f, -PI.toFloat() / 2f),
            Triple(820f, 260f, PI.toFloat() / 2f),
            Triple(180f, 260f, 0.2f),
            Triple(820f, 1260f, PI.toFloat() + 0.2f)
        )
        val botNames = listOf("VEX", "NOVA", "BLITZ", "KAI")
        val botDesigns = listOf(CarDesign.DRIFT_X, CarDesign.HYPER_V, CarDesign.CYBER_RX, CarDesign.APEX_GT)
        val botStickers = listOf(CarSticker.FLAME, CarSticker.BOLT, CarSticker.CROSSHAIR, CarSticker.STAR)

        val rosterBySlot = multiplayerRoster?.associateBy { it.slot } ?: emptyMap()
        val usedColors = HashSet<CarColor>()
        if (multiplayerRoster == null) {
            usedColors.add(progress.selectedColor)
        } else {
            rosterBySlot.values.forEach { usedColors.add(CarColor.fromId(it.colorId)) }
        }
        val availableBotColors = ArrayDeque(CarColor.entries.filter { it !in usedColors })

        for (slot in 0..3) {
            val (sx, sy, sang) = spawns[slot]
            val peer = rosterBySlot[slot]
            if (isMultiplayer && peer != null) {
                val pColor = CarColor.fromId(peer.colorId)
                engineLevels[slot] = peer.engineLv
                widthLevels[slot] = peer.widthLv
                nitroLevels[slot] = peer.nitroLv
                magnetLevels[slot] = peer.magnetLv
                vehicles.add(
                    Vehicle(
                        id = slot,
                        displayName = peer.nickname.ifBlank { "Racer ${slot + 1}" },
                        isLocalHuman = (slot == localSlot),
                        isBot = false,
                        design = CarDesign.fromId(peer.designId),
                        color = pColor,
                        sticker = CarSticker.fromId(peer.stickerId),
                        x = sx,
                        y = sy,
                        angle = sang
                    )
                )
            } else if (!isMultiplayer && slot == 0) {
                engineLevels[0] = progress.upgradeEngine
                widthLevels[0] = progress.upgradeWidth
                nitroLevels[0] = progress.upgradeNitro
                magnetLevels[0] = progress.upgradeMagnet
                vehicles.add(
                    Vehicle(
                        id = 0,
                        displayName = progress.nickname.ifBlank { "YOU" },
                        isLocalHuman = !demo,
                        isBot = demo,
                        design = progress.selectedDesign,
                        color = progress.selectedColor,
                        sticker = progress.selectedSticker,
                        x = sx,
                        y = sy,
                        angle = sang
                    )
                )
            } else {
                val bColor = availableBotColors.removeFirstOrNull()
                    ?: CarColor.entries[slot % CarColor.entries.size]
                vehicles.add(
                    Vehicle(
                        id = slot,
                        displayName = botNames[slot],
                        isLocalHuman = false,
                        isBot = true,
                        design = botDesigns[slot],
                        color = bColor,
                        sticker = botStickers[slot],
                        x = sx,
                        y = sy,
                        angle = sang
                    )
                )
            }
        }

        // Initial corner splash pads
        if (isHostAuthoritative) {
            vehicles.forEach { v -> paintArea(v.x, v.y, 92f, v.id, emitSparks = false) }
            powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.42f, PowerUpType.PAINT_BOMB))
            powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.62f, PowerUpType.NITRO_BOOST))
            recalcScores()
        }
    }

    fun applyRemoteInput(input: NetClientInput, onEvent: (SimEvent) -> Unit) {
        if (!isHostAuthoritative || input.slot !in 0..3) return
        val dx = if (input.dx.isFinite()) input.dx.coerceIn(-1f, 1f) else 0f
        val dy = if (input.dy.isFinite()) input.dy.coerceIn(-1f, 1f) else 0f
        remoteActive[input.slot] = input.active
        remoteDx[input.slot] = dx
        remoteDy[input.slot] = dy

        when (input.action) {
            "TURBO" -> activateTurbo(input.slot)?.let(onEvent)
            "FREEZE" -> activateFreeze(input.slot)?.let(onEvent)
        }
    }

    fun activateTurbo(slot: Int): SimEvent? {
        if (isDemo || countdownRemaining > 0f || slot !in 0..3) return null
        val v = vehicles.getOrNull(slot) ?: return null
        if (v.freezeTimer > 0f || turboCooldown[slot] > 0f || turboUsedThisMatch[slot] >= MAX_CHARGES_PER_MATCH) {
            return null
        }
        val nitroMult = 1f + (nitroLevels[slot] - 1) * 0.2f
        v.boostTimer = max(v.boostTimer, 3.8f * nitroMult)
        turboUsedThisMatch[slot]++
        turboCooldown[slot] = BOOSTER_COOLDOWN_SEC
        spawnTurboFx(v)
        return SimEvent("NITRO", slot, v.x, v.y, PowerUpType.NITRO_BOOST, slot == localSlot)
    }

    fun activateFreeze(slot: Int): SimEvent? {
        if (isDemo || countdownRemaining > 0f || slot !in 0..3) return null
        val v = vehicles.getOrNull(slot) ?: return null
        if (freezeCooldown[slot] > 0f || freezeUsedThisMatch[slot] >= MAX_CHARGES_PER_MATCH) {
            return null
        }
        for (other in vehicles) {
            if (other.id != slot) {
                other.freezeTimer = max(other.freezeTimer, 2.8f)
            }
        }
        freezeUsedThisMatch[slot]++
        freezeCooldown[slot] = BOOSTER_COOLDOWN_SEC
        spawnFreezeFx(v)
        return SimEvent("FREEZE", slot, v.x, v.y, PowerUpType.EMP_FREEZE, slot == localSlot)
    }

    /**
     * Host / Solo / Demo tick. Returns true when gameplay match reaches 0s.
     */
    fun step(
        dt: Float,
        localJoyActive: Boolean,
        localJoyVec: Offset,
        onEvent: (SimEvent) -> Unit
    ): Boolean {
        simTime += dt
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 42f)

        for (i in 0..3) {
            if (turboCooldown[i] > 0f) turboCooldown[i] = max(0f, turboCooldown[i] - dt)
            if (freezeCooldown[i] > 0f) freezeCooldown[i] = max(0f, freezeCooldown[i] - dt)
        }

        updateParticles(dt)
        updateShockwaves(dt)
        updatePopups(dt)

        // Client smoothly interpolates host snapshot positions
        if (!isHostAuthoritative) {
            for (v in vehicles) {
                val dist = hypot(v.netTargetX - v.x, v.netTargetY - v.y)
                if (dist > 150f) {
                    v.x = v.netTargetX
                    v.y = v.netTargetY
                } else {
                    val alpha = min(1f, dt * 16f)
                    v.x += (v.netTargetX - v.x) * alpha
                    v.y += (v.netTargetY - v.y) * alpha
                }
                v.angle = wrapAngle(v.angle + wrapAngle(v.netTargetAngle - v.angle) * min(1f, dt * 18f))
                if (v.freezeTimer > 0f) v.freezeTimer = max(0f, v.freezeTimer - dt)
                if (v.boostTimer > 0f) v.boostTimer = max(0f, v.boostTimer - dt)
                if (v.megaTimer > 0f) v.megaTimer = max(0f, v.megaTimer - dt)
                emitCarExhaust(v, dt, moving = dist > 2f)
            }
            powerUps.forEach { it.age += dt }
            return !isDemo && timeRemaining <= 0f
        }

        // Loop live demo background cleanly
        if (isDemo) {
            demoElapsed += dt
            if (demoElapsed > 34f) {
                demoElapsed = 0f
                grid.fill(-1)
                vehicles.forEach { v -> paintArea(v.x, v.y, 88f, v.id, emitSparks = false) }
            }
        }

        // Pre-match 3-2-1-GO countdown
        if (!isDemo && countdownRemaining > 0f) {
            val prevCeil = ceil(countdownRemaining).toInt()
            countdownRemaining = max(0f, countdownRemaining - dt)
            val nowCeil = ceil(countdownRemaining).toInt()
            if (nowCeil != prevCeil && nowCeil in 1..2 && nowCeil < lastBeepSecond) {
                lastBeepSecond = nowCeil
                onEvent(SimEvent("BEEP", localSlot, ARENA_W / 2f, ARENA_H / 2f))
            }
            if (countdownRemaining == 0f) {
                val lv = vehicles.getOrNull(localSlot)
                if (lv != null) {
                    shockwaves.add(Shockwave(lv.x, lv.y, lv.color.bright, 24f, 220f, 1f, 14f))
                }
                onEvent(SimEvent("GO", localSlot, ARENA_W / 2f, ARENA_H / 2f))
            }
            return false
        }

        // Match Timer
        if (!isDemo) {
            timeRemaining -= dt
            if (timeRemaining <= 0f) {
                timeRemaining = 0f
                recalcScores()
                return true
            }
        }

        // Spawn Power-Ups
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

        // Update Vehicles
        val pad = 38f
        for (v in vehicles) {
            if (v.freezeTimer > 0f) v.freezeTimer = max(0f, v.freezeTimer - dt)
            if (v.boostTimer > 0f) v.boostTimer = max(0f, v.boostTimer - dt)
            if (v.megaTimer > 0f) v.megaTimer = max(0f, v.megaTimer - dt)
            if (v.freezeTimer > 0f) continue

            val baseSpeed = if (!v.isBot) {
                295f + (engineLevels[v.id] - 1) * 32f
            } else {
                275f * difficulty.botSpeedFactor
            }
            val currentSpeed = if (v.boostTimer > 0f) baseSpeed * 1.54f else baseSpeed

            if (v.isLocalHuman) {
                if (localJoyActive && localJoyVec.getDistance() > 0.08f) {
                    steerPlayerCar(v, localJoyVec.x, localJoyVec.y, currentSpeed, dt, pad)
                    emitCarExhaust(v, dt, moving = true)
                } else {
                    v.steerVisual *= 0.8f
                    emitCarExhaust(v, dt, moving = false)
                }
            } else if (!v.isBot) {
                if (remoteActive[v.id] && hypot(remoteDx[v.id], remoteDy[v.id]) > 0.08f) {
                    steerPlayerCar(v, remoteDx[v.id], remoteDy[v.id], currentSpeed, dt, pad)
                    emitCarExhaust(v, dt, moving = true)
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

            // Paint neon trail
            val baseRadius = if (!v.isBot) 34f + (widthLevels[v.id] - 1) * 14f else 38f
            val radius = if (v.megaTimer > 0f) baseRadius + 46f else baseRadius
            paintArea(v.x, v.y, radius, v.id, emitSparks = true)

            // Power-Up Magnet Pull for human racers
            if (!v.isBot && magnetLevels[v.id] > 1) {
                val pullRange = 90f + (magnetLevels[v.id] - 1) * 62f
                for (p in powerUps) {
                    val dx = v.x - p.x
                    val dy = v.y - p.y
                    val dist = hypot(dx, dy)
                    if (dist < pullRange && dist > 1f) {
                        val pullSpeed = 240f + magnetLevels[v.id] * 65f
                        p.x += (dx / dist) * pullSpeed * dt
                        p.y += (dy / dist) * pullSpeed * dt
                        if (v.isLocalHuman) p.pulledByPlayer = true
                    }
                }
            }

            // Check Power-Up Collisions
            val pIter = powerUps.iterator()
            while (pIter.hasNext()) {
                val p = pIter.next()
                val grabDist = if (!v.isBot) 68f else 58f
                if (hypot(p.x - v.x, p.y - v.y) < grabDist) {
                    pIter.remove()
                    triggerPowerUp(v, p, onEvent)
                }
            }
        }

        recalcScores()
        return false
    }

    private fun steerPlayerCar(
        v: Vehicle,
        dx: Float,
        dy: Float,
        speed: Float,
        dt: Float,
        pad: Float
    ) {
        val targetAngle = atan2(dy, dx)
        val diff = wrapAngle(targetAngle - v.angle)
        val turn = diff.coerceIn(-10.5f * dt, 10.5f * dt)
        v.angle = wrapAngle(v.angle + turn)
        v.steerVisual = (diff * 1.6f).coerceIn(-0.45f, 0.45f)
        v.x = (v.x + cos(v.angle) * speed * dt).coerceIn(pad, ARENA_W - pad)
        v.y = (v.y + sin(v.angle) * speed * dt).coerceIn(pad, ARENA_H - pad)
    }

    private fun updateBotSteering(v: Vehicle, dt: Float, currentSpeed: Float) {
        v.retargetTimer -= dt
        val nearestPowerUp = powerUps.minByOrNull { hypot(it.x - v.x, it.y - v.y) }
        val seekDist = 260f + difficulty.botSmartness * 360f
        if (nearestPowerUp != null && hypot(nearestPowerUp.x - v.x, nearestPowerUp.y - v.y) < seekDist) {
            v.targetX = nearestPowerUp.x
            v.targetY = nearestPowerUp.y
        } else if (v.retargetTimer <= 0f || hypot(v.targetX - v.x, v.targetY - v.y) < 90f) {
            var bestX = Random.nextFloat() * (ARENA_W - 180f) + 90f
            var bestY = Random.nextFloat() * (ARENA_H - 220f) + 110f
            val samples = if (isDemo) 3 else (2 + (difficulty.botSmartness * 5).toInt())
            var bestScore = -999
            repeat(samples) {
                val sx = Random.nextFloat() * (ARENA_W - 160f) + 80f
                val sy = Random.nextFloat() * (ARENA_H - 200f) + 100f
                val c = (sx / (ARENA_W / GRID_COLS)).toInt().coerceIn(0, GRID_COLS - 1)
                val r = (sy / (ARENA_H / GRID_ROWS)).toInt().coerceIn(0, GRID_ROWS - 1)
                val owner = grid[r * GRID_COLS + c]
                val s = when (owner) {
                    -1 -> 3
                    v.id -> 0
                    else -> 2
                }
                if (s > bestScore) {
                    bestScore = s
                    bestX = sx
                    bestY = sy
                }
            }
            v.targetX = bestX
            v.targetY = bestY
            v.retargetTimer = Random.nextFloat() * 1.4f + 0.9f
        }

        val desired = atan2(v.targetY - v.y, v.targetX - v.x)
        val diff = wrapAngle(desired - v.angle)
        val maxTurn = (4.2f + currentSpeed * 0.006f) * dt
        v.angle = wrapAngle(v.angle + diff.coerceIn(-maxTurn, maxTurn))
        v.steerVisual = (diff * 1.4f).coerceIn(-0.42f, 0.42f)
    }

    private fun triggerPowerUp(v: Vehicle, p: PowerUp, onEvent: (SimEvent) -> Unit) {
        val nitroMult = if (!v.isBot) 1f + (nitroLevels[v.id] - 1) * 0.22f else 1f
        when (p.type) {
            PowerUpType.PAINT_BOMB -> {
                val blastRadius = if (!v.isBot) 165f + (nitroLevels[v.id] - 1) * 28f else 150f
                paintArea(v.x, v.y, blastRadius, v.id, emitSparks = false)
                spawnBombFx(v, blastRadius)
                onEvent(SimEvent("BOOM", v.id, v.x, v.y, p.type, v.isLocalHuman))
            }
            PowerUpType.NITRO_BOOST -> {
                v.boostTimer = 4.0f * nitroMult
                spawnTurboFx(v)
                onEvent(SimEvent("NITRO", v.id, v.x, v.y, p.type, v.isLocalHuman))
            }
            PowerUpType.EMP_FREEZE -> {
                for (other in vehicles) {
                    if (other.id != v.id) {
                        other.freezeTimer = if (!v.isBot) 3.2f else 2.0f
                    }
                }
                spawnFreezeFx(v)
                onEvent(SimEvent("FREEZE", v.id, v.x, v.y, p.type, v.isLocalHuman))
            }
            PowerUpType.MEGA_PAINT -> {
                v.megaTimer = 4.8f * nitroMult
                shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00F59B), 18f, 130f, 0.95f, 12f))
                spawnParticles(v.x, v.y, v.color.bright, 16, 240f)
                if (!isDemo && v.isLocalHuman) {
                    popups.add(FloatingText(v.x, v.y - 50f, "MEGA PAINT!", Color(0xFFB3FFE1)))
                }
                onEvent(SimEvent("MEGA", v.id, v.x, v.y, p.type, v.isLocalHuman))
            }
        }
    }

    private fun spawnBombFx(v: Vehicle, radius: Float = 175f) {
        shockwaves.add(Shockwave(v.x, v.y, v.color.bright, 22f, radius * 1.25f, 1f, 20f))
        shockwaves.add(Shockwave(v.x, v.y, Color.White, 12f, radius * 0.85f, 0.95f, 10f))
        spawnParticles(v.x, v.y, v.color.primary, 24, 380f)
        spawnParticles(v.x, v.y, v.color.bright, 14, 260f)
        if (!isDemo) {
            screenShake = max(screenShake, if (v.isLocalHuman) 16f else 8f)
            popups.add(FloatingText(v.x, v.y - 50f, "BOOM!", v.color.bright))
        }
    }

    private fun spawnTurboFx(v: Vehicle) {
        shockwaves.add(Shockwave(v.x, v.y, Color(0xFFFFD000), 18f, 115f, 0.95f, 10f))
        spawnParticles(v.x, v.y, Color(0xFFFFD000), 16, 260f)
        if (!isDemo && v.isLocalHuman) {
            popups.add(FloatingText(v.x, v.y - 50f, "NITRO!", Color(0xFFFFF08A)))
        }
    }

    private fun spawnFreezeFx(v: Vehicle) {
        for (other in vehicles) {
            if (other.id != v.id) {
                shockwaves.add(Shockwave(other.x, other.y, Color(0xFF8CFFFF), 18f, 95f, 0.9f, 8f))
            }
        }
        shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00E5FF), 24f, 650f, 0.85f, 14f))
        spawnParticles(v.x, v.y, Color(0xFF8CFFFF), 20, 320f)
        if (!isDemo) {
            screenShake = max(screenShake, 10f)
            popups.add(FloatingText(v.x, v.y - 50f, "FREEZE!", Color(0xFFB3FAFF)))
        }
    }

    private fun paintArea(x: Float, y: Float, radius: Float, owner: Int, emitSparks: Boolean) {
        val cellW = ARENA_W / GRID_COLS
        val cellH = ARENA_H / GRID_ROWS
        val minCol = ((x - radius) / cellW).toInt().coerceIn(0, GRID_COLS - 1)
        val maxCol = ((x + radius) / cellW).toInt().coerceIn(0, GRID_COLS - 1)
        val minRow = ((y - radius) / cellH).toInt().coerceIn(0, GRID_ROWS - 1)
        val maxRow = ((y + radius) / cellH).toInt().coerceIn(0, GRID_ROWS - 1)
        val r2 = radius * radius
        var stolen = 0
        for (r in minRow..maxRow) {
            val cy = (r + 0.5f) * cellH
            for (c in minCol..maxCol) {
                val cx = (c + 0.5f) * cellW
                val dx = cx - x
                val dy = cy - y
                if (dx * dx + dy * dy <= r2) {
                    val idx = r * GRID_COLS + c
                    val prev = grid[idx]
                    if (prev != owner) {
                        if (prev != -1) stolen++
                        grid[idx] = owner
                        if (isMultiplayer) dirtyCells[idx] = owner
                    }
                }
            }
        }
        if (emitSparks && stolen > 0 && particles.size < 160 && Random.nextFloat() < 0.36f) {
            spawnParticles(x, y, vehicles[owner].color.bright, 2, 160f)
        }
    }

    // ------------------------------------------------------------
    // MULTIPLAYER SNAPSHOT SERIALIZATION & APPLICATION
    // ------------------------------------------------------------

    fun buildSnapshot(forceFullGrid: Boolean = false): NetSnapshot {
        val cars = vehicles.map { v ->
            NetCarState(
                slot = v.id,
                x = v.x,
                y = v.y,
                angle = v.angle,
                steer = v.steerVisual,
                boost = v.boostTimer,
                freeze = v.freezeTimer,
                mega = v.megaTimer
            )
        }
        val pus = powerUps.map { NetPowerUpState(it.x, it.y, it.type.ordinal) }
        val deltas = if (forceFullGrid) {
            val out = ArrayList<Int>(TOTAL_CELLS)
            for (idx in 0 until TOTAL_CELLS) {
                if (grid[idx] != -1) {
                    out.add(idx)
                    out.add(grid[idx])
                }
            }
            dirtyCells.clear()
            out.toIntArray()
        } else {
            val out = IntArray(dirtyCells.size * 2)
            var i = 0
            for ((k, v) in dirtyCells) {
                out[i++] = k
                out[i++] = v
            }
            dirtyCells.clear()
            out
        }
        return NetSnapshot(
            timeLeft = timeRemaining,
            countdown = countdownRemaining,
            cars = cars,
            powerUps = pus,
            scores = scores.copyOf(),
            gridDeltas = deltas
        )
    }

    fun applySnapshot(snapshot: NetSnapshot) {
        timeRemaining = snapshot.timeLeft
        countdownRemaining = snapshot.countdown
        for (nc in snapshot.cars) {
            val v = vehicles.getOrNull(nc.slot) ?: continue
            v.netTargetX = nc.x
            v.netTargetY = nc.y
            v.netTargetAngle = nc.angle
            v.steerVisual = nc.steer
            v.boostTimer = nc.boost
            v.freezeTimer = nc.freeze
            v.megaTimer = nc.mega
        }
        powerUps.clear()
        for (np in snapshot.powerUps) {
            val type = PowerUpType.entries.getOrNull(np.typeOrdinal) ?: PowerUpType.PAINT_BOMB
            powerUps.add(PowerUp(np.x, np.y, type))
        }
        for (i in 0..3) {
            scores[i] = snapshot.scores.getOrElse(i) { 0 }
        }
        val d = snapshot.gridDeltas
        var i = 0
        while (i + 1 < d.size) {
            val idx = d[i]
            val owner = d[i + 1]
            if (idx in 0 until TOTAL_CELLS && owner in -1..3) {
                grid[idx] = owner
            }
            i += 2
        }
        updateLeaderFromScores()
    }

    fun applyRemoteEvent(event: NetGameEvent) {
        val v = vehicles.getOrNull(event.slot) ?: return
        when (event.type) {
            "BOOM" -> spawnBombFx(v, 175f)
            "NITRO" -> spawnTurboFx(v)
            "FREEZE" -> spawnFreezeFx(v)
            "MEGA" -> {
                shockwaves.add(Shockwave(event.x, event.y, Color(0xFF00F59B), 18f, 130f, 0.95f, 12f))
                spawnParticles(event.x, event.y, v.color.bright, 16, 240f)
                if (event.slot == localSlot) {
                    popups.add(FloatingText(event.x, event.y - 50f, "MEGA PAINT!", Color(0xFFB3FFE1)))
                }
            }
        }
    }

    // ------------------------------------------------------------
    // INTERNAL FX & SCORING
    // ------------------------------------------------------------

    private fun emitCarExhaust(v: Vehicle, dt: Float, moving: Boolean) {
        v.trailTimer -= dt
        val interval = if (v.boostTimer > 0f) 0.025f else if (moving) 0.055f else 0.16f
        if (v.trailTimer <= 0f && particles.size < 165) {
            v.trailTimer = interval
            val rearX = v.x - cos(v.angle) * 48f
            val rearY = v.y - sin(v.angle) * 48f
            val sideX = -sin(v.angle) * (if (Random.nextBoolean()) 11f else -11f)
            val sideY = cos(v.angle) * (if (Random.nextBoolean()) 11f else -11f)
            val pColor = if (v.boostTimer > 0f) Color(0xFFFFE066) else v.color.bright
            val speed = if (v.boostTimer > 0f) 170f else 85f
            particles.add(
                Particle(
                    x = rearX + sideX,
                    y = rearY + sideY,
                    vx = -cos(v.angle) * speed + (Random.nextFloat() - 0.5f) * 50f,
                    vy = -sin(v.angle) * speed + (Random.nextFloat() - 0.5f) * 50f,
                    color = pColor,
                    size = if (v.boostTimer > 0f) 9f else 5.5f,
                    life = 0.28f,
                    maxLife = 0.28f
                )
            )
        }
    }

    private fun spawnParticles(x: Float, y: Float, color: Color, count: Int, maxSpeed: Float) {
        repeat(count) {
            if (particles.size >= 175) return
            val ang = Random.nextFloat() * 2f * PI.toFloat()
            val spd = Random.nextFloat() * maxSpeed + 45f
            val maxLife = Random.nextFloat() * 0.35f + 0.25f
            particles.add(
                Particle(
                    x = x,
                    y = y,
                    vx = cos(ang) * spd,
                    vy = sin(ang) * spd,
                    color = color,
                    size = Random.nextFloat() * 9f + 4f,
                    life = maxLife,
                    maxLife = maxLife
                )
            )
        }
    }

    private fun updateParticles(dt: Float) {
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life -= dt
            if (p.life <= 0f) it.remove()
            else {
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.vx *= 0.92f
                p.vy *= 0.92f
            }
        }
    }

    private fun updateShockwaves(dt: Float) {
        val it = shockwaves.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s.radius += (s.maxRadius - s.radius) * min(1f, dt * 7.5f) + 65f * dt
            s.alpha = (1f - s.radius / s.maxRadius).coerceIn(0f, 1f)
            if (s.alpha <= 0.02f || s.radius >= s.maxRadius) it.remove()
        }
    }

    private fun updatePopups(dt: Float) {
        val it = popups.iterator()
        while (it.hasNext()) {
            val f = it.next()
            f.life -= dt
            f.y -= 52f * dt
            if (f.life <= 0f) it.remove()
        }
    }

    private fun recalcScores() {
        scores.fill(0)
        for (cell in grid) {
            if (cell in 0..3) scores[cell]++
        }
        updateLeaderFromScores()
    }

    private fun updateLeaderFromScores() {
        var best = -1
        var bestIdx = -1
        for (i in 0..3) {
            if (scores[i] > best) {
                best = scores[i]
                bestIdx = i
            }
        }
        leaderId = if (best > 0) bestIdx else -1
    }

    fun percentOf(id: Int): Int = ((scores.getOrElse(id) { 0 }.toFloat() / TOTAL_CELLS) * 100f).roundToInt()

    fun buildMatchResult(prevStreak: Int): MatchResult {
        val ranked = vehicles
            .map { v ->
                RankedPlayer(
                    slot = v.id,
                    label = v.displayName,
                    color = v.color,
                    design = v.design,
                    sticker = v.sticker,
                    percent = percentOf(v.id),
                    isLocalHuman = v.isLocalHuman,
                    isBot = v.isBot
                )
            }
            .sortedByDescending { it.percent }

        val playerRank = ranked.indexOfFirst { it.isLocalHuman }.let { if (it == -1) 4 else it + 1 }
        val playerTurf = ranked.firstOrNull { it.isLocalHuman }?.percent ?: 0
        val mult = if (isMultiplayer) 1.5f else difficulty.coinMult
        val rankBonus = when (playerRank) {
            1 -> 120
            2 -> 75
            3 -> 45
            else -> 25
        }
        val turfBonus = playerTurf * 2
        val streakBonus = if (playerRank == 1) min(100, (prevStreak + 1) * 20) else 0
        val total = ((rankBonus + turfBonus + streakBonus) * mult).roundToInt()

        return MatchResult(
            rankings = ranked,
            playerRank = playerRank,
            playerTurfPercent = playerTurf,
            rankBonus = rankBonus,
            turfBonus = turfBonus,
            streakBonus = streakBonus,
            difficultyMult = mult,
            totalCoinsEarned = total,
            modeLabel = if (isMultiplayer) "LOCAL MULTIPLAYER 1.5x" else difficulty.label
        )
    }

    private fun wrapAngle(a: Float): Float {
        var r = a
        while (r < -PI.toFloat()) r += 2f * PI.toFloat()
        while (r > PI.toFloat()) r -= 2f * PI.toFloat()
        return r
    }
}
