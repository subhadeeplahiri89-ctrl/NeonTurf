package com.neon.turf

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.HashSet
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

enum class GameScreen { MENU, GARAGE, PLAYING, GAME_OVER }
enum class GarageTab { DESIGN, COLOR, UPGRADE }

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
    val coins: Int = 120,
    val wins: Int = 0,
    val matches: Int = 0,
    val streak: Int = 0,
    val bestTurf: Int = 0,
    val soundEnabled: Boolean = true,
    val selectedDesign: CarDesign = CarDesign.APEX_GT,
    val selectedColor: CarColor = CarColor.CYAN,
    val unlockedDesigns: Set<String> = setOf(CarDesign.APEX_GT.id),
    val unlockedColors: Set<String> = setOf(CarColor.CYAN.id),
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
        return coins >= min(nextUpgradeCost, min(nextCarCost, nextColorCost))
    }
}

private fun upgradeCost(currentLevel: Int): Int = when (currentLevel) {
    1 -> 100
    2 -> 220
    3 -> 400
    4 -> 650
    else -> Int.MAX_VALUE
}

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

data class RankedPlayer(
    val label: String,
    val color: CarColor,
    val design: CarDesign,
    val percent: Int,
    val isHuman: Boolean
)

class Vehicle(
    val id: Int,
    val name: String,
    val isHuman: Boolean,
    var design: CarDesign,
    var color: CarColor,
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
// PERSISTENT SAVE MANAGER
// ------------------------------------------------------------

class SaveManager(context: Context) {
    private val prefs = context.getSharedPreferences("neon_turf_v2_prefs", Context.MODE_PRIVATE)

    fun load(): PlayerProgress {
        val designs = prefs.getStringSet("unlocked_designs", null)
            ?.toHashSet()?.apply { add(CarDesign.APEX_GT.id) }
            ?: setOf(CarDesign.APEX_GT.id)
        val colors = prefs.getStringSet("unlocked_colors", null)
            ?.toHashSet()?.apply { add(CarColor.CYAN.id) }
            ?: setOf(CarColor.CYAN.id)

        return PlayerProgress(
            coins = prefs.getInt("coins", 120),
            wins = prefs.getInt("wins", 0),
            matches = prefs.getInt("matches", 0),
            streak = prefs.getInt("streak", 0),
            bestTurf = prefs.getInt("best_turf", 0),
            soundEnabled = prefs.getBoolean("sound_enabled", true),
            selectedDesign = CarDesign.fromId(prefs.getString("selected_design", CarDesign.APEX_GT.id)),
            selectedColor = CarColor.fromId(prefs.getString("selected_color", CarColor.CYAN.id)),
            unlockedDesigns = designs,
            unlockedColors = colors,
            upgradeEngine = prefs.getInt("up_engine", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeWidth = prefs.getInt("up_width", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeNitro = prefs.getInt("up_nitro", 1).coerceIn(1, MAX_UPGRADE_LEVEL),
            upgradeMagnet = prefs.getInt("up_magnet", 1).coerceIn(1, MAX_UPGRADE_LEVEL)
        )
    }

    fun save(p: PlayerProgress) {
        prefs.edit()
            .putInt("coins", p.coins)
            .putInt("wins", p.wins)
            .putInt("matches", p.matches)
            .putInt("streak", p.streak)
            .putInt("best_turf", p.bestTurf)
            .putBoolean("sound_enabled", p.soundEnabled)
            .putString("selected_design", p.selectedDesign.id)
            .putString("selected_color", p.selectedColor.id)
            .putStringSet("unlocked_designs", HashSet(p.unlockedDesigns))
            .putStringSet("unlocked_colors", HashSet(p.unlockedColors))
            .putInt("up_engine", p.upgradeEngine)
            .putInt("up_width", p.upgradeWidth)
            .putInt("up_nitro", p.upgradeNitro)
            .putInt("up_magnet", p.upgradeMagnet)
            .apply()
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
            // Audio unavailable or interrupted; fail silently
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
// SIMULATION ENGINE (SHARED FOR LIVE MENU DEMO & GAMEPLAY)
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
        diff: Difficulty
    ) {
        isDemo = demo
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

        // Choose distinct colors so bots NEVER clash with player's car color
        val botColorPool = CarColor.entries.filter { it != progress.selectedColor }
        val botDesigns = listOf(CarDesign.DRIFT_X, CarDesign.HYPER_V, CarDesign.CYBER_RX)
        val botNames = listOf("VEX", "NOVA", "BLITZ")

        vehicles.add(
            Vehicle(
                id = 0,
                name = "YOU",
                isHuman = !demo,
                design = progress.selectedDesign,
                color = progress.selectedColor,
                x = 180f,
                y = 1260f,
                angle = -PI.toFloat() / 2f
            )
        )
        vehicles.add(
            Vehicle(
                id = 1,
                name = botNames[0],
                isHuman = false,
                design = botDesigns[0],
                color = botColorPool[0],
                x = 820f,
                y = 260f,
                angle = PI.toFloat() / 2f
            )
        )
        vehicles.add(
            Vehicle(
                id = 2,
                name = botNames[1],
                isHuman = false,
                design = botDesigns[1],
                color = botColorPool[1],
                x = 180f,
                y = 260f,
                angle = 0.2f
            )
        )
        vehicles.add(
            Vehicle(
                id = 3,
                name = botNames[2],
                isHuman = false,
                design = botDesigns[2],
                color = botColorPool[2],
                x = 820f,
                y = 1260f,
                angle = PI.toFloat() + 0.2f
            )
        )

        // Initial glowing corner splash pads so arena immediately pops
        vehicles.forEach { v ->
            paintArea(v.x, v.y, 92f, v.id, emitSparks = false)
        }

        // Start with 2 power-ups near center for instant early action
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.42f, PowerUpType.PAINT_BOMB))
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.62f, PowerUpType.NITRO_BOOST))
        recalcScores()
    }

    /**
     * Advances simulation. Returns true when gameplay match reaches 0s.
     */
    fun step(
        dt: Float,
        joystickActive: Boolean,
        joystickVec: Offset,
        onEvent: (PowerUpType?, Boolean, String?) -> Unit
    ): Boolean {
        simTime += dt
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 42f)

        // Update visual effects even during countdown
        updateParticles(dt)
        updateShockwaves(dt)
        updatePopups(dt)

        // Live demo loops cleanly
        if (isDemo) {
            demoElapsed += dt
            if (demoElapsed > 34f) {
                demoElapsed = 0f
                grid.fill(-1)
                vehicles.forEach { v -> paintArea(v.x, v.y, 88f, v.id, emitSparks = false) }
            }
        }

        // Pre-match 3-2-1-GO spotlight countdown
        if (!isDemo && countdownRemaining > 0f) {
            val prevCeil = ceil(countdownRemaining).toInt()
            countdownRemaining = max(0f, countdownRemaining - dt)
            val nowCeil = ceil(countdownRemaining).toInt()
            if (nowCeil != prevCeil && nowCeil in 1..2 && nowCeil < lastBeepSecond) {
                lastBeepSecond = nowCeil
                onEvent(null, false, "BEEP")
            }
            if (countdownRemaining == 0f) {
                shockwaves.add(Shockwave(vehicles[0].x, vehicles[0].y, vehicles[0].color.bright, 24f, 220f, 1f, 14f))
                onEvent(null, false, "GO")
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

            val baseSpeed = if (v.isHuman) {
                295f + (playerEngineLv - 1) * 32f
            } else {
                275f * difficulty.botSpeedFactor
            }
            val currentSpeed = if (v.boostTimer > 0f) baseSpeed * 1.54f else baseSpeed

            if (v.isHuman) {
                if (joystickActive && joystickVec.getDistance() > 0.08f) {
                    val targetAngle = atan2(joystickVec.y, joystickVec.x)
                    val diff = wrapAngle(targetAngle - v.angle)
                    val turn = diff.coerceIn(-10.5f * dt, 10.5f * dt)
                    v.angle = wrapAngle(v.angle + turn)
                    v.steerVisual = (diff * 1.6f).coerceIn(-0.45f, 0.45f)
                    v.x = (v.x + cos(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_W - pad)
                    v.y = (v.y + sin(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_H - pad)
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

            // Paint neon trail under vehicle
            val baseRadius = if (v.isHuman) {
                34f + (playerWidthLv - 1) * 14f
            } else {
                38f
            }
            val radius = if (v.megaTimer > 0f) baseRadius + 46f else baseRadius
            paintArea(v.x, v.y, radius, v.id, emitSparks = true)

            // Player Power-Up Magnet Pull
            if (v.isHuman && playerMagnetLv > 1) {
                val pullRange = 90f + (playerMagnetLv - 1) * 62f
                for (p in powerUps) {
                    val dx = v.x - p.x
                    val dy = v.y - p.y
                    val dist = hypot(dx, dy)
                    if (dist < pullRange && dist > 1f) {
                        val pullSpeed = 240f + playerMagnetLv * 65f
                        p.x += (dx / dist) * pullSpeed * dt
                        p.y += (dy / dist) * pullSpeed * dt
                        p.pulledByPlayer = true
                    }
                }
            }

            // Check Power-Up Collisions
            val pIter = powerUps.iterator()
            while (pIter.hasNext()) {
                val p = pIter.next()
                val grabDist = if (v.isHuman) 68f else 58f
                if (hypot(p.x - v.x, p.y - v.y) < grabDist) {
                    pIter.remove()
                    triggerPowerUp(v, p, onEvent)
                }
            }
        }

        recalcScores()
        return false
    }

    private fun updateBotSteering(v: Vehicle, dt: Float, currentSpeed: Float) {
        v.retargetTimer -= dt
        val nearestPowerUp = powerUps.minByOrNull { hypot(it.x - v.x, it.y - v.y) }
        val seekDist = 260f + difficulty.botSmartness * 360f
        if (nearestPowerUp != null && hypot(nearestPowerUp.x - v.x, nearestPowerUp.y - v.y) < seekDist) {
            v.targetX = nearestPowerUp.x
            v.targetY = nearestPowerUp.y
        } else if (v.retargetTimer <= 0f || hypot(v.targetX - v.x, v.targetY - v.y) < 90f) {
            // Smart bots sample several cells and favor unpainted or rival turf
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

    private fun triggerPowerUp(v: Vehicle, p: PowerUp, onEvent: (PowerUpType?, Boolean, String?) -> Unit) {
        val nitroMult = if (v.isHuman) 1f + (playerNitroLv - 1) * 0.22f else 1f
        when (p.type) {
            PowerUpType.PAINT_BOMB -> {
                val blastRadius = if (v.isHuman) 165f + (playerNitroLv - 1) * 28f else 150f
                paintArea(v.x, v.y, blastRadius, v.id, emitSparks = false)
                shockwaves.add(Shockwave(v.x, v.y, v.color.bright, 22f, blastRadius * 1.25f, 1f, 20f))
                shockwaves.add(Shockwave(v.x, v.y, Color.White, 12f, blastRadius * 0.85f, 0.95f, 10f))
                spawnParticles(v.x, v.y, v.color.primary, 24, 380f)
                spawnParticles(v.x, v.y, v.color.bright, 14, 260f)
                if (!isDemo) {
                    screenShake = max(screenShake, if (v.isHuman) 16f else 8f)
                    popups.add(FloatingText(v.x, v.y - 50f, "BOOM!", v.color.bright))
                }
            }
            PowerUpType.NITRO_BOOST -> {
                v.boostTimer = 4.0f * nitroMult
                shockwaves.add(Shockwave(v.x, v.y, Color(0xFFFFD000), 18f, 115f, 0.95f, 10f))
                spawnParticles(v.x, v.y, Color(0xFFFFD000), 16, 260f)
                if (v.isHuman) popups.add(FloatingText(v.x, v.y - 50f, "NITRO!", Color(0xFFFFF08A)))
            }
            PowerUpType.EMP_FREEZE -> {
                for (other in vehicles) {
                    if (other.id != v.id) {
                        other.freezeTimer = if (v.isHuman) 3.2f else 2.0f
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
            PowerUpType.MEGA_PAINT -> {
                v.megaTimer = 4.8f * nitroMult
                shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00F59B), 18f, 130f, 0.95f, 12f))
                spawnParticles(v.x, v.y, v.color.bright, 16, 240f)
                if (v.isHuman) popups.add(FloatingText(v.x, v.y - 50f, "MEGA PAINT!", Color(0xFFB3FFE1)))
            }
        }
        onEvent(p.type, v.isHuman, null)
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
                    }
                }
            }
        }
        if (emitSparks && stolen > 0 && particles.size < 160 && Random.nextFloat() < 0.36f) {
            spawnParticles(x, y, vehicles[owner].color.bright, 2, 160f)
        }
    }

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
            if (p.life <= 0f) {
                it.remove()
            } else {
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

    fun percentOf(id: Int): Int = ((scores[id].toFloat() / TOTAL_CELLS) * 100f).roundToInt()

    fun buildMatchResult(prevStreak: Int): MatchResult {
        val ranked = vehicles
            .map { v ->
                RankedPlayer(
                    label = if (v.isHuman) "YOU" else v.name,
                    color = v.color,
                    design = v.design,
                    percent = percentOf(v.id),
                    isHuman = v.isHuman
                )
            }
            .sortedByDescending { it.percent }

        val playerRank = ranked.indexOfFirst { it.isHuman } + 1
        val playerTurf = ranked.first { it.isHuman }.percent
        val rankBonus = when (playerRank) {
            1 -> 120
            2 -> 75
            3 -> 45
            else -> 25
        }
        val turfBonus = playerTurf * 2
        val streakBonus = if (playerRank == 1) min(100, (prevStreak + 1) * 20) else 0
        val total = ((rankBonus + turfBonus + streakBonus) * difficulty.coinMult).roundToInt()

        return MatchResult(
            rankings = ranked,
            playerRank = playerRank,
            playerTurfPercent = playerTurf,
            rankBonus = rankBonus,
            turfBonus = turfBonus,
            streakBonus = streakBonus,
            difficultyMult = difficulty.coinMult,
            totalCoinsEarned = total,
            difficultyLabel = difficulty.label
        )
    }

    private fun wrapAngle(a: Float): Float {
        var r = a
        while (r < -PI.toFloat()) r += 2f * PI.toFloat()
        while (r > PI.toFloat()) r -= 2f * PI.toFloat()
        return r
    }
}

// ------------------------------------------------------------
// ACTIVITY ENTRY POINT
// ------------------------------------------------------------

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color(0xFF060811)
            ) {
                NeonTurfApp()
            }
        }
    }
}

