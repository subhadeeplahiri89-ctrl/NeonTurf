package com.neon.turf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

const val ARENA_W = 1000f
const val ARENA_H = 1520f
const val GRID_COLS = 18
const val GRID_ROWS = 26
const val TOTAL_CELLS = GRID_COLS * GRID_ROWS
const val ROUND_DURATION_SEC = 60f
const val COUNTDOWN_SEC = 2.4f
const val MAX_UPGRADE_LEVEL = 5

const val TURBO_PACK_COST = 60
const val FREEZE_PACK_COST = 90
const val MAX_CONSUMABLE_STOCK = 10
const val MAX_CONSUMABLE_PER_MATCH = 2
const val CONSUMABLE_COOLDOWN_SEC = 5f

enum class GameScreen { WELCOME, MENU, GARAGE, LOBBY, PLAYING, GAME_OVER }
enum class PlayMode { SOLO, LOCAL, ONLINE }
enum class GarageTab { DESIGN, COLOR, STICKER, UPGRADE }

enum class Difficulty(
    val label: String,
    val coinMult: Float,
    val botSpeedFactor: Float,
    val botSmartness: Float
) {
    ROOKIE("ROOKIE 1x", 1.0f, 0.88f, 0.45f),
    PRO("PRO 1.5x", 1.5f, 1.00f, 0.72f),
    TURBO("TURBO 2x", 2.0f, 1.12f, 0.95f);

    companion object {
        fun fromOrdinal(ord: Int): Difficulty = entries.getOrElse(ord) { PRO }
    }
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

enum class CarSticker(val id: String, val title: String, val tag: String, val cost: Int) {
    NONE("NONE", "Clean Coat", "No hood decal", 0),
    FLAME("FLAME", "Twin Flame", "Hot orange blaze", 80),
    BOLT("BOLT", "Volt Surge", "Electric yellow bolt", 120),
    STAR("STAR", "Pulse Star", "Glowing emblem star", 150),
    CHECKER("CHECKER", "Finish Band", "Checkered race band", 180),
    SHARK("SHARK", "Fangs", "Sharp side jawlines", 220),
    TARGET("TARGET", "Lock-On", "Precision roof ring", 260),
    CROWN("CROWN", "Champion", "Gold hood crest", 350);

    companion object {
        fun fromId(id: String?): CarSticker = entries.firstOrNull { it.id == id } ?: NONE
    }
}

enum class UpgradeStat(val title: String, val desc: String) {
    ENGINE("TURBO ENGINE", "Higher top speed & boost peak"),
    WIDTH("PAINT ROLLER", "Wider neon tile coverage"),
    NITRO("NITRO & BLAST", "Longer boosts & larger bombs"),
    MAGNET("POWER MAGNET", "Pulls nearby pickups closer")
}

enum class PowerUpType(val label: String, val color: Color, val accent: Color) {
    PAINT_BOMB("BOOM!", Color(0xFFFF1E8E), Color(0xFFFF9ED1)),
    NITRO_BOOST("NITRO!", Color(0xFFFFD000), Color(0xFFFFF394)),
    EMP_FREEZE("FREEZE!", Color(0xFF00E5FF), Color(0xFFB3FAFF)),
    MEGA_PAINT("MEGA!", Color(0xFF00F59B), Color(0xFFB3FFE1));

    companion object {
        fun fromOrdinal(ord: Int): PowerUpType = entries.getOrElse(ord) { PAINT_BOMB }
    }
}

data class PlayerProgress(
    val onboarded: Boolean = false,
    val nickname: String = "RACER",
    val emailNote: String = "",
    val coins: Int = 180,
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
    val turboStock: Int = 1,
    val freezeStock: Int = 1
) {
    fun levelOf(stat: UpgradeStat): Int = when (stat) {
        UpgradeStat.ENGINE -> upgradeEngine
        UpgradeStat.WIDTH -> upgradeWidth
        UpgradeStat.NITRO -> upgradeNitro
        UpgradeStat.MAGNET -> upgradeMagnet
    }

    fun canAffordAnything(): Boolean {
        val minUp = UpgradeStat.entries
            .map { levelOf(it) }
            .filter { it < MAX_UPGRADE_LEVEL }
            .minOfOrNull { upgradeCost(it) } ?: Int.MAX_VALUE
        val minCar = CarDesign.entries.filter { it.id !in unlockedDesigns }.minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val minCol = CarColor.entries.filter { it.id !in unlockedColors }.minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val minStk = CarSticker.entries.filter { it.id !in unlockedStickers }.minOfOrNull { it.cost } ?: Int.MAX_VALUE
        val minBoost = if (turboStock < MAX_CONSUMABLE_STOCK) TURBO_PACK_COST else Int.MAX_VALUE
        return coins >= min(min(minUp, minBoost), min(minCar, min(minCol, minStk)))
    }
}

fun upgradeCost(currentLevel: Int): Int = when (currentLevel) {
    1 -> 100
    2 -> 220
    3 -> 400
    4 -> 650
    else -> Int.MAX_VALUE
}

fun sanitizeName(raw: String): String {
    val cleaned = raw
        .replace("|", "")
        .replace(";", "")
        .replace(",", "")
        .replace("\n", "")
        .replace("\r", "")
        .trim()
        .take(12)
    return if (cleaned.length >= 2) cleaned.uppercase() else "RACER"
}

data class LobbyPlayer(
    val slot: Int,
    val endpointId: String,
    val name: String,
    val design: CarDesign,
    val color: CarColor,
    val sticker: CarSticker,
    val engineLv: Int,
    val widthLv: Int,
    val nitroLv: Int,
    val magnetLv: Int,
    val isHost: Boolean,
    val avatarBytes: ByteArray? = null
)

data class RankedPlayer(
    val slot: Int,
    val label: String,
    val color: CarColor,
    val design: CarDesign,
    val percent: Int,
    val isHuman: Boolean,
    val isRemoteHuman: Boolean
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
    val difficultyLabel: String
)

class Vehicle(
    val id: Int,
    val name: String,
    val isHuman: Boolean,
    val isRemoteHuman: Boolean,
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

class RemoteInput(
    var dx: Float = 0f,
    var dy: Float = 0f,
    var active: Boolean = false
)

class SaveManager(context: Context) {
    private val prefs = context.getSharedPreferences("neon_turf_v3_prefs", Context.MODE_PRIVATE)

    fun load(): PlayerProgress {
        val designs = prefs.getStringSet("unlocked_designs", null)
            ?.toHashSet()?.apply { add(CarDesign.APEX_GT.id) } ?: setOf(CarDesign.APEX_GT.id)
        val colors = prefs.getStringSet("unlocked_colors", null)
            ?.toHashSet()?.apply { add(CarColor.CYAN.id) } ?: setOf(CarColor.CYAN.id)
        val stickers = prefs.getStringSet("unlocked_stickers", null)
            ?.toHashSet()?.apply { add(CarSticker.NONE.id) } ?: setOf(CarSticker.NONE.id)

        return PlayerProgress(
            onboarded = prefs.getBoolean("onboarded", false),
            nickname = sanitizeName(prefs.getString("nickname", "RACER") ?: "RACER"),
            emailNote = prefs.getString("email_note", "") ?: "",
            coins = prefs.getInt("coins", 180),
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
            upgradeMagnet = prefs.getInt("up_magnet", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            turboStock = prefs.getInt("turbo_stock", 1).coerceIn(0, MAX_CONSUMABLE_STOCK),
            freezeStock = prefs.getInt("freeze_stock", 1).coerceIn(0, MAX_CONSUMABLE_STOCK)
        )
    }

    fun save(p: PlayerProgress) {
        prefs.edit()
            .putBoolean("onboarded", p.onboarded)
            .putString("nickname", sanitizeName(p.nickname))
            .putString("email_note", p.emailNote.trim())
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
            .putInt("turbo_stock", p.turboStock)
            .putInt("freeze_stock", p.freezeStock)
            .apply()
    }
}

object AvatarStorage {
    private const val FILE_NAME = "player_avatar.jpg"

    fun saveFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val rotation = readRotation(context, uri)
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return false

            val rotated = if (rotation != 0f) {
                val matrix = Matrix().apply { postRotate(rotation) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            } else {
                decoded
            }

            val size = min(rotated.width, rotated.height)
            val sx = (rotated.width - size) / 2
            val sy = (rotated.height - size) / 2
            val square = Bitmap.createBitmap(rotated, sx, sy, size, size)
            val finalBmp = Bitmap.createScaledBitmap(square, 256, 256, true)

            val file = File(context.filesDir, FILE_NAME)
            FileOutputStream(file).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun loadBitmap(context: Context): Bitmap? {
        return try {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (_: Throwable) {
            null
        }
    }

    fun loadThumbBytes(context: Context): ByteArray? {
        return try {
            val bmp = loadBitmap(context) ?: return null
            val tiny = Bitmap.createScaledBitmap(bmp, 64, 64, true)
            val out = ByteArrayOutputStream()
            tiny.compress(Bitmap.CompressFormat.JPEG, 55, out)
            val bytes = out.toByteArray()
            if (bytes.size <= 14_000) bytes else null
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeBytes(bytes: ByteArray?): Bitmap? {
        if (bytes == null || bytes.isEmpty()) return null
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readRotation(context: Context, uri: Uri): Float {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Throwable) {
            0f
        }
    }
}
