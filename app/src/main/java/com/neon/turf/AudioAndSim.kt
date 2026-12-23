package com.neon.turf

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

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
            } catch (_: Throwable) {
            }
            activeTracks.decrementAndGet()
        }
    }

    fun release() {
        scope.cancel()
    }
}

class ArenaSimulation {
    val grid = IntArray(TOTAL_CELLS) { -1 }
    val vehicles = ArrayList<Vehicle>(4)
    val powerUps = ArrayList<PowerUp>(6)
    val shockwaves = ArrayList<Shockwave>(12)
    val particles = ArrayList<Particle>(180)
    val popups = ArrayList<FloatingText>(12)
    val scores = IntArray(4)

    private val engineLevels = IntArray(4) { 1 }
    private val widthLevels = IntArray(4) { 1 }
    private val nitroLevels = IntArray(4) { 1 }
    private val magnetLevels = IntArray(4) { 1 }
    private val remoteInputs = Array(4) { RemoteInput() }

    val turboUsed = IntArray(4)
    val freezeUsed = IntArray(4)
    val turboCooldown = FloatArray(4)
    val freezeCooldown = FloatArray(4)

    var isDemo: Boolean = true
    var isMultiplayer: Boolean = false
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

    fun reset(
        demo: Boolean,
        progress: PlayerProgress,
        diff: Difficulty,
        lobbyPlayers: List<LobbyPlayer>? = null,
        mySlot: Int = 0
    ) {
        isDemo = demo
        isMultiplayer = !demo && !lobbyPlayers.isNullOrEmpty()
        localSlot = if (isMultiplayer) mySlot.coerceIn(0, 3) else 0
        difficulty = diff

        grid.fill(-1)
        vehicles.clear()
        powerUps.clear()
        shockwaves.clear()
        particles.clear()
        popups.clear()
        scores.fill(0)
        turboUsed.fill(0)
        freezeUsed.fill(0)
        turboCooldown.fill(0f)
        freezeCooldown.fill(0f)
        remoteInputs.forEach {
            it.dx = 0f
            it.dy = 0f
            it.active = false
        }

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
        val botNames = listOf("VEX", "NOVA", "BLITZ", "ECHO")
        val botDesigns = listOf(CarDesign.APEX_GT, CarDesign.DRIFT_X, CarDesign.HYPER_V, CarDesign.CYBER_RX)
        val botStickers = listOf(CarSticker.NONE, CarSticker.FLAME, CarSticker.BOLT, CarSticker.STAR)

        val usedColors = if (isMultiplayer) {
            lobbyPlayers!!.map { it.color }.toMutableSet()
        } else {
            mutableSetOf(progress.selectedColor)
        }

        fun pickBotColor(): CarColor {
            val pick = CarColor.entries.firstOrNull { it !in usedColors } ?: CarColor.entries.first()
            usedColors.add(pick)
            return pick
        }

        for (slot in 0..3) {
            val (sx, sy, sang) = spawns[slot]
            val lp = if (isMultiplayer) lobbyPlayers!!.firstOrNull { it.slot == slot } else null

            if (lp != null) {
                engineLevels[slot] = lp.engineLv.coerceIn(1, MAX_UPGRADE_LEVEL)
                widthLevels[slot] = lp.widthLv.coerceIn(1, MAX_UPGRADE_LEVEL)
                nitroLevels[slot] = lp.nitroLv.coerceIn(1, MAX_UPGRADE_LEVEL)
                magnetLevels[slot] = lp.magnetLv.coerceIn(1, MAX_UPGRADE_LEVEL)
                vehicles.add(
                    Vehicle(
                        id = slot,
                        name = sanitizeName(lp.name),
                        isHuman = (slot == localSlot),
                        isRemoteHuman = (slot != localSlot),
                        design = lp.design,
                        color = lp.color,
                        sticker = lp.sticker,
                        x = sx,
                        y = sy,
                        angle = sang
                    )
                )
            } else if (!isMultiplayer && slot == 0) {
                engineLevels[slot] = progress.upgradeEngine
                widthLevels[slot] = progress.upgradeWidth
                nitroLevels[slot] = progress.upgradeNitro
                magnetLevels[slot] = progress.upgradeMagnet
                vehicles.add(
                    Vehicle(
                        id = 0,
                        name = sanitizeName(progress.nickname),
                        isHuman = !demo,
                        isRemoteHuman = false,
                        design = progress.selectedDesign,
                        color = progress.selectedColor,
                        sticker = progress.selectedSticker,
                        x = sx,
                        y = sy,
                        angle = sang
                    )
                )
            } else {
                engineLevels[slot] = 1
                widthLevels[slot] = 1
                nitroLevels[slot] = 1
                magnetLevels[slot] = 1
                vehicles.add(
                    Vehicle(
                        id = slot,
                        name = botNames[slot],
                        isHuman = false,
                        isRemoteHuman = false,
                        design = botDesigns[slot],
                        color = pickBotColor(),
                        sticker = botStickers[slot],
                        x = sx,
                        y = sy,
                        angle = sang
                    )
                )
            }
        }

        vehicles.forEach { v -> paintArea(v.x, v.y, 92f, v.id, emitSparks = false) }
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.42f, PowerUpType.PAINT_BOMB))
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.62f, PowerUpType.NITRO_BOOST))
        recalcScores()
    }

    fun setRemoteInput(slot: Int, dx: Float, dy: Float, active: Boolean) {
        if (slot in 0..3) {
            remoteInputs[slot].dx = dx.coerceIn(-1f, 1f)
            remoteInputs[slot].dy = dy.coerceIn(-1f, 1f)
            remoteInputs[slot].active = active
        }
    }

    fun remainingTurboUses(slot: Int, stock: Int): Int {
        if (slot !in 0..3) return 0
        return min(stock, (MAX_CONSUMABLE_PER_MATCH - turboUsed[slot]).coerceAtLeast(0))
    }

    fun remainingFreezeUses(slot: Int, stock: Int): Int {
        if (slot !in 0..3) return 0
        return min(stock, (MAX_CONSUMABLE_PER_MATCH - freezeUsed[slot]).coerceAtLeast(0))
    }

    fun consumeLocalUiMarker(slot: Int, isTurbo: Boolean) {
        if (slot !in 0..3) return
        if (isTurbo) {
            turboUsed[slot]++
            turboCooldown[slot] = CONSUMABLE_COOLDOWN_SEC
        } else {
            freezeUsed[slot]++
            freezeCooldown[slot] = CONSUMABLE_COOLDOWN_SEC
        }
    }

    fun triggerConsumable(
        slot: Int,
        isTurbo: Boolean,
        onEvent: (PowerUpType?, Boolean, String?) -> Unit
    ): Boolean {
        if (slot !in 0..3 || isDemo || countdownRemaining > 0f) return false
        val v = vehicles.getOrNull(slot) ?: return false
        if (isTurbo) {
            if (turboUsed[slot] >= MAX_CONSUMABLE_PER_MATCH || turboCooldown[slot] > 0f) return false
            turboUsed[slot]++
            turboCooldown[slot] = CONSUMABLE_COOLDOWN_SEC
            applyBoostEffect(v, onEvent, "TURBO!")
            return true
        } else {
            if (freezeUsed[slot] >= MAX_CONSUMABLE_PER_MATCH || freezeCooldown[slot] > 0f) return false
            freezeUsed[slot]++
            freezeCooldown[slot] = CONSUMABLE_COOLDOWN_SEC
            applyFreezeEffect(v, onEvent)
            return true
        }
    }

    fun stepVisualsOnly(dt: Float) {
        simTime += dt
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 42f)
        for (i in 0..3) {
            if (turboCooldown[i] > 0f) turboCooldown[i] = max(0f, turboCooldown[i] - dt)
            if (freezeCooldown[i] > 0f) freezeCooldown[i] = max(0f, freezeCooldown[i] - dt)
        }
        updateParticles(dt)
        updateShockwaves(dt)
        updatePopups(dt)
        powerUps.forEach { it.age += dt }
        vehicles.forEach { v -> emitCarExhaust(v, dt, moving = v.freezeTimer <= 0f) }
    }

    fun step(
        dt: Float,
        joystickActive: Boolean,
        joystickVec: Offset,
        onEvent: (PowerUpType?, Boolean, String?) -> Unit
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
                onEvent(null, false, encodeEvent("BEEP", vehicles[0].x, vehicles[0].y, 0))
            }
            if (countdownRemaining == 0f) {
                shockwaves.add(Shockwave(vehicles[0].x, vehicles[0].y, vehicles[0].color.bright, 24f, 220f, 1f, 14f))
                onEvent(null, false, encodeEvent("GO", vehicles[0].x, vehicles[0].y, 0))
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

            val isPlayerControlled = v.isHuman || v.isRemoteHuman
            val baseSpeed = if (isPlayerControlled) {
                295f + (engineLevels[v.id] - 1) * 32f
            } else {
                275f * difficulty.botSpeedFactor
            }
            val currentSpeed = if (v.boostTimer > 0f) baseSpeed * 1.54f else baseSpeed

            if (v.isHuman) {
                applyStickMovement(v, dt, currentSpeed, joystickActive, joystickVec.x, joystickVec.y, pad)
            } else if (v.isRemoteHuman) {
                val ri = remoteInputs[v.id]
                applyStickMovement(v, dt, currentSpeed, ri.active, ri.dx, ri.dy, pad)
            } else {
                updateBotSteering(v, dt, currentSpeed)
                v.x = (v.x + cos(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_W - pad)
                v.y = (v.y + sin(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_H - pad)
                emitCarExhaust(v, dt, moving = true)
            }

            val baseRadius = if (isPlayerControlled) 34f + (widthLevels[v.id] - 1) * 14f else 38f
            val radius = if (v.megaTimer > 0f) baseRadius + 46f else baseRadius
            paintArea(v.x, v.y, radius, v.id, emitSparks = true)

            if (isPlayerControlled && magnetLevels[v.id] > 1) {
                val pullRange = 90f + (magnetLevels[v.id] - 1) * 62f
                for (p in powerUps) {
                    val dx = v.x - p.x
                    val dy = v.y - p.y
                    val dist = hypot(dx, dy)
                    if (dist < pullRange && dist > 1f) {
                        val pullSpeed = 240f + magnetLevels[v.id] * 65f
                        p.x += (dx / dist) * pullSpeed * dt
                        p.y += (dy / dist) * pullSpeed * dt
                        if (v.isHuman) p.pulledByPlayer = true
                    }
                }
            }

            val pIter = powerUps.iterator()
            while (pIter.hasNext()) {
                val p = pIter.next()
                val grabDist = if (isPlayerControlled) 68f else 58f
                if (hypot(p.x - v.x, p.y - v.y) < grabDist) {
                    pIter.remove()
                    triggerPowerUp(v, p, onEvent)
                }
            }
        }

        recalcScores()
        return false
    }

    private fun applyStickMovement(
        v: Vehicle,
        dt: Float,
        currentSpeed: Float,
        active: Boolean,
        dx: Float,
        dy: Float,
        pad: Float
    ) {
        if (active && hypot(dx, dy) > 0.08f) {
            val targetAngle = kotlin.math.atan2(dy, dx)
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

        val desired = kotlin.math.atan2(v.targetY - v.y, v.targetX - v.x)
        val diff = wrapAngle(desired - v.angle)
        val maxTurn = (4.2f + currentSpeed * 0.006f) * dt
        v.angle = wrapAngle(v.angle + diff.coerceIn(-maxTurn, maxTurn))
        v.steerVisual = (diff * 1.4f).coerceIn(-0.42f, 0.42f)
    }

    private fun triggerPowerUp(v: Vehicle, p: PowerUp, onEvent: (PowerUpType?, Boolean, String?) -> Unit) {
        val isPlayerControlled = v.isHuman || v.isRemoteHuman
        val nitroMult = if (isPlayerControlled) 1f + (nitroLevels[v.id] - 1) * 0.22f else 1f
        when (p.type) {
            PowerUpType.PAINT_BOMB -> {
                val blastRadius = if (isPlayerControlled) 165f + (nitroLevels[v.id] - 1) * 28f else 150f
                paintArea(v.x, v.y, blastRadius, v.id, emitSparks = false)
                spawnBombVisuals(v.x, v.y, v.color, blastRadius, v.isHuman)
                onEvent(p.type, v.isHuman, encodeEvent("BOMB", v.x, v.y, v.id))
            }
            PowerUpType.NITRO_BOOST -> applyBoostEffect(v, onEvent, "NITRO!")
            PowerUpType.EMP_FREEZE -> applyFreezeEffect(v, onEvent)
            PowerUpType.MEGA_PAINT -> {
                v.megaTimer = 4.8f * nitroMult
                spawnMegaVisuals(v.x, v.y, v.color, v.isHuman)
                onEvent(p.type, v.isHuman, encodeEvent("MEGA", v.x, v.y, v.id))
            }
        }
    }

    private fun applyBoostEffect(v: Vehicle, onEvent: (PowerUpType?, Boolean, String?) -> Unit, label: String) {
        val mult = if (v.isHuman || v.isRemoteHuman) 1f + (nitroLevels[v.id] - 1) * 0.22f else 1f
        v.boostTimer = 4.0f * mult
        spawnBoostVisuals(v.x, v.y, v.isHuman, label)
        onEvent(PowerUpType.NITRO_BOOST, v.isHuman, encodeEvent("NITRO", v.x, v.y, v.id))
    }

    private fun applyFreezeEffect(v: Vehicle, onEvent: (PowerUpType?, Boolean, String?) -> Unit) {
        for (other in vehicles) {
            if (other.id != v.id) {
                other.freezeTimer = if (v.isHuman || v.isRemoteHuman) 3.2f else 2.0f
                shockwaves.add(Shockwave(other.x, other.y, Color(0xFF8CFFFF), 18f, 95f, 0.9f, 8f))
            }
        }
        spawnFreezeVisuals(v.x, v.y)
        onEvent(PowerUpType.EMP_FREEZE, v.isHuman, encodeEvent("FREEZE", v.x, v.y, v.id))
    }

    private fun spawnBombVisuals(x: Float, y: Float, color: CarColor, radius: Float, byHuman: Boolean) {
        shockwaves.add(Shockwave(x, y, color.bright, 22f, radius * 1.25f, 1f, 20f))
        shockwaves.add(Shockwave(x, y, Color.White, 12f, radius * 0.85f, 0.95f, 10f))
        spawnParticles(x, y, color.primary, 24, 380f)
        spawnParticles(x, y, color.bright, 14, 260f)
        if (!isDemo) {
            screenShake = max(screenShake, if (byHuman) 16f else 8f)
            popups.add(FloatingText(x, y - 50f, "BOOM!", color.bright))
        }
    }

    private fun spawnBoostVisuals(x: Float, y: Float, byHuman: Boolean, label: String) {
        shockwaves.add(Shockwave(x, y, Color(0xFFFFD000), 18f, 115f, 0.95f, 10f))
        spawnParticles(x, y, Color(0xFFFFD000), 16, 260f)
        if (byHuman && !isDemo) popups.add(FloatingText(x, y - 50f, label, Color(0xFFFFF08A)))
    }

    private fun spawnFreezeVisuals(x: Float, y: Float) {
        shockwaves.add(Shockwave(x, y, Color(0xFF00E5FF), 24f, 650f, 0.85f, 14f))
        spawnParticles(x, y, Color(0xFF8CFFFF), 20, 320f)
        if (!isDemo) {
            screenShake = max(screenShake, 10f)
            popups.add(FloatingText(x, y - 50f, "FREEZE!", Color(0xFFB3FAFF)))
        }
    }

    private fun spawnMegaVisuals(x: Float, y: Float, color: CarColor, byHuman: Boolean) {
        shockwaves.add(Shockwave(x, y, Color(0xFF00F59B), 18f, 130f, 0.95f, 12f))
        spawnParticles(x, y, color.bright, 16, 240f)
        if (byHuman && !isDemo) popups.add(FloatingText(x, y - 50f, "MEGA PAINT!", Color(0xFFB3FFE1)))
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

    // ----- Integer-safe compact packets for Bluetooth / Wi-Fi Direct -----

    fun encodeSnapshot(): String {
        val sb = StringBuilder(700)
        sb.append("S|")
        sb.append((timeRemaining * 10f).toInt()).append('|')
        sb.append((countdownRemaining * 10f).toInt()).append('|')
        sb.append(leaderId).append('|')
        for (c in grid) {
            sb.append(if (c in 0..3) ('0' + c) else '-')
        }
        sb.append('|')
        vehicles.forEachIndexed { idx, v ->
            if (idx > 0) sb.append(';')
            sb.append(v.x.toInt()).append(',')
                .append(v.y.toInt()).append(',')
                .append((v.angle * 100f).toInt()).append(',')
                .append((v.steerVisual * 100f).toInt()).append(',')
                .append((v.boostTimer * 10f).toInt()).append(',')
                .append((v.freezeTimer * 10f).toInt()).append(',')
                .append((v.megaTimer * 10f).toInt())
        }
        sb.append('|')
        powerUps.forEachIndexed { idx, p ->
            if (idx > 0) sb.append(';')
            sb.append(p.x.toInt()).append(',')
                .append(p.y.toInt()).append(',')
                .append(p.type.ordinal)
        }
        return sb.toString()
    }

    fun applySnapshot(msg: String) {
        try {
            val parts = msg.split('|')
            if (parts.size < 7) return
            timeRemaining = (parts[1].toIntOrNull() ?: 0) / 10f
            countdownRemaining = (parts[2].toIntOrNull() ?: 0) / 10f
            leaderId = parts[3].toIntOrNull() ?: -1

            val g = parts[4]
            val limit = min(g.length, TOTAL_CELLS)
            for (i in 0 until limit) {
                grid[i] = when (g[i]) {
                    '0' -> 0
                    '1' -> 1
                    '2' -> 2
                    '3' -> 3
                    else -> -1
                }
            }

            val vList = parts[5].split(';')
            for (i in 0 until min(vList.size, vehicles.size)) {
                val f = vList[i].split(',')
                if (f.size >= 7) {
                    val v = vehicles[i]
                    v.x = f[0].toFloatOrNull() ?: v.x
                    v.y = f[1].toFloatOrNull() ?: v.y
                    v.angle = (f[2].toFloatOrNull() ?: 0f) / 100f
                    v.steerVisual = (f[3].toFloatOrNull() ?: 0f) / 100f
                    v.boostTimer = (f[4].toFloatOrNull() ?: 0f) / 10f
                    v.freezeTimer = (f[5].toFloatOrNull() ?: 0f) / 10f
                    v.megaTimer = (f[6].toFloatOrNull() ?: 0f) / 10f
                }
            }

            powerUps.clear()
            if (parts[6].isNotBlank()) {
                parts[6].split(';').forEach { token ->
                    val f = token.split(',')
                    if (f.size >= 3) {
                        powerUps.add(
                            PowerUp(
                                x = f[0].toFloatOrNull() ?: 500f,
                                y = f[1].toFloatOrNull() ?: 760f,
                                type = PowerUpType.fromOrdinal(f[2].toIntOrNull() ?: 0)
                            )
                        )
                    }
                }
            }
            recalcScores()
        } catch (_: Throwable) {
        }
    }

    fun encodeEvent(kind: String, x: Float, y: Float, owner: Int): String =
        "E|$kind|${x.toInt()}|${y.toInt()}|$owner"

    fun applyEvent(msg: String, onEvent: (PowerUpType?, Boolean, String?) -> Unit) {
        try {
            val parts = msg.split('|')
            if (parts.size < 5) return
            val kind = parts[1]
            val x = parts[2].toFloatOrNull() ?: 500f
            val y = parts[3].toFloatOrNull() ?: 760f
            val owner = (parts[4].toIntOrNull() ?: 0).coerceIn(0, 3)
            val v = vehicles.getOrNull(owner)
            val byMe = owner == localSlot
            when (kind) {
                "BOMB" -> {
                    if (v != null) spawnBombVisuals(x, y, v.color, 180f, byMe)
                    onEvent(PowerUpType.PAINT_BOMB, byMe, null)
                }
                "NITRO" -> {
                    spawnBoostVisuals(x, y, byMe, "NITRO!")
                    onEvent(PowerUpType.NITRO_BOOST, byMe, null)
                }
                "FREEZE" -> {
                    spawnFreezeVisuals(x, y)
                    onEvent(PowerUpType.EMP_FREEZE, byMe, null)
                }
                "MEGA" -> {
                    if (v != null) spawnMegaVisuals(x, y, v.color, byMe)
                    onEvent(PowerUpType.MEGA_PAINT, byMe, null)
                }
                "BEEP" -> onEvent(null, false, "BEEP")
                "GO" -> {
                    if (v != null) shockwaves.add(Shockwave(v.x, v.y, v.color.bright, 24f, 220f, 1f, 14f))
                    onEvent(null, false, "GO")
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun buildMatchResult(prevStreak: Int): MatchResult {
        val ranked = vehicles
            .map { v ->
                RankedPlayer(
                    slot = v.id,
                    label = if (v.isHuman) "YOU (${v.name})" else v.name,
                    color = v.color,
                    design = v.design,
                    percent = percentOf(v.id),
                    isHuman = v.isHuman,
                    isRemoteHuman = v.isRemoteHuman
                )
            }
            .sortedByDescending { it.percent }

        val playerRank = (ranked.indexOfFirst { it.isHuman }.takeIf { it >= 0 } ?: 3) + 1
        val playerTurf = ranked.firstOrNull { it.isHuman }?.percent ?: 0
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
            difficultyLabel = if (isMultiplayer) "LOCAL MP" else difficulty.label
        )
    }

    private fun wrapAngle(a: Float): Float {
        var r = a
        while (r < -PI.toFloat()) r += 2f * PI.toFloat()
        while (r > PI.toFloat()) r -= 2f * PI.toFloat()
        return r
    }
}