// ------------------------------------------------------------
// ROOT APP CONTROLLER
// ------------------------------------------------------------

@Composable
fun NeonTurfApp() {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val saveManager = remember { SaveManager(context) }
    val audio = remember { SynthAudio() }
    val arena = remember { ArenaSimulation() }

    var progress by remember { mutableStateOf(saveManager.load()) }
    var screen by remember { mutableStateOf(GameScreen.MENU) }
    var difficulty by remember { mutableStateOf(Difficulty.PRO) }
    var lastResult by remember { mutableStateOf<MatchResult?>(null) }

    LaunchedEffect(progress.soundEnabled) {
        audio.enabled = progress.soundEnabled
    }

    LaunchedEffect(Unit) {
        arena.reset(demo = true, progress = progress, diff = difficulty)
    }

    DisposableEffect(Unit) {
        onDispose { audio.release() }
    }

    fun updateProgress(next: PlayerProgress) {
        progress = next
        saveManager.save(next)
    }

    fun startRace() {
        audio.playClick()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        arena.reset(demo = false, progress = progress, diff = difficulty)
        screen = GameScreen.PLAYING
    }

    fun goHome() {
        audio.playClick()
        arena.reset(demo = true, progress = progress, diff = difficulty)
        screen = GameScreen.MENU
    }

    when (screen) {
        GameScreen.MENU -> {
            HomeScreen(
                arena = arena,
                progress = progress,
                difficulty = difficulty,
                onSelectDifficulty = {
                    audio.playClick()
                    difficulty = it
                },
                onToggleSound = {
                    val toggled = progress.copy(soundEnabled = !progress.soundEnabled)
                    updateProgress(toggled)
                    if (toggled.soundEnabled) audio.playClick()
                },
                onRace = { startRace() },
                onOpenGarage = {
                    audio.playClick()
                    screen = GameScreen.GARAGE
                }
            )
        }

        GameScreen.GARAGE -> {
            GarageScreen(
                progress = progress,
                audio = audio,
                onUpdateProgress = { updateProgress(it) },
                onBack = { goHome() },
                onRace = { startRace() }
            )
        }

        GameScreen.PLAYING -> {
            GamePlayScreen(
                arena = arena,
                progress = progress,
                audio = audio,
                onExit = { goHome() },
                onMatchComplete = { result ->
                    val won = result.playerRank == 1
                    val updated = progress.copy(
                        coins = progress.coins + result.totalCoinsEarned,
                        matches = progress.matches + 1,
                        wins = if (won) progress.wins + 1 else progress.wins,
                        streak = if (won) progress.streak + 1 else 0,
                        bestTurf = max(progress.bestTurf, result.playerTurfPercent)
                    )
                    updateProgress(updated)
                    lastResult = result
                    if (won) audio.playWin() else audio.playFinish()
                    screen = GameScreen.GAME_OVER
                }
            )
        }

        GameScreen.GAME_OVER -> {
            GameOverScreen(
                arena = arena,
                result = lastResult,
                progress = progress,
                onPlayAgain = { startRace() },
                onGarage = {
                    audio.playClick()
                    screen = GameScreen.GARAGE
                },
                onHome = { goHome() }
            )
        }
    }
}

// ------------------------------------------------------------
// HOME SCREEN (LIVE ANIMATED DEMO BACKGROUND + SHOWROOM)
// ------------------------------------------------------------

@Composable
private fun HomeScreen(
    arena: ArenaSimulation,
    progress: PlayerProgress,
    difficulty: Difficulty,
    onSelectDifficulty: (Difficulty) -> Unit,
    onToggleSound: () -> Unit,
    onRace: () -> Unit,
    onOpenGarage: () -> Unit
) {
    val textMeasurer = rememberTextMeasurer()
    val textCache = remember { HashMap<String, TextLayoutResult>() }
    var frameTick by remember { mutableIntStateOf(0) }
    var showroomTime by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) 0.016f
                else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                lastNanos = now
                showroomTime += dt
                arena.step(dt, joystickActive = false, joystickVec = Offset.Zero) { _, _, _ -> }
                frameTick++
            }
        }
    }

    val accent = progress.selectedColor.primary
    val canAfford = progress.canAffordAnything()

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF060811))) {
        // 1. Live animated AI demo battle running behind menu
        Canvas(modifier = Modifier.fillMaxSize()) {
            val tick = frameTick
            if (tick >= 0) {
                drawArenaFull(
                    arena = arena,
                    textMeasurer = textMeasurer,
                    textCache = textCache,
                    showPlayerMarkers = false,
                    joystickActive = false,
                    joystickVec = Offset.Zero,
                    dimFactor = 0.56f
                )
            }
            // Moody radial cyberpunk vignette so UI pops cleanly
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xD8050712),
                        Color(0x9E070A18),
                        Color(0xE8050712)
                    )
                )
            )
        }

        // 2. Floating UI Overlay
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 38.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Resource Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC0E1324))
                        .border(1.5.dp, Color(0xFFFFD000).copy(alpha = 0.65f), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFFD000))
                            .border(2.dp, Color(0xFFFFF394), CircleShape)
                    )
                    Text(
                        text = "${progress.coins}",
                        color = Color(0xFFFFF08A),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (progress.streak > 0) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xCC1E1028))
                                .border(1.dp, Color(0xFFFF1E8E), RoundedCornerShape(50))
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "WIN x${progress.streak}",
                                color = Color(0xFFFF8BC6),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC0E1324))
                            .border(1.dp, Color(0xFF394466), RoundedCornerShape(50))
                            .clickable { onToggleSound() }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (progress.soundEnabled) "SFX ON" else "MUTED",
                            color = if (progress.soundEnabled) Color(0xFF8CFFFF) else Color(0xFF8B95B5),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Glowing Title Block
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "NEON TURF",
                    fontSize = 52.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp,
                    color = accent.copy(alpha = 0.35f),
                    modifier = Modifier.offset(x = 3.dp, y = 3.dp)
                )
                Text(
                    text = "NEON TURF",
                    fontSize = 52.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp,
                    color = Color.White
                )
            }
            Text(
                text = "PAINT • DRIFT • DOMINATE",
                fontSize = 13.sp,
                letterSpacing = 4.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFF4DA6)
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Featured Customized Car Showroom Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xCC0B1022), Color(0xE0070A16))
                        )
                    )
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(
                            listOf(accent.copy(alpha = 0.85f), Color(0xFFFF1E8E).copy(alpha = 0.6f))
                        ),
                        shape = RoundedCornerShape(24.dp)
                    )
                    .clickable { onOpenGarage() }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f - 10f
                    val pulse = 1f + sin(showroomTime * 3f) * 0.06f

                    // Showroom floor spotlight rings
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.28f), Color.Transparent),
                            center = Offset(cx, cy),
                            radius = 165f * pulse
                        ),
                        radius = 165f * pulse,
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = accent.copy(alpha = 0.35f),
                        radius = 112f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), showroomTime * 28f))
                    )

                    // Subtle drift streak behind showroom car
                    val driftAngle = -PI.toFloat() / 6f + sin(showroomTime * 1.4f) * 0.14f
                    drawCarShowcase(
                        cx = cx,
                        cy = cy,
                        angle = driftAngle,
                        carScale = 1.85f,
                        design = progress.selectedDesign,
                        color = progress.selectedColor,
                        time = showroomTime
                    )
                }

                // Bottom info strip inside card
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0x99060812))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = progress.selectedDesign.title,
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "${progress.selectedColor.title}  •  Best ${progress.bestTurf}%",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "TAP TO CUSTOMIZE ›",
                        color = Color(0xFFB8C4E0),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Difficulty Selector Pills
            Text(
                text = "SELECT DIFFICULTY",
                color = Color(0xFF9AA7C7),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Difficulty.entries.forEach { diff ->
                    val active = diff == difficulty
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active) accent.copy(alpha = 0.2f) else Color(0xB80E1324))
                            .border(
                                width = if (active) 2.dp else 1.dp,
                                color = if (active) accent else Color(0xFF28314E),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectDifficulty(diff) }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = diff.label,
                            color = if (active) Color.White else Color(0xFF8D99B8),
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Primary Action: RACE NOW
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(progress.selectedColor.primary, progress.selectedColor.bright)
                        )
                    )
                    .clickable { onRace() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "RACE NOW  (60s)",
                    color = Color(0xFF040710),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.5.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Secondary Action: GARAGE & UPGRADES
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xD8131A30))
                    .border(1.5.dp, Color(0xFFFF1E8E).copy(alpha = 0.8f), RoundedCornerShape(18.dp))
                    .clickable { onOpenGarage() },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "GARAGE & UPGRADES",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    if (canAfford) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFFFD000))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "READY",
                                color = Color(0xFF090B12),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Mini Stats Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                MiniStat("WINS", "${progress.wins}", Color(0xFF00F59B))
                MiniStat("RACES", "${progress.matches}", Color(0xFF8CFFFF))
                MiniStat("BEST TURF", "${progress.bestTurf}%", Color(0xFFFFD000))
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, color = color, fontWeight = FontWeight.Black, fontSize = 18.sp)
        Text(text = label, color = Color(0xFF8491B3), fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.sp)
    }
}

// ------------------------------------------------------------
// GARAGE SCREEN (DESIGNS, COLORS, UPGRADES)
// ------------------------------------------------------------

@Composable
private fun GarageScreen(
    progress: PlayerProgress,
    audio: SynthAudio,
    onUpdateProgress: (PlayerProgress) -> Unit,
    onBack: () -> Unit,
    onRace: () -> Unit
) {
    var tab by remember { mutableStateOf(GarageTab.DESIGN) }
    var time by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                last = now
                time += dt
            }
        }
    }

    val accent = progress.selectedColor.primary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060811))
            .padding(top = 36.dp)
    ) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF13192E))
                    .border(1.dp, Color(0xFF2D3859), RoundedCornerShape(12.dp))
                    .clickable { onBack() }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text("‹ BACK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }

            Text(
                text = "GARAGE",
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 20.sp,
                letterSpacing = 2.sp
            )

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF11162A))
                    .border(1.5.dp, Color(0xFFFFD000), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier.size(13.dp).clip(CircleShape).background(Color(0xFFFFD000))
                )
                Text(
                    text = "${progress.coins}",
                    color = Color(0xFFFFF08A),
                    fontWeight = FontWeight.Black,
                    fontSize = 14.sp
                )
            }
        }

        // Large Interactive Top-Down Showroom Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(225.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF0A0E1D))
                .border(1.5.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val gridStep = 44f
                var gx = 0f
                while (gx < size.width) {
                    drawLine(Color(0xFF141B33), Offset(gx, 0f), Offset(gx, size.height), 1f)
                    gx += gridStep
                }
                var gy = 0f
                while (gy < size.height) {
                    drawLine(Color(0xFF141B33), Offset(0f, gy), Offset(size.width, gy), 1f)
                    gy += gridStep
                }

                val cx = size.width / 2f
                val cy = size.height / 2f - 4f

                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.3f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = 210f
                    ),
                    radius = 210f,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = accent.copy(alpha = 0.45f),
                    radius = 128f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 12f), time * 35f))
                )

                val angle = -0.32f + sin(time * 1.1f) * 0.2f
                drawCarShowcase(
                    cx = cx,
                    cy = cy,
                    angle = angle,
                    carScale = 2.25f,
                    design = progress.selectedDesign,
                    color = progress.selectedColor,
                    time = time
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(14.dp)
            ) {
                Text(
                    text = progress.selectedDesign.title,
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 18.sp
                )
                Text(
                    text = "${progress.selectedColor.title}  •  ${progress.selectedDesign.tag}",
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }

        // Category Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GarageTab.entries.forEach { t ->
                val selected = t == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) accent else Color(0xFF12182D))
                        .border(1.dp, if (selected) accent else Color(0xFF283354), RoundedCornerShape(14.dp))
                        .clickable {
                            audio.playClick()
                            tab = t
                        }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = t.name,
                        color = if (selected) Color(0xFF060912) else Color(0xFFAEBAE0),
                        fontWeight = FontWeight.Black,
                        fontSize = 13.sp,
                        letterSpacing = 1.sp
                    )
                }
            }
        }

        // Tab Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (tab) {
                GarageTab.DESIGN -> {
                    CarDesign.entries.forEach { design ->
                        val unlocked = design.id in progress.unlockedDesigns
                        val equipped = design == progress.selectedDesign
                        val canBuy = progress.coins >= design.cost

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (equipped) accent.copy(alpha = 0.14f) else Color(0xFF0F1528))
                                .border(
                                    width = if (equipped) 2.dp else 1.dp,
                                    color = if (equipped) accent else Color(0xFF26304E),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable {
                                    if (unlocked) {
                                        audio.playClick()
                                        onUpdateProgress(progress.copy(selectedDesign = design))
                                    } else if (canBuy) {
                                        audio.playUpgrade()
                                        onUpdateProgress(
                                            progress.copy(
                                                coins = progress.coins - design.cost,
                                                unlockedDesigns = progress.unlockedDesigns + design.id,
                                                selectedDesign = design
                                            )
                                        )
                                    }
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .size(width = 96.dp, height = 62.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF080C18))
                            ) {
                                drawCarShowcase(
                                    cx = size.width / 2f,
                                    cy = size.height / 2f,
                                    angle = 0f,
                                    carScale = 0.92f,
                                    design = design,
                                    color = progress.selectedColor,
                                    time = time
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(design.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                                Text(design.tag, color = Color(0xFF93A1C7), fontSize = 12.sp)
                            }

                            ActionChip(
                                label = when {
                                    equipped -> "EQUIPPED"
                                    unlocked -> "EQUIP"
                                    else -> "${design.cost}"
                                },
                                bg = when {
                                    equipped -> accent
                                    unlocked -> Color(0xFF202B4A)
                                    canBuy -> Color(0xFFFFD000)
                                    else -> Color(0xFF1A2033)
                                },
                                fg = when {
                                    equipped -> Color(0xFF040710)
                                    canBuy && !unlocked -> Color(0xFF090B12)
                                    unlocked -> Color.White
                                    else -> Color(0xFF6B7799)
                                }
                            )
                        }
                    }
                }

                GarageTab.COLOR -> {
                    val rows = CarColor.entries.chunked(2)
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { c ->
                                val unlocked = c.id in progress.unlockedColors
                                val equipped = c == progress.selectedColor
                                val canBuy = progress.coins >= c.cost

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (equipped) c.primary.copy(alpha = 0.16f) else Color(0xFF0F1528))
                                        .border(
                                            width = if (equipped) 2.dp else 1.dp,
                                            color = if (equipped) c.primary else Color(0xFF26304E),
                                            shape = RoundedCornerShape(16.dp)
                                        )
                                        .clickable {
                                            if (unlocked) {
                                                audio.playClick()
                                                onUpdateProgress(progress.copy(selectedColor = c))
                                            } else if (canBuy) {
                                                audio.playUpgrade()
                                                onUpdateProgress(
                                                    progress.copy(
                                                        coins = progress.coins - c.cost,
                                                        unlockedColors = progress.unlockedColors + c.id,
                                                        selectedColor = c
                                                    )
                                                )
                                            }
                                        }
                                        .padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.radialGradient(
                                                    listOf(c.bright, c.primary, c.dark)
                                                )
                                            )
                                            .border(2.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = c.title,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    ActionChip(
                                        label = when {
                                            equipped -> "ACTIVE"
                                            unlocked -> "SELECT"
                                            else -> "${c.cost}"
                                        },
                                        bg = when {
                                            equipped -> c.primary
                                            unlocked -> Color(0xFF202B4A)
                                            canBuy -> Color(0xFFFFD000)
                                            else -> Color(0xFF1A2033)
                                        },
                                        fg = when {
                                            equipped -> Color(0xFF060912)
                                            canBuy && !unlocked -> Color(0xFF090B12)
                                            unlocked -> Color.White
                                            else -> Color(0xFF6B7799)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                GarageTab.UPGRADE -> {
                    UpgradeStat.entries.forEach { stat ->
                        val level = progress.levelOf(stat)
                        val isMax = level >= MAX_UPGRADE_LEVEL
                        val cost = upgradeCost(level)
                        val canBuy = !isMax && progress.coins >= cost

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF0F1528))
                                .border(1.dp, if (canBuy) accent.copy(alpha = 0.65f) else Color(0xFF26304E), RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(stat.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 14.sp)
                                    Text("LV $level/$MAX_UPGRADE_LEVEL", color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                                Text(stat.desc, color = Color(0xFF93A1C7), fontSize = 12.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    for (i in 1..MAX_UPGRADE_LEVEL) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (i <= level) accent else Color(0xFF1E2742))
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        when {
                                            isMax -> Color(0xFF1C293B)
                                            canBuy -> Color(0xFFFFD000)
                                            else -> Color(0xFF1A2033)
                                        }
                                    )
                                    .clickable(enabled = canBuy) {
                                        audio.playUpgrade()
                                        val next = when (stat) {
                                            UpgradeStat.ENGINE -> progress.copy(coins = progress.coins - cost, upgradeEngine = level + 1)
                                            UpgradeStat.WIDTH -> progress.copy(coins = progress.coins - cost, upgradeWidth = level + 1)
                                            UpgradeStat.NITRO -> progress.copy(coins = progress.coins - cost, upgradeNitro = level + 1)
                                            UpgradeStat.MAGNET -> progress.copy(coins = progress.coins - cost, upgradeMagnet = level + 1)
                                        }
                                        onUpdateProgress(next)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isMax) "MAX" else "UP\n$cost",
                                    color = when {
                                        isMax -> Color(0xFF00F59B)
                                        canBuy -> Color(0xFF060912)
                                        else -> Color(0xFF6B7799)
                                    },
                                    fontWeight = FontWeight.Black,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 13.sp
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Bottom Race CTA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(progress.selectedColor.primary, progress.selectedColor.bright)))
                .clickable { onRace() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "RACE WITH THIS CAR",
                color = Color(0xFF050811),
                fontWeight = FontWeight.Black,
                fontSize = 16.sp,
                letterSpacing = 1.2.sp
            )
        }
    }
}

@Composable
private fun ActionChip(label: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(text = label, color = fg, fontWeight = FontWeight.Black, fontSize = 11.sp)
    }
}

// ------------------------------------------------------------
// ACTIVE GAMEPLAY SCREEN
// ------------------------------------------------------------

@Composable
private fun GamePlayScreen(
    arena: ArenaSimulation,
    progress: PlayerProgress,
    audio: SynthAudio,
    onExit: () -> Unit,
    onMatchComplete: (MatchResult) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val textCache = remember { HashMap<String, TextLayoutResult>() }

    var frameTick by remember { mutableIntStateOf(0) }
    var timeLeftSec by remember { mutableIntStateOf(ROUND_DURATION_SEC.toInt()) }
    var countdownText by remember { mutableStateOf("3") }
    var showCountdown by remember { mutableStateOf(true) }
    var matchFinished by remember { mutableStateOf(false) }

    // Floating virtual joystick state (appears right where thumb drags)
    var joyActive by remember { mutableStateOf(false) }
    var joyBase by remember { mutableStateOf(Offset.Zero) }
    var joyOffset by remember { mutableStateOf(Offset.Zero) }
    val joyMaxRadius = 115f

    val scorePcts = remember { mutableStateListOf(0, 0, 0, 0) }
    var activeBoostFrac by remember { mutableFloatStateOf(0f) }
    var activeMegaFrac by remember { mutableFloatStateOf(0f) }
    var playerFrozen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (!matchFinished) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) 0.016f
                else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                lastNanos = now

                val normVec = if (joyActive && joyOffset.getDistance() > 4f) {
                    val d = joyOffset.getDistance()
                    Offset(joyOffset.x / d, joyOffset.y / d)
                } else Offset.Zero

                val finished = arena.step(dt, joyActive, normVec) { powerUp, byHuman, cue ->
                    when (cue) {
                        "BEEP" -> audio.playCountdown(false)
                        "GO" -> {
                            audio.playCountdown(true)
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                    when (powerUp) {
                        PowerUpType.PAINT_BOMB -> {
                            audio.playBomb()
                            if (byHuman) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        PowerUpType.NITRO_BOOST -> if (byHuman) {
                            audio.playBoost()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        PowerUpType.EMP_FREEZE -> {
                            audio.playFreeze()
                            if (byHuman) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        PowerUpType.MEGA_PAINT -> if (byHuman) {
                            audio.playMega()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        null -> {}
                    }
                }

                timeLeftSec = ceil(arena.timeRemaining).toInt()
                if (arena.countdownRemaining > 0f) {
                    showCountdown = true
                    countdownText = when {
                        arena.countdownRemaining > 1.6f -> "3"
                        arena.countdownRemaining > 0.8f -> "2"
                        else -> "1"
                    }
                } else {
                    showCountdown = false
                }

                for (i in 0..3) {
                    scorePcts[i] = arena.percentOf(i)
                }
                val pv = arena.vehicles[0]
                activeBoostFrac = (pv.boostTimer / 4f).coerceIn(0f, 1f)
                activeMegaFrac = (pv.megaTimer / 4.8f).coerceIn(0f, 1f)
                playerFrozen = pv.freezeTimer > 0f

                frameTick++

                if (finished) {
                    matchFinished = true
                    onMatchComplete(arena.buildMatchResult(progress.streak))
                }
            }
        }
    }

    val playerColor = progress.selectedColor.primary
    val urgentTime = timeLeftSec <= 12

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060811))
    ) {
        // Top Sleek HUD
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xF0080C1A))
                .padding(top = 34.dp, start = 12.dp, end = 12.dp, bottom = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Timer Pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (urgentTime) Color(0xFF470C1D) else Color(0xFF141C35))
                        .border(1.5.dp, if (urgentTime) Color(0xFFFF334B) else Color(0xFFFFD000), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "${timeLeftSec}s",
                        color = if (urgentTime) Color(0xFFFF9AA7) else Color(0xFFFFF08A),
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                }

                // Live 4-player score chips
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 0..3) {
                        val v = arena.vehicles.getOrNull(i)
                        if (v != null) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (i == 0) v.color.primary.copy(alpha = 0.25f) else Color(0xFF12182B))
                                    .border(
                                        width = if (i == 0) 1.5.dp else 1.dp,
                                        color = v.color.primary.copy(alpha = if (i == 0) 1f else 0.55f),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(v.color.primary))
                                Text(
                                    text = "${scorePcts[i]}%",
                                    color = if (i == 0) Color.White else Color(0xFFD0D8F0),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                }

                // Exit Button
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF182038))
                        .clickable { onExit() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("EXIT", color = Color(0xFFB5C2E3), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(7.dp))

            // Live 4-Color Territory Tug-of-War Bar
            val totalPainted = scorePcts.sum().coerceAtLeast(1).toFloat()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF141B30))
            ) {
                for (i in 0..3) {
                    val v = arena.vehicles.getOrNull(i)
                    val w = scorePcts[i] / totalPainted
                    if (v != null && w > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(w)
                                .fillMaxHeight()
                                .background(v.color.primary)
                        )
                    }
                }
            }
        }

        // Main Playable Arena + Touch Layer
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            joyActive = true
                            joyBase = start
                            joyOffset = Offset.Zero
                        },
                        onDragEnd = {
                            joyActive = false
                            joyOffset = Offset.Zero
                        },
                        onDragCancel = {
                            joyActive = false
                            joyOffset = Offset.Zero
                        },
                        onDrag = { change, _ ->
                            val raw = change.position - joyBase
                            val dist = raw.getDistance()
                            joyOffset = if (dist > joyMaxRadius) {
                                Offset(raw.x / dist * joyMaxRadius, raw.y / dist * joyMaxRadius)
                            } else {
                                raw
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val tick = frameTick
                if (tick >= 0) {
                    drawArenaFull(
                        arena = arena,
                        textMeasurer = textMeasurer,
                        textCache = textCache,
                        showPlayerMarkers = true,
                        joystickActive = joyActive,
                        joystickVec = if (joyOffset.getDistance() > 4f) {
                            val d = joyOffset.getDistance()
                            Offset(joyOffset.x / d, joyOffset.y / d)
                        } else Offset.Zero,
                        dimFactor = 1f
                    )

                    // Floating Neon Virtual Joystick
                    if (joyActive) {
                        drawCircle(
                            color = playerColor.copy(alpha = 0.16f),
                            radius = joyMaxRadius,
                            center = joyBase
                        )
                        drawCircle(
                            color = playerColor.copy(alpha = 0.72f),
                            radius = joyMaxRadius,
                            center = joyBase,
                            style = Stroke(width = 4f)
                        )
                        val knobPos = joyBase + joyOffset
                        drawCircle(
                            color = playerColor.copy(alpha = 0.45f),
                            radius = 50f,
                            center = knobPos
                        )
                        drawCircle(
                            color = progress.selectedColor.bright,
                            radius = 34f,
                            center = knobPos
                        )
                    } else if (arena.timeRemaining > ROUND_DURATION_SEC - 7f && !showCountdown) {
                        val ghostCenter = Offset(size.width / 2f, size.height - 155f)
                        drawCircle(
                            color = playerColor.copy(alpha = 0.12f),
                            radius = 86f,
                            center = ghostCenter
                        )
                        drawCircle(
                            color = playerColor.copy(alpha = 0.42f),
                            radius = 86f,
                            center = ghostCenter,
                            style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f))
                        )
                        drawCircle(color = playerColor.copy(alpha = 0.55f), radius = 28f, center = ghostCenter)
                    }
                }
            }

            // Active status pills floating at bottom edge
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (activeBoostFrac > 0f) {
                    StatusBarPill("NITRO", activeBoostFrac, Color(0xFFFFD000))
                }
                if (activeMegaFrac > 0f) {
                    StatusBarPill("MEGA PAINT", activeMegaFrac, Color(0xFF00F59B))
                }
                if (playerFrozen) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xDD0B2D3D))
                            .border(1.5.dp, Color(0xFF8CFFFF), RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("FROZEN!", color = Color(0xFFB3FAFF), fontWeight = FontWeight.Black, fontSize = 12.sp)
                    }
                }
            }

            // Dramatic 3-2-1 Spotlight Start Overlay
            if (showCountdown) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0x4503050C)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = countdownText,
                            color = progress.selectedColor.bright,
                            fontSize = 104.sp,
                            fontWeight = FontWeight.Black
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xCC0A1024))
                                .border(1.5.dp, playerColor, RoundedCornerShape(50))
                                .padding(horizontal = 18.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "YOUR CAR IS MARKED 'YOU' • DRAG TO STEER",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBarPill(label: String, fraction: Float, color: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xDD0B1022))
            .border(1.dp, color, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, color = color, fontWeight = FontWeight.Black, fontSize = 11.sp)
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF1F2845))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(color)
            )
        }
    }
}

// ------------------------------------------------------------
// GAME OVER & COIN PAYOUT SCREEN
// ------------------------------------------------------------

@Composable
private fun GameOverScreen(
    arena: ArenaSimulation,
    result: MatchResult?,
    progress: PlayerProgress,
    onPlayAgain: () -> Unit,
    onGarage: () -> Unit,
    onHome: () -> Unit
) {
    val textMeasurer = rememberTextMeasurer()
    val textCache = remember { HashMap<String, TextLayoutResult>() }
    val won = (result?.playerRank ?: 4) == 1
    val accent = if (won) Color(0xFFFFD000) else Color(0xFFFF1E8E)

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF060811))) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawArenaFull(
                arena = arena,
                textMeasurer = textMeasurer,
                textCache = textCache,
                showPlayerMarkers = false,
                joystickActive = false,
                joystickVec = Offset.Zero,
                dimFactor = 0.42f
            )
            drawRect(Color(0xC204060E))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = when (result?.playerRank) {
                    1 -> "VICTORY!"
                    2 -> "2ND PLACE"
                    3 -> "3RD PLACE"
                    else -> "MATCH OVER"
                },
                color = accent,
                fontSize = 44.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp
            )
            if (result != null) {
                Text(
                    text = "${result.difficultyLabel}  •  ${result.playerTurfPercent}% TURF PAINTED",
                    color = Color(0xFFD0DBF5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Rankings Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xE00C1226))
                    .border(1.5.dp, Color(0xFF283459), RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                result?.rankings?.forEachIndexed { idx, rp ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (rp.isHuman) rp.color.primary.copy(alpha = 0.2f) else Color(0xFF131A30))
                            .border(
                                width = if (rp.isHuman) 1.5.dp else 1.dp,
                                color = if (rp.isHuman) rp.color.primary else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "#${idx + 1}",
                                color = if (idx == 0) Color(0xFFFFD000) else Color(0xFF8D99BD),
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp
                            )
                            Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(rp.color.primary))
                            Text(
                                text = if (rp.isHuman) "YOU (${rp.design.title})" else rp.label,
                                color = if (rp.isHuman) Color.White else rp.color.bright,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${rp.percent}%",
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 15.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Reward Breakdown Card
            if (result != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xE0141428))
                        .border(1.5.dp, Color(0xFFFFD000).copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "REWARD PAYOUT",
                        color = Color(0xFFFFD000),
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp,
                        letterSpacing = 1.5.sp
                    )
                    PayoutRow("Placement Bonus", "+${result.rankBonus}")
                    PayoutRow("Turf Painted (${result.playerTurfPercent}%)", "+${result.turfBonus}")
                    if (result.streakBonus > 0) {
                        PayoutRow("Win Streak Bonus", "+${result.streakBonus}")
                    }
                    PayoutRow("Difficulty Multiplier", "x${result.difficultyMult}")
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2E3354)))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("TOTAL EARNED", color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                        Text("+${result.totalCoinsEarned} COINS", color = Color(0xFFFFF08A), fontWeight = FontWeight.Black, fontSize = 20.sp)
                    }
                    Text(
                        text = "Wallet Balance: ${progress.coins} Coins",
                        color = Color(0xFF9EB0D6),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Buttons
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(progress.selectedColor.primary, progress.selectedColor.bright)))
                    .clickable { onPlayAgain() },
                contentAlignment = Alignment.Center
            ) {
                Text("PLAY AGAIN", color = Color(0xFF040710), fontWeight = FontWeight.Black, fontSize = 17.sp)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF1A1432))
                        .border(1.5.dp, Color(0xFFFFD000), RoundedCornerShape(14.dp))
                        .clickable { onGarage() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("UPGRADE CAR", color = Color(0xFFFFF08A), fontWeight = FontWeight.Black, fontSize = 13.sp)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141B30))
                        .border(1.dp, Color(0xFF334066), RoundedCornerShape(14.dp))
                        .clickable { onHome() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("HOME", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun PayoutRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFFB5C2E3), fontSize = 13.sp)
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

// ------------------------------------------------------------
// HIGH-DETAIL CANVAS RENDERERS
// ------------------------------------------------------------

private fun DrawScope.drawArenaFull(
    arena: ArenaSimulation,
    textMeasurer: TextMeasurer,
    textCache: HashMap<String, TextLayoutResult>,
    showPlayerMarkers: Boolean,
    joystickActive: Boolean,
    joystickVec: Offset,
    dimFactor: Float
) {
    // Deep cyber backdrop outside arena bounds
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF060914), Color(0xFF0A0D1E), Color(0xFF050711))
        )
    )

    val fitScale = min(size.width / ARENA_W, size.height / ARENA_H)
    val shakeX = if (arena.screenShake > 0.1f) (Random.nextFloat() - 0.5f) * arena.screenShake * 1.9f else 0f
    val shakeY = if (arena.screenShake > 0.1f) (Random.nextFloat() - 0.5f) * arena.screenShake * 1.9f else 0f
    val offsetX = (size.width - ARENA_W * fitScale) / 2f + shakeX
    val offsetY = (size.height - ARENA_H * fitScale) / 2f + shakeY

    translate(left = offsetX, top = offsetY) {
        scale(scaleX = fitScale, scaleY = fitScale, pivot = Offset.Zero) {
            drawCyberArenaFrame(arena.simTime)
            drawNeonGrid(arena, dimFactor)

            // Draw magnetic pull tether beams if active
            val pv = arena.vehicles.firstOrNull { it.isHuman }
            if (pv != null && showPlayerMarkers) {
                for (p in arena.powerUps) {
                    if (p.pulledByPlayer) {
                        drawLine(
                            color = p.type.accent.copy(alpha = 0.65f),
                            start = Offset(pv.x, pv.y),
                            end = Offset(p.x, p.y),
                            strokeWidth = 4f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), arena.simTime * 70f)
                        )
                    }
                }
            }

            // Draw Power-Ups
            for (p in arena.powerUps) {
                drawPowerUpItem(p, arena.simTime)
            }

            // Draw Shockwaves
            for (s in arena.shockwaves) {
                drawCircle(
                    color = s.color.copy(alpha = s.alpha * 0.85f),
                    radius = s.radius,
                    center = Offset(s.x, s.y),
                    style = Stroke(width = s.thickness * (0.4f + s.alpha * 0.6f))
                )
            }

            // Draw Particles
            for (pt in arena.particles) {
                val a = (pt.life / pt.maxLife).coerceIn(0f, 1f)
                drawCircle(
                    color = pt.color.copy(alpha = a),
                    radius = pt.size * (0.4f + a * 0.6f),
                    center = Offset(pt.x, pt.y)
                )
            }

            // Draw player spotlight ring & steering arrow underneath cars
            if (showPlayerMarkers && pv != null) {
                val pulse = 1f + sin(arena.simTime * 7f) * 0.08f
                val ringRadius = if (arena.countdownRemaining > 0f) {
                    76f + (arena.countdownRemaining / COUNTDOWN_SEC) * 95f
                } else {
                    68f * pulse
                }
                drawCircle(
                    color = pv.color.primary.copy(alpha = 0.22f),
                    radius = ringRadius + 10f,
                    center = Offset(pv.x, pv.y)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = ringRadius,
                    center = Offset(pv.x, pv.y),
                    style = Stroke(
                        width = 5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 12f), arena.simTime * 45f)
                    )
                )

                // Direction indicator arrow ahead of car when dragging
                if (joystickActive && joystickVec.getDistance() > 0.1f) {
                    val ax = pv.x + joystickVec.x * 88f
                    val ay = pv.y + joystickVec.y * 88f
                    val angDeg = atan2(joystickVec.y, joystickVec.x) * 180f / PI.toFloat()
                    translate(left = ax, top = ay) {
                        rotate(degrees = angDeg, pivot = Offset.Zero) {
                            val arrow = Path().apply {
                                moveTo(18f, 0f)
                                lineTo(-10f, -13f)
                                lineTo(-4f, 0f)
                                lineTo(-10f, 13f)
                                close()
                            }
                            drawPath(arrow, pv.color.bright.copy(alpha = 0.9f))
                        }
                    }
                }
            }

            // Draw all 4 high-detail top-down cars (human drawn last so always on top!)
            val drawOrder = arena.vehicles.sortedBy { if (it.isHuman) 1 else 0 }
            for (v in drawOrder) {
                val carScale = if (v.isHuman) 1.08f else 0.98f
                translate(left = v.x, top = v.y) {
                    rotate(degrees = v.angle * 180f / PI.toFloat(), pivot = Offset.Zero) {
                        scale(scaleX = carScale, scaleY = carScale, pivot = Offset.Zero) {
                            drawNeonCar(
                                design = v.design,
                                color = v.color,
                                steer = v.steerVisual,
                                boosting = v.boostTimer > 0f,
                                mega = v.megaTimer > 0f,
                                frozen = v.freezeTimer > 0f,
                                time = arena.simTime
                            )
                        }
                    }
                }

                // Leader Crown
                if (v.id == arena.leaderId && showPlayerMarkers) {
                    drawCrown(v.x, v.y - if (v.isHuman) 98f else 66f)
                }

                // Player "YOU" Floating Pill Marker
                if (showPlayerMarkers && v.isHuman) {
                    val labelLayout = textCache.getOrPut("YOU") {
                        textMeasurer.measure(
                            text = "YOU",
                            style = TextStyle(
                                color = Color(0xFF040710),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Black
                            )
                        )
                    }
                    val pillW = labelLayout.size.width + 26f
                    val pillH = labelLayout.size.height + 8f
                    val pillLeft = v.x - pillW / 2f
                    val pillTop = v.y - 84f
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(18f, 18f)
                    )
                    drawRoundRect(
                        color = v.color.primary,
                        topLeft = Offset(pillLeft, pillTop),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(18f, 18f),
                        style = Stroke(width = 3f)
                    )
                    val pointer = Path().apply {
                        moveTo(v.x - 9f, pillTop + pillH - 1f)
                        lineTo(v.x + 9f, pillTop + pillH - 1f)
                        lineTo(v.x, pillTop + pillH + 11f)
                        close()
                    }
                    drawPath(pointer, Color.White)
                    drawText(
                        textLayoutResult = labelLayout,
                        topLeft = Offset(v.x - labelLayout.size.width / 2f, pillTop + 4f)
                    )
                }
            }

            // Floating Action Popups ("BOOM!", "NITRO!", "FREEZE!")
            for (ft in arena.popups) {
                val alpha = (ft.life / ft.maxLife).coerceIn(0f, 1f)
                val layout = textCache.getOrPut(ft.text) {
                    textMeasurer.measure(
                        text = ft.text,
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Black
                        )
                    )
                }
                drawText(
                    textLayoutResult = layout,
                    color = ft.color.copy(alpha = alpha),
                    topLeft = Offset(ft.x - layout.size.width / 2f, ft.y - layout.size.height / 2f)
                )
            }
        }
    }
}

private fun DrawScope.drawCyberArenaFrame(time: Float) {
    // Dark arena base floor
    drawRoundRect(
        color = Color(0xFF0B0F1F),
        topLeft = Offset(0f, 0f),
        size = Size(ARENA_W, ARENA_H),
        cornerRadius = CornerRadius(24f, 24f)
    )

    // Animated glowing perimeter rim
    val glowPulse = 0.65f + sin(time * 2.5f) * 0.25f
    drawRoundRect(
        brush = Brush.linearGradient(
            listOf(Color(0xFF00E5FF), Color(0xFFFF1E8E), Color(0xFF00F59B)),
            start = Offset(0f, 0f),
            end = Offset(ARENA_W, ARENA_H)
        ),
        topLeft = Offset(-4f, -4f),
        size = Size(ARENA_W + 8f, ARENA_H + 8f),
        cornerRadius = CornerRadius(28f, 28f),
        style = Stroke(width = 7f),
        alpha = glowPulse
    )

    // Center cyber ring decoration
    drawCircle(
        color = Color(0xFF1A2545),
        radius = 160f,
        center = Offset(ARENA_W / 2f, ARENA_H / 2f),
        style = Stroke(width = 4f)
    )
    drawLine(
        color = Color(0xFF1A2545),
        start = Offset(24f, ARENA_H / 2f),
        end = Offset(ARENA_W - 24f, ARENA_H / 2f),
        strokeWidth = 3f
    )
}

private fun DrawScope.drawNeonGrid(arena: ArenaSimulation, dimFactor: Float) {
    val cellW = ARENA_W / GRID_COLS
    val cellH = ARENA_H / GRID_ROWS
    val gap = 2.6f
    val cr = CornerRadius(7f, 7f)

    for (r in 0 until GRID_ROWS) {
        val y = r * cellH + gap
        for (c in 0 until GRID_COLS) {
            val x = c * cellW + gap
            val owner = arena.grid[r * GRID_COLS + c]
            val w = cellW - gap * 2f
            val h = cellH - gap * 2f

            if (owner == -1) {
                drawRoundRect(
                    color = Color(0xFF11172B),
                    topLeft = Offset(x, y),
                    size = Size(w, h),
                    cornerRadius = cr
                )
            } else {
                val cc = arena.vehicles[owner].color
                // Outer luminous tile body
                drawRoundRect(
                    color = cc.primary.copy(alpha = 0.62f * dimFactor),
                    topLeft = Offset(x, y),
                    size = Size(w, h),
                    cornerRadius = cr
                )
                // Glossy inner bevel highlight
                drawRoundRect(
                    color = cc.bright.copy(alpha = 0.28f * dimFactor),
                    topLeft = Offset(x + 4f, y + 4f),
                    size = Size(w - 8f, (h - 8f) * 0.42f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                // Neon LED border stroke
                drawRoundRect(
                    color = cc.bright.copy(alpha = 0.55f * dimFactor),
                    topLeft = Offset(x, y),
                    size = Size(w, h),
                    cornerRadius = cr,
                    style = Stroke(width = 1.6f)
                )
            }
        }
    }
}

private fun DrawScope.drawPowerUpItem(p: PowerUp, time: Float) {
    val bob = sin(time * 5f + p.age * 3f) * 5f
    val pulse = 1f + sin(time * 7f + p.age) * 0.1f
    val cx = p.x
    val cy = p.y + bob

    // Soft radiant aura
    drawCircle(
        brush = Brush.radialGradient(
            listOf(p.type.color.copy(alpha = 0.45f), Color.Transparent),
            center = Offset(cx, cy),
            radius = 52f * pulse
        ),
        radius = 52f * pulse,
        center = Offset(cx, cy)
    )
    drawCircle(color = Color(0xFF0B0F20), radius = 30f * pulse, center = Offset(cx, cy))
    drawCircle(
        color = p.type.color,
        radius = 30f * pulse,
        center = Offset(cx, cy),
        style = Stroke(width = 4.5f)
    )

    // Crisp custom geometric icon inside each pickup
    when (p.type) {
        PowerUpType.PAINT_BOMB -> {
            drawCircle(p.type.accent, 11f, Offset(cx, cy + 3f))
            drawLine(Color.White, Offset(cx + 5f, cy - 6f), Offset(cx + 12f, cy - 15f), 4f, StrokeCap.Round)
            drawCircle(Color(0xFFFFD000), 4.5f, Offset(cx + 13f, cy - 16f))
        }
        PowerUpType.NITRO_BOOST -> {
            val bolt = Path().apply {
                moveTo(cx + 4f, cy - 17f)
                lineTo(cx - 10f, cy + 2f)
                lineTo(cx + 1f, cy + 2f)
                lineTo(cx - 5f, cy + 17f)
                lineTo(cx + 11f, cy - 3f)
                lineTo(cx, cy - 3f)
                close()
            }
            drawPath(bolt, p.type.accent)
        }
        PowerUpType.EMP_FREEZE -> {
            val d = Path().apply {
                moveTo(cx, cy - 16f)
                lineTo(cx + 14f, cy)
                lineTo(cx, cy + 16f)
                lineTo(cx - 14f, cy)
                close()
            }
            drawPath(d, p.type.accent)
            drawCircle(Color.White, 5f, Offset(cx, cy))
        }
        PowerUpType.MEGA_PAINT -> {
            drawRoundRect(
                color = p.type.accent,
                topLeft = Offset(cx - 13f, cy - 11f),
                size = Size(26f, 12f),
                cornerRadius = CornerRadius(4f, 4f)
            )
            drawLine(p.type.accent, Offset(cx, cy + 2f), Offset(cx, cy + 16f), 5f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawCrown(cx: Float, cy: Float) {
    val crown = Path().apply {
        moveTo(cx - 20f, cy + 8f)
        lineTo(cx - 24f, cy - 12f)
        lineTo(cx - 9f, cy - 2f)
        lineTo(cx, cy - 18f)
        lineTo(cx + 9f, cy - 2f)
        lineTo(cx + 24f, cy - 12f)
        lineTo(cx + 20f, cy + 8f)
        close()
    }
    drawPath(crown, Color(0xFFFFD000))
    drawPath(crown, Color(0xFFFFF5A8), style = Stroke(width = 2f))
}

private fun DrawScope.drawCarShowcase(
    cx: Float,
    cy: Float,
    angle: Float,
    carScale: Float,
    design: CarDesign,
    color: CarColor,
    time: Float
) {
    translate(left = cx, top = cy) {
        rotate(degrees = angle * 180f / PI.toFloat(), pivot = Offset.Zero) {
            scale(scaleX = carScale, scaleY = carScale, pivot = Offset.Zero) {
                drawNeonCar(
                    design = design,
                    color = color,
                    steer = sin(time * 2.2f) * 0.18f,
                    boosting = true,
                    mega = false,
                    frozen = false,
                    time = time
                )
            }
        }
    }
}

/**
 * Draws a detailed top-down cyberpunk sports car facing RIGHT (+X), centered at (0, 0).
 * Approximate virtual footprint: 96 units long x 56 units wide.
 */
private fun DrawScope.drawNeonCar(
    design: CarDesign,
    color: CarColor,
    steer: Float,
    boosting: Boolean,
    mega: Boolean,
    frozen: Boolean,
    time: Float
) {
    // 1. Soft Neon Underglow + Ground Shadow
    drawOval(
        color = color.primary.copy(alpha = 0.28f),
        topLeft = Offset(-64f, -42f),
        size = Size(128f, 84f)
    )
    drawOval(
        color = Color.Black.copy(alpha = 0.55f),
        topLeft = Offset(-46f, -24f),
        size = Size(98f, 58f)
    )

    // 2. Twin Forward Headlight Beams
    val beamLen = if (boosting) 120f else 90f
    val beamBrush = Brush.horizontalGradient(
        colors = listOf(Color(0x66FFFFFF), Color.Transparent),
        startX = 44f,
        endX = 44f + beamLen
    )
    val leftBeam = Path().apply {
        moveTo(42f, -15f)
        lineTo(44f + beamLen, -40f)
        lineTo(44f + beamLen, -4f)
        lineTo(42f, -9f)
        close()
    }
    val rightBeam = Path().apply {
        moveTo(42f, 9f)
        lineTo(44f + beamLen, 4f)
        lineTo(44f + beamLen, 40f)
        lineTo(42f, 15f)
        close()
    }
    drawPath(leftBeam, beamBrush)
    drawPath(rightBeam, beamBrush)

    // 3. Exhaust Afterburner Flames
    val flameFlicker = 0.8f + abs(sin(time * 36f)) * 0.45f
    val flameLen = (if (boosting) 46f else 18f) * flameFlicker
    val outerFlame = if (boosting) Color(0xFFFFA800) else color.primary
    val innerFlame = Color(0xFFFFF8B8)
    for (ey in listOf(-12f, 12f)) {
        val fPath = Path().apply {
            moveTo(-45f, ey - 6f)
            lineTo(-45f - flameLen, ey)
            lineTo(-45f, ey + 6f)
            close()
        }
        drawPath(fPath, outerFlame.copy(alpha = 0.85f))
        val core = Path().apply {
            moveTo(-45f, ey - 3f)
            lineTo(-45f - flameLen * 0.6f, ey)
            lineTo(-45f, ey + 3f)
            close()
        }
        drawPath(core, innerFlame)
    }

    // 4. Mega Paint Side Spray Nozzles
    if (mega) {
        drawCircle(Color(0x8800F59B), 16f, Offset(-16f, -34f))
        drawCircle(Color(0x8800F59B), 16f, Offset(-16f, 34f))
    }

    // 5. Four Wheels (Front wheels turn slightly with steering!)
    val tireColor = Color(0xFF141822)
    val rimColor = color.bright.copy(alpha = 0.6f)
    // Rear tires
    for (ty in listOf(-29f, 19f)) {
        drawRoundRect(tireColor, Offset(-34f, ty), Size(22f, 10f), CornerRadius(4f, 4f))
        drawRoundRect(rimColor, Offset(-29f, ty + 2f), Size(12f, 6f), CornerRadius(2f, 2f))
    }
    // Front tires
    val steerDeg = steer * 38f
    for (ty in listOf(-24f, 24f)) {
        translate(left = 24f, top = ty) {
            rotate(degrees = steerDeg, pivot = Offset.Zero) {
                drawRoundRect(tireColor, Offset(-10f, -5f), Size(20f, 10f), CornerRadius(4f, 4f))
                drawRoundRect(rimColor, Offset(-5f, -3f), Size(10f, 6f), CornerRadius(2f, 2f))
            }
        }
    }

    // 6. Sculpted Body Chassis by Selected Car Design
    val bodyPath = Path().apply {
        when (design) {
            CarDesign.APEX_GT -> {
                // Sleek widebody GT supercar
                moveTo(48f, -12f)
                cubicTo(52f, 0f, 52f, 0f, 48f, 12f)
                lineTo(36f, 24f)
                lineTo(14f, 26f)
                lineTo(-14f, 24f)
                lineTo(-34f, 27f)
                lineTo(-47f, 22f)
                lineTo(-47f, -22f)
                lineTo(-34f, -27f)
                lineTo(-14f, -24f)
                lineTo(14f, -26f)
                lineTo(36f, -24f)
                close()
            }
            CarDesign.DRIFT_X -> {
                // Boxy aggressive muscle drift coupe
                moveTo(47f, -22f)
                lineTo(50f, -14f)
                lineTo(50f, 14f)
                lineTo(47f, 22f)
                lineTo(24f, 27f)
                lineTo(-24f, 28f)
                lineTo(-47f, 24f)
                lineTo(-49f, 16f)
                lineTo(-49f, -16f)
                lineTo(-47f, -24f)
                lineTo(-24f, -28f)
                lineTo(24f, -27f)
                close()
            }
            CarDesign.HYPER_V -> {
                // Sharp low-slung aero wedge hypercar
                moveTo(54f, 0f)
                lineTo(42f, 16f)
                lineTo(16f, 25f)
                lineTo(-4f, 21f)
                lineTo(-28f, 28f)
                lineTo(-48f, 20f)
                lineTo(-45f, 0f)
                lineTo(-48f, -20f)
                lineTo(-28f, -28f)
                lineTo(-4f, -21f)
                lineTo(16f, -25f)
                lineTo(42f, -16f)
                close()
            }
            CarDesign.CYBER_RX -> {
                // Futuristic prototype with twin front canards
                moveTo(52f, -8f)
                lineTo(52f, 8f)
                lineTo(34f, 28f)
                lineTo(18f, 24f)
                lineTo(-12f, 28f)
                lineTo(-48f, 23f)
                lineTo(-50f, 12f)
                lineTo(-40f, 0f)
                lineTo(-50f, -12f)
                lineTo(-48f, -23f)
                lineTo(-12f, -28f)
                lineTo(18f, -24f)
                lineTo(34f, -28f)
                close()
            }
        }
    }

    val bodyGradient = Brush.verticalGradient(
        colors = listOf(color.bright, color.primary, color.dark),
        startY = -28f,
        endY = 28f
    )
    drawPath(bodyPath, bodyGradient)
    drawPath(bodyPath, Color.White.copy(alpha = 0.72f), style = Stroke(width = 2.4f))

    // 7. Design-specific stripes / hood vents / core
    when (design) {
        CarDesign.APEX_GT -> {
            // Twin racing stripes
            drawRect(Color.White.copy(alpha = 0.85f), Offset(-42f, -7f), Size(86f, 4.5f))
            drawRect(Color.White.copy(alpha = 0.85f), Offset(-42f, 2.5f), Size(86f, 4.5f))
        }
        CarDesign.DRIFT_X -> {
            // Center dark hood scoop + bold band
            drawRoundRect(Color(0xFF141822), Offset(18f, -8f), Size(20f, 16f), CornerRadius(3f, 3f))
            drawRect(Color(0xCCFFFFFF), Offset(22f, -2f), Size(14f, 4f))
        }
        CarDesign.HYPER_V -> {
            // Side intake vents
            drawRoundRect(Color(0xFF0E1320), Offset(-14f, -22f), Size(18f, 6f), CornerRadius(2f, 2f))
            drawRoundRect(Color(0xFF0E1320), Offset(-14f, 16f), Size(18f, 6f), CornerRadius(2f, 2f))
        }
        CarDesign.CYBER_RX -> {
            // Glowing plasma spine
            drawRoundRect(Color.White, Offset(-34f, -4f), Size(72f, 8f), CornerRadius(4f, 4f))
            drawRoundRect(color.bright, Offset(-30f, -2.5f), Size(64f, 5f), CornerRadius(2.5f, 2.5f))
        }
    }

    // 8. Cockpit Windshield, Roof & Rear Window
    val glassPath = Path().apply {
        moveTo(22f, -15f)
        lineTo(26f, 0f)
        lineTo(22f, 15f)
        lineTo(-20f, 14f)
        lineTo(-25f, 0f)
        lineTo(-20f, -14f)
        close()
    }
    drawPath(glassPath, Color(0xFF0A1020))
    // Roof panel matching car tint
    drawRoundRect(
        color = color.dark,
        topLeft = Offset(-12f, -11f),
        size = Size(20f, 22f),
        cornerRadius = CornerRadius(5f, 5f)
    )
    // Glossy diagonal glass reflection highlight
    drawLine(Color(0xAAFFFFFF), Offset(15f, -11f), Offset(21f, 3f), 3.2f, StrokeCap.Round)
    drawLine(Color(0x66FFFFFF), Offset(10f, -12f), Offset(16f, -1f), 1.8f, StrokeCap.Round)

    // 9. Rear Spoiler / Aero Wing
    val wingColor = Color(0xFF151926)
    when (design) {
        CarDesign.CYBER_RX -> {
            // Twin split prototype fins
            drawRoundRect(wingColor, Offset(-49f, -27f), Size(10f, 17f), CornerRadius(2f, 2f))
            drawRoundRect(wingColor, Offset(-49f, 10f), Size(10f, 17f), CornerRadius(2f, 2f))
            drawRect(color.bright, Offset(-49f, -27f), Size(3f, 17f))
            drawRect(color.bright, Offset(-49f, 10f), Size(3f, 17f))
        }
        else -> {
            drawRoundRect(wingColor, Offset(-48f, -25f), Size(9f, 50f), CornerRadius(3f, 3f))
            drawRect(color.bright, Offset(-48f, -25f), Size(9f, 4f))
            drawRect(color.bright, Offset(-48f, 21f), Size(9f, 4f))
        }
    }

    // 10. Crisp LED Headlights & Crimson Tail Light Bar
    drawRoundRect(Color.White, Offset(40f, -18f), Size(6f, 8f), CornerRadius(2f, 2f))
    drawRoundRect(Color.White, Offset(40f, 10f), Size(6f, 8f), CornerRadius(2f, 2f))
    drawRoundRect(Color(0xFFFF1744), Offset(-48f, -18f), Size(4f, 11f), CornerRadius(2f, 2f))
    drawRoundRect(Color(0xFFFF1744), Offset(-48f, 7f), Size(4f, 11f), CornerRadius(2f, 2f))

    // 11. Status Rings (Freeze / Nitro Boost)
    if (frozen) {
        drawCircle(
            color = Color(0x558CFFFF),
            radius = 52f,
            center = Offset.Zero
        )
        drawCircle(
            color = Color(0xFFE0FFFF),
            radius = 52f,
            center = Offset.Zero,
            style = Stroke(width = 4.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f))
        )
    } else if (boosting) {
        drawCircle(
            color = Color(0xFFFFD000).copy(alpha = 0.78f),
            radius = 56f + sin(time * 24f) * 3f,
            center = Offset.Zero,
            style = Stroke(width = 3.5f)
        )
    }
}
