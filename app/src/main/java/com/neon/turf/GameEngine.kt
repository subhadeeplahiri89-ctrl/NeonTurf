package com.neon.turf

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// ------------------------------------------------------------
// REMOTE INPUT HOLDER
// ------------------------------------------------------------

class RemoteInput(
    var angleRad: Float = 0f,
    var active: Boolean = false,
    var pendingTurbo: Boolean = false,
    var pendingFreeze: Boolean = false
)

// ------------------------------------------------------------
// ARENA SIMULATION ENGINE
// ------------------------------------------------------------

class ArenaSimulation {
    val grid = IntArray(TOTAL_CELLS) { -1 }
    val vehicles = ArrayList<Vehicle>(4)
    val powerUps = ArrayList<PowerUp>(6)
    val shockwaves = ArrayList<Shockwave>(14)
    val particles = ArrayList<Particle>(180)
    val popups = ArrayList<FloatingText>(12)
    val scores = IntArray(4)

    private val remoteInputs = Array(4) { RemoteInput() }

    var isDemo: Boolean = true
    var isMultiplayer: Boolean = false
    var isClientMode: Boolean = false
    var localPlayerId: Int = 0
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

    private val spawnSpots = listOf(
        Triple(180f, 1260f, -PI.toFloat() / 2f),
        Triple(820f, 260f, PI.toFloat() / 2f),
        Triple(180f, 260f, 0.25f),
        Triple(820f, 1260f, PI.toFloat() + 0.25f)
    )

    fun resetSolo(demo: Boolean, progress: PlayerProgress, diff: Difficulty) {
        isDemo = demo
        isMultiplayer = false
        isClientMode = false
        localPlayerId = 0
        difficulty = diff

        playerEngineLv = if (demo) 1 else progress.upgradeEngine
        playerWidthLv = if (demo) 1 else progress.upgradeWidth
        playerNitroLv = if (demo) 1 else progress.upgradeNitro
        playerMagnetLv = if (demo) 1 else progress.upgradeMagnet

        clearArena(if (demo) 0f else COUNTDOWN_SEC)

        val botColors = CarColor.entries.filter { it != progress.selectedColor }
        val botDesigns = listOf(CarDesign.DRIFT_X, CarDesign.HYPER_V, CarDesign.CYBER_RX)
        val botNames = listOf("VEX", "NOVA", "BLITZ")

        vehicles.add(
            Vehicle(
                id = 0,
                name = sanitizeNickname(progress.nickname),
                isLocalHuman = !demo,
                isRemoteHuman = false,
                design = progress.selectedDesign,
                color = progress.selectedColor,
                sticker = progress.selectedSticker,
                x = spawnSpots[0].first,
                y = spawnSpots[0].second,
                angle = spawnSpots[0].third
            )
        )
        for (i in 0 until 3) {
            val sp = spawnSpots[i + 1]
            vehicles.add(
                Vehicle(
                    id = i + 1,
                    name = botNames[i],
                    isLocalHuman = false,
                    isRemoteHuman = false,
                    design = botDesigns[i],
                    color = botColors[i],
                    sticker = CarSticker.NONE,
                    x = sp.first,
                    y = sp.second,
                    angle = sp.third
                )
            )
        }

        seedInitialArena()
    }

    fun resetMultiplayerHost(roster: List<LobbyPlayer>, diff: Difficulty) {
        isDemo = false
        isMultiplayer = true
        isClientMode = false
        localPlayerId = 0
        difficulty = diff

        // Fair balanced stats in multiplayer (cosmetics + bought Turbo/Freeze still apply!)
        playerEngineLv = 1
        playerWidthLv = 1
        playerNitroLv = 1
        playerMagnetLv = 1

        clearArena(COUNTDOWN_SEC)
        remoteInputs.forEach {
            it.active = false
            it.pendingTurbo = false
            it.pendingFreeze = false
        }

        for (i in 0 until min(4, roster.size)) {
            val rp = roster[i]
            val sp = spawnSpots[i]
            vehicles.add(
                Vehicle(
                    id = i,
                    name = sanitizeNickname(rp.nickname),
                    isLocalHuman = (i == 0),
                    isRemoteHuman = (!rp.isBot && i != 0),
                    design = rp.design,
                    color = rp.color,
                    sticker = rp.sticker,
                    x = sp.first,
                    y = sp.second,
                    angle = sp.third
                )
            )
        }
        seedInitialArena()
    }

    fun resetMultiplayerClient(assignedSlot: Int, roster: List<LobbyPlayer>, diff: Difficulty) {
        isDemo = false
        isMultiplayer = true
        isClientMode = true
        localPlayerId = assignedSlot
        difficulty = diff
        clearArena(COUNTDOWN_SEC)

        for (i in 0 until min(4, roster.size)) {
            val rp = roster[i]
            val sp = spawnSpots[i]
            vehicles.add(
                Vehicle(
                    id = i,
                    name = sanitizeNickname(rp.nickname),
                    isLocalHuman = (i == assignedSlot),
                    isRemoteHuman = (!rp.isBot && i != assignedSlot),
                    design = rp.design,
                    color = rp.color,
                    sticker = rp.sticker,
                    x = sp.first,
                    y = sp.second,
                    angle = sp.third
                )
            )
        }
        recalcScores()
    }

    private fun clearArena(countdown: Float) {
        grid.fill(-1)
        vehicles.clear()
        powerUps.clear()
        shockwaves.clear()
        particles.clear()
        popups.clear()
        scores.fill(0)
        timeRemaining = ROUND_DURATION_SEC
        countdownRemaining = countdown
        lastBeepSecond = 4
        demoElapsed = 0f
        spawnTimer = 1.6f
        screenShake = 0f
        leaderId = -1
    }

    private fun seedInitialArena() {
        vehicles.forEach { v -> paintArea(v.x, v.y, 92f, v.id, emitSparks = false) }
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.42f, PowerUpType.PAINT_BOMB))
        powerUps.add(PowerUp(ARENA_W * 0.5f, ARENA_H * 0.62f, PowerUpType.NITRO_BOOST))
        recalcScores()
    }

    fun setRemoteInput(slotId: Int, angleRad: Float, active: Boolean, useTurbo: Boolean, useFreeze: Boolean) {
        if (slotId !in 0..3) return
        val r = remoteInputs[slotId]
        r.angleRad = angleRad
        r.active = active
        if (useTurbo) r.pendingTurbo = true
        if (useFreeze) r.pendingFreeze = true
    }

    fun convertSlotToBot(slotId: Int) {
        vehicles.getOrNull(slotId)?.isRemoteHuman = false
    }

    fun activateGadget(
        slotId: Int,
        isTurbo: Boolean,
        onEvent: (String, Float, Float, Int) -> Unit
    ): Boolean {
        val v = vehicles.getOrNull(slotId) ?: return false
        if (countdownRemaining > 0f) return false
        return if (isTurbo) {
            v.boostTimer = max(v.boostTimer, 4.2f)
            shockwaves.add(Shockwave(v.x, v.y, Color(0xFFFFD000), 18f, 125f, 0.95f, 12f))
            spawnParticles(v.x, v.y, Color(0xFFFFD000), 18, 280f)
            popups.add(FloatingText(v.x, v.y - 54f, "TURBO!", Color(0xFFFFF08A)))
            onEvent("NITRO", v.x, v.y, v.id)
            true
        } else {
            for (other in vehicles) {
                if (other.id != v.id) {
                    other.freezeTimer = max(other.freezeTimer, 3.2f)
                    shockwaves.add(Shockwave(other.x, other.y, Color(0xFF8CFFFF), 18f, 100f, 0.92f, 9f))
                }
            }
            shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00E5FF), 24f, 650f, 0.85f, 14f))
            spawnParticles(v.x, v.y, Color(0xFF8CFFFF), 20, 320f)
            screenShake = max(screenShake, 10f)
            popups.add(FloatingText(v.x, v.y - 54f, "FREEZE!", Color(0xFFB3FAFF)))
            onEvent("FREEZE", v.x, v.y, v.id)
            true
        }
    }

    /**
     * Advances simulation for Solo, Demo, and Multiplayer Host. Returns true when timer ends.
     */
    fun step(
        dt: Float,
        joystickActive: Boolean,
        joystickVec: Offset,
        onEvent: (String, Float, Float, Int) -> Unit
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
                onEvent("BEEP", ARENA_W / 2f, ARENA_H / 2f, localPlayerId)
            }
            if (countdownRemaining == 0f) {
                val lv = vehicles.getOrNull(localPlayerId)
                if (lv != null) shockwaves.add(Shockwave(lv.x, lv.y, lv.color.bright, 24f, 220f, 1f, 14f))
                onEvent("GO", ARENA_W / 2f, ARENA_H / 2f, localPlayerId)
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

        // Spawn power-ups
        spawnTimer -= dt
        if (spawnTimer <= 0f && powerUps.size < 4) {
            val px = Random.nextFloat() * (ARENA_W - 220f) + 110f
            val py = Random.nextFloat() * (ARENA_H - 280f) + 140f
            powerUps.add(PowerUp(px, py, PowerUpType.entries.random()))
            spawnTimer = 3.2f
        }

        powerUps.forEach {
            it.age += dt
            it.pulledByPlayer = false
        }

        // Process remote gadget activations queued from clients
        if (isMultiplayer) {
            for (v in vehicles) {
                if (v.isRemoteHuman) {
                    val ri = remoteInputs[v.id]
                    if (ri.pendingTurbo) {
                        ri.pendingTurbo = false
                        activateGadget(v.id, true, onEvent)
                    }
                    if (ri.pendingFreeze) {
                        ri.pendingFreeze = false
                        activateGadget(v.id, false, onEvent)
                    }
                }
            }
        }

        val pad = 38f
        for (v in vehicles) {
            if (v.freezeTimer > 0f) v.freezeTimer = max(0f, v.freezeTimer - dt)
            if (v.boostTimer > 0f) v.boostTimer = max(0f, v.boostTimer - dt)
            if (v.megaTimer > 0f) v.megaTimer = max(0f, v.megaTimer - dt)
            if (v.freezeTimer > 0f) continue

            val baseSpeed = if (isMultiplayer) 295f else if (v.isLocalHuman) {
                295f + (playerEngineLv - 1) * 30f
            } else {
                275f * difficulty.botSpeedFactor
            }
            val currentSpeed = if (v.boostTimer > 0f) baseSpeed * 1.54f else baseSpeed

            when {
                v.isLocalHuman -> {
                    if (joystickActive && joystickVec.getDistance() > 0.08f) {
                        val targetAngle = atan2(joystickVec.y, joystickVec.x)
                        val diff = wrapAngle(targetAngle - v.angle)
                        v.angle = wrapAngle(v.angle + diff.coerceIn(-10.5f * dt, 10.5f * dt))
                        v.steerVisual = (diff * 1.6f).coerceIn(-0.45f, 0.45f)
                        v.x = (v.x + cos(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_W - pad)
                        v.y = (v.y + sin(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_H - pad)
                        emitCarExhaust(v, dt, moving = true)
                    } else {
                        v.steerVisual *= 0.8f
                        emitCarExhaust(v, dt, moving = false)
                    }
                }
                v.isRemoteHuman -> {
                    val ri = remoteInputs[v.id]
                    if (ri.active) {
                        val diff = wrapAngle(ri.angleRad - v.angle)
                        v.angle = wrapAngle(v.angle + diff.coerceIn(-10.5f * dt, 10.5f * dt))
                        v.steerVisual = (diff * 1.6f).coerceIn(-0.45f, 0.45f)
                        v.x = (v.x + cos(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_W - pad)
                        v.y = (v.y + sin(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_H - pad)
                        emitCarExhaust(v, dt, moving = true)
                    } else {
                        v.steerVisual *= 0.8f
                        emitCarExhaust(v, dt, moving = false)
                    }
                }
                else -> {
                    updateBotSteering(v, dt, currentSpeed)
                    v.x = (v.x + cos(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_W - pad)
                    v.y = (v.y + sin(v.angle) * currentSpeed * dt).coerceIn(pad, ARENA_H - pad)
                    emitCarExhaust(v, dt, moving = true)
                }
            }

            val baseRadius = if (!isMultiplayer && v.isLocalHuman) 34f + (playerWidthLv - 1) * 14f else 38f
            val radius = if (v.megaTimer > 0f) baseRadius + 46f else baseRadius
            paintArea(v.x, v.y, radius, v.id, emitSparks = true)

            if (!isMultiplayer && v.isLocalHuman && playerMagnetLv > 1) {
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

            val pIter = powerUps.iterator()
            while (pIter.hasNext()) {
                val p = pIter.next()
                val grabDist = if (v.isLocalHuman || v.isRemoteHuman) 68f else 58f
                if (hypot(p.x - v.x, p.y - v.y) < grabDist) {
                    pIter.remove()
                    triggerPowerUp(v, p, onEvent)
                }
            }
        }

        recalcScores()
        return false
    }

    /**
     * Smooth 60 FPS interpolation & local particles for Nearby Multiplayer Clients.
     */
    fun stepClient(dt: Float) {
        simTime += dt
        if (screenShake > 0f) screenShake = max(0f, screenShake - dt * 42f)
        updateParticles(dt)
        updateShockwaves(dt)
        updatePopups(dt)

        val alpha = min(1f, dt * 16f)
        for (v in vehicles) {
            v.x += (v.netX - v.x) * alpha
            v.y += (v.netY - v.y) * alpha
            v.angle = wrapAngle(v.angle + wrapAngle(v.netAngle - v.angle) * alpha)
            emitCarExhaust(v, dt, moving = v.freezeTimer <= 0f)
        }
    }

    fun serializeState(): String {
        val gridChars = CharArray(TOTAL_CELLS) { idx ->
            val o = grid[idx]
            if (o in 0..3) ('0' + o) else '-'
        }
        val carsStr = vehicles.joinToString(";") { v ->
            val ang = "%.2f".format(Locale.US, v.angle)
            val st = "%.2f".format(Locale.US, v.steerVisual)
            val frz = "%.1f".format(Locale.US, v.freezeTimer)
            val bst = "%.1f".format(Locale.US, v.boostTimer)
            val mga = "%.1f".format(Locale.US, v.megaTimer)
            "${v.x.toInt()},${v.y.toInt()},$ang,$st,$frz,$bst,$mga"
        }
        val pupsStr = if (powerUps.isEmpty()) "NONE" else powerUps.joinToString(";") { p ->
            "${p.x.toInt()},${p.y.toInt()},${p.type.ordinal}"
        }
        val tStr = "%.1f".format(Locale.US, timeRemaining)
        val cdStr = "%.1f".format(Locale.US, countdownRemaining)
        return "$tStr|$cdStr|${String(gridChars)}|$carsStr|$pupsStr"
    }

    fun applyState(payload: String) {
        try {
            val parts = payload.split("|")
            if (parts.size < 5) return
            timeRemaining = parts[0].toFloatOrNull() ?: timeRemaining
            countdownRemaining = parts[1].toFloatOrNull() ?: countdownRemaining

            val gs = parts[2]
            if (gs.length == TOTAL_CELLS) {
                for (i in 0 until TOTAL_CELLS) {
                    val c = gs[i]
                    grid[i] = if (c in '0'..'3') c - '0' else -1
                }
            }

            val carRows = parts[3].split(";")
            for (i in 0 until min(carRows.size, vehicles.size)) {
                val f = carRows[i].split(",")
                if (f.size >= 7) {
                    val v = vehicles[i]
                    v.netX = f[0].toFloatOrNull() ?: v.netX
                    v.netY = f[1].toFloatOrNull() ?: v.netY
                    v.netAngle = f[2].toFloatOrNull() ?: v.netAngle
                    v.steerVisual = f[3].toFloatOrNull() ?: v.steerVisual
                    v.freezeTimer = f[4].toFloatOrNull() ?: 0f
                    v.boostTimer = f[5].toFloatOrNull() ?: 0f
                    v.megaTimer = f[6].toFloatOrNull() ?: 0f
                }
            }

            powerUps.clear()
            if (parts[4] != "NONE" && parts[4].isNotEmpty()) {
                for (row in parts[4].split(";")) {
                    val f = row.split(",")
                    if (f.size >= 3) {
                        val ord = (f[2].toIntOrNull() ?: 0).coerceIn(0, PowerUpType.entries.lastIndex)
                        powerUps.add(
                            PowerUp(
                                x = f[0].toFloatOrNull() ?: ARENA_W / 2f,
                                y = f[1].toFloatOrNull() ?: ARENA_H / 2f,
                                type = PowerUpType.entries[ord]
                            )
                        )
                    }
                }
            }
            recalcScores()
        } catch (_: Throwable) {
        }
    }

    fun applyNetworkEvent(type: String, x: Float, y: Float, ownerId: Int) {
        val v = vehicles.getOrNull(ownerId)
        val col = v?.color ?: CarColor.CYAN
        when (type) {
            "BOMB" -> {
                shockwaves.add(Shockwave(x, y, col.bright, 22f, 200f, 1f, 20f))
                shockwaves.add(Shockwave(x, y, Color.White, 12f, 140f, 0.95f, 10f))
                spawnParticles(x, y, col.primary, 22, 360f)
                screenShake = max(screenShake, if (ownerId == localPlayerId) 15f else 7f)
                popups.add(FloatingText(x, y - 50f, "BOOM!", col.bright))
            }
            "NITRO" -> {
                shockwaves.add(Shockwave(x, y, Color(0xFFFFD000), 18f, 120f, 0.95f, 10f))
                spawnParticles(x, y, Color(0xFFFFD000), 16, 260f)
                if (ownerId == localPlayerId) popups.add(FloatingText(x, y - 50f, "TURBO!", Color(0xFFFFF08A)))
            }
            "FREEZE" -> {
                shockwaves.add(Shockwave(x, y, Color(0xFF00E5FF), 24f, 620f, 0.85f, 14f))
                spawnParticles(x, y, Color(0xFF8CFFFF), 18, 300f)
                screenShake = max(screenShake, 10f)
                popups.add(FloatingText(x, y - 50f, "FREEZE!", Color(0xFFB3FAFF)))
            }
            "MEGA" -> {
                shockwaves.add(Shockwave(x, y, Color(0xFF00F59B), 18f, 130f, 0.95f, 12f))
                if (ownerId == localPlayerId) popups.add(FloatingText(x, y - 50f, "MEGA!", Color(0xFFB3FFE1)))
            }
            "GO" -> {
                val lv = vehicles.getOrNull(localPlayerId)
                if (lv != null) shockwaves.add(Shockwave(lv.x, lv.y, lv.color.bright, 24f, 220f, 1f, 14f))
            }
        }
    }

    private fun updateBotSteering(v: Vehicle, dt: Float, currentSpeed: Float) {
        v.retargetTimer -= dt
        val nearest = powerUps.minByOrNull { hypot(it.x - v.x, it.y - v.y) }
        val seekDist = 260f + difficulty.botSmartness * 360f
        if (nearest != null && hypot(nearest.x - v.x, nearest.y - v.y) < seekDist) {
            v.targetX = nearest.x
            v.targetY = nearest.y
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

    private fun triggerPowerUp(v: Vehicle, p: PowerUp, onEvent: (String, Float, Float, Int) -> Unit) {
        val nitroMult = if (!isMultiplayer && v.isLocalHuman) 1f + (playerNitroLv - 1) * 0.22f else 1f
        when (p.type) {
            PowerUpType.PAINT_BOMB -> {
                val blastRadius = if (!isMultiplayer && v.isLocalHuman) 165f + (playerNitroLv - 1) * 26f else 155f
                paintArea(v.x, v.y, blastRadius, v.id, emitSparks = false)
                shockwaves.add(Shockwave(v.x, v.y, v.color.bright, 22f, blastRadius * 1.25f, 1f, 20f))
                shockwaves.add(Shockwave(v.x, v.y, Color.White, 12f, blastRadius * 0.85f, 0.95f, 10f))
                spawnParticles(v.x, v.y, v.color.primary, 24, 380f)
                spawnParticles(v.x, v.y, v.color.bright, 14, 260f)
                if (!isDemo) {
                    screenShake = max(screenShake, if (v.isLocalHuman) 16f else 8f)
                    popups.add(FloatingText(v.x, v.y - 50f, "BOOM!", v.color.bright))
                }
                onEvent("BOMB", v.x, v.y, v.id)
            }
            PowerUpType.NITRO_BOOST -> {
                v.boostTimer = 4.0f * nitroMult
                shockwaves.add(Shockwave(v.x, v.y, Color(0xFFFFD000), 18f, 115f, 0.95f, 10f))
                spawnParticles(v.x, v.y, Color(0xFFFFD000), 16, 260f)
                if (v.isLocalHuman) popups.add(FloatingText(v.x, v.y - 50f, "NITRO!", Color(0xFFFFF08A)))
                onEvent("NITRO", v.x, v.y, v.id)
            }
            PowerUpType.EMP_FREEZE -> {
                for (other in vehicles) {
                    if (other.id != v.id) {
                        other.freezeTimer = if (v.isLocalHuman || v.isRemoteHuman) 3.2f else 2.0f
                        shockwaves.add(Shockwave(other.x, other.y, Color(0xFF8CFFFF), 18f, 95f, 0.9f, 8f))
                    }
                }
                shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00E5FF), 24f, 650f, 0.85f, 14f))
                spawnParticles(v.x, v.y, Color(0xFF8CFFFF), 20, 320f)
                if (!isDemo) {
                    screenShake = max(screenShake, 10f)
                    popups.add(FloatingText(v.x, v.y - 50f, "FREEZE!", Color(0xFFB3FAFF)))
                }
                onEvent("FREEZE", v.x, v.y, v.id)
            }
            PowerUpType.MEGA_PAINT -> {
                v.megaTimer = 4.8f * nitroMult
                shockwaves.add(Shockwave(v.x, v.y, Color(0xFF00F59B), 18f, 130f, 0.95f, 12f))
                spawnParticles(v.x, v.y, v.color.bright, 16, 240f)
                if (v.isLocalHuman) popups.add(FloatingText(v.x, v.y - 50f, "MEGA PAINT!", Color(0xFFB3FFE1)))
                onEvent("MEGA", v.x, v.y, v.id)
            }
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
                Particle(x, y, cos(ang) * spd, sin(ang) * spd, color, Random.nextFloat() * 9f + 4f, maxLife, maxLife)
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

    fun buildRankingPairs(): List<Pair<Int, Int>> = vehicles
        .map { it.id to percentOf(it.id) }
        .sortedByDescending { it.second }

    fun buildMatchResult(prevStreak: Int): MatchResult {
        val ranked = vehicles
            .map { v ->
                RankedPlayer(
                    slotId = v.id,
                    label = v.name,
                    color = v.color,
                    design = v.design,
                    percent = percentOf(v.id),
                    isLocal = v.id == localPlayerId
                )
            }
            .sortedByDescending { it.percent }
        return computePayout(ranked, prevStreak)
    }

    fun buildMatchResultFromPairs(pairs: List<Pair<Int, Int>>, prevStreak: Int): MatchResult {
        val ranked = pairs.mapNotNull { (slotId, pct) ->
            val v = vehicles.getOrNull(slotId) ?: return@mapNotNull null
            RankedPlayer(slotId, v.name, v.color, v.design, pct, slotId == localPlayerId)
        }
        return computePayout(ranked, prevStreak)
    }

    private fun computePayout(ranked: List<RankedPlayer>, prevStreak: Int): MatchResult {
        val playerRank = (ranked.indexOfFirst { it.isLocal } + 1).coerceAtLeast(1)
        val playerTurf = ranked.firstOrNull { it.isLocal }?.percent ?: 0
        val rankBonus = when (playerRank) {
            1 -> 120
            2 -> 75
            3 -> 45
            else -> 25
        }
        val turfBonus = playerTurf * 2
        val streakBonus = if (playerRank == 1) min(100, (prevStreak + 1) * 20) else 0
        val mpBonus = if (isMultiplayer) 60 else 0
        val mult = if (isMultiplayer) 1.5f else difficulty.coinMult
        val total = ((rankBonus + turfBonus + streakBonus + mpBonus) * mult).roundToInt()
        return MatchResult(
            rankings = ranked,
            playerRank = playerRank,
            playerTurfPercent = playerTurf,
            rankBonus = rankBonus,
            turfBonus = turfBonus,
            streakBonus = streakBonus,
            multiplayerBonus = mpBonus,
            difficultyMult = mult,
            totalCoinsEarned = total,
            modeLabel = if (isMultiplayer) "WI-FI / BT MATCH" else difficulty.label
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
// CANVAS RENDERERS (ARENA, CARS, STICKERS, NICKNAME PILLS)
// ------------------------------------------------------------

fun DrawScope.drawArenaFull(
    arena: ArenaSimulation,
    textMeasurer: TextMeasurer,
    textCache: HashMap<String, TextLayoutResult>,
    showPlayerMarkers: Boolean,
    joystickActive: Boolean,
    joystickVec: Offset,
    dimFactor: Float
) {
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

            val localCar = arena.vehicles.firstOrNull { it.id == arena.localPlayerId }
            if (localCar != null && showPlayerMarkers) {
                for (p in arena.powerUps) {
                    if (p.pulledByPlayer) {
                        drawLine(
                            color = p.type.accent.copy(alpha = 0.65f),
                            start = Offset(localCar.x, localCar.y),
                            end = Offset(p.x, p.y),
                            strokeWidth = 4f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), arena.simTime * 70f)
                        )
                    }
                }
            }

            for (p in arena.powerUps) drawPowerUpItem(p, arena.simTime)

            for (s in arena.shockwaves) {
                drawCircle(
                    color = s.color.copy(alpha = s.alpha * 0.85f),
                    radius = s.radius,
                    center = Offset(s.x, s.y),
                    style = Stroke(width = s.thickness * (0.4f + s.alpha * 0.6f))
                )
            }

            for (pt in arena.particles) {
                val a = (pt.life / pt.maxLife).coerceIn(0f, 1f)
                drawCircle(
                    color = pt.color.copy(alpha = a),
                    radius = pt.size * (0.4f + a * 0.6f),
                    center = Offset(pt.x, pt.y)
                )
            }

            if (showPlayerMarkers && localCar != null) {
                val pulse = 1f + sin(arena.simTime * 7f) * 0.08f
                val ringRadius = if (arena.countdownRemaining > 0f) {
                    76f + (arena.countdownRemaining / COUNTDOWN_SEC) * 95f
                } else {
                    68f * pulse
                }
                drawCircle(localCar.color.primary.copy(alpha = 0.22f), ringRadius + 10f, Offset(localCar.x, localCar.y))
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = ringRadius,
                    center = Offset(localCar.x, localCar.y),
                    style = Stroke(width = 5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 12f), arena.simTime * 45f))
                )

                if (joystickActive && joystickVec.getDistance() > 0.1f) {
                    val ax = localCar.x + joystickVec.x * 88f
                    val ay = localCar.y + joystickVec.y * 88f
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
                            drawPath(arrow, localCar.color.bright.copy(alpha = 0.9f))
                        }
                    }
                }
            }

            val drawOrder = arena.vehicles.sortedBy { if (it.id == arena.localPlayerId) 1 else 0 }
            for (v in drawOrder) {
                val isMe = (v.id == arena.localPlayerId)
                val carScale = if (isMe) 1.08f else 0.98f
                translate(left = v.x, top = v.y) {
                    rotate(degrees = v.angle * 180f / PI.toFloat(), pivot = Offset.Zero) {
                        scale(scaleX = carScale, scaleY = carScale, pivot = Offset.Zero) {
                            drawNeonCar(
                                design = v.design,
                                color = v.color,
                                sticker = v.sticker,
                                steer = v.steerVisual,
                                boosting = v.boostTimer > 0f,
                                mega = v.megaTimer > 0f,
                                frozen = v.freezeTimer > 0f,
                                time = arena.simTime
                            )
                        }
                    }
                }

                if (showPlayerMarkers) {
                    if (isMe) {
                        if (v.id == arena.leaderId) drawCrown(v.x, v.y - 102f)
                        drawBadgePill(
                            text = "YOU",
                            cx = v.x,
                            topY = v.y - 84f,
                            bg = Color.White,
                            borderColor = v.color.primary,
                            textColor = Color(0xFF040710),
                            cacheKey = "LOCAL_YOU",
                            textMeasurer = textMeasurer,
                            textCache = textCache,
                            drawPointer = true
                        )
                    } else {
                        if (v.id == arena.leaderId) drawCrown(v.x, v.y - 88f)
                        val nick = v.name.take(10)
                        drawBadgePill(
                            text = nick,
                            cx = v.x,
                            topY = v.y - 70f,
                            bg = Color(0xCC0B1022),
                            borderColor = v.color.primary,
                            textColor = v.color.bright,
                            cacheKey = "RIVAL_$nick",
                            textMeasurer = textMeasurer,
                            textCache = textCache,
                            drawPointer = false
                        )
                    }
                }
            }

            for (ft in arena.popups) {
                val alpha = (ft.life / ft.maxLife).coerceIn(0f, 1f)
                val layout = textCache.getOrPut("POP_${ft.text}") {
                    textMeasurer.measure(
                        text = ft.text,
                        style = TextStyle(color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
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

private fun DrawScope.drawBadgePill(
    text: String,
    cx: Float,
    topY: Float,
    bg: Color,
    borderColor: Color,
    textColor: Color,
    cacheKey: String,
    textMeasurer: TextMeasurer,
    textCache: HashMap<String, TextLayoutResult>,
    drawPointer: Boolean
) {
    val layout = textCache.getOrPut(cacheKey) {
        textMeasurer.measure(
            text = text,
            style = TextStyle(color = textColor, fontSize = if (drawPointer) 19.sp else 16.sp, fontWeight = FontWeight.Black)
        )
    }
    val pillW = layout.size.width + 22f
    val pillH = layout.size.height + 6f
    val left = (cx - pillW / 2f).coerceIn(6f, ARENA_W - pillW - 6f)
    val top = topY.coerceIn(6f, ARENA_H - pillH - 6f)

    drawRoundRect(bg, Offset(left, top), Size(pillW, pillH), CornerRadius(16f, 16f))
    drawRoundRect(borderColor, Offset(left, top), Size(pillW, pillH), CornerRadius(16f, 16f), style = Stroke(width = 2.6f))
    if (drawPointer) {
        val ptrX = left + pillW / 2f
        val ptr = Path().apply {
            moveTo(ptrX - 8f, top + pillH - 1f)
            lineTo(ptrX + 8f, top + pillH - 1f)
            lineTo(ptrX, top + pillH + 10f)
            close()
        }
        drawPath(ptr, bg)
    }
    drawText(
        textLayoutResult = layout,
        color = textColor,
        topLeft = Offset(left + 11f, top + 3f)
    )
}

private fun DrawScope.drawCyberArenaFrame(time: Float) {
    drawRoundRect(Color(0xFF0B0F1F), Offset.Zero, Size(ARENA_W, ARENA_H), CornerRadius(24f, 24f))
    val glowPulse = 0.65f + sin(time * 2.5f) * 0.25f
    drawRoundRect(
        brush = Brush.linearGradient(
            listOf(Color(0xFF00E5FF), Color(0xFFFF1E8E), Color(0xFF00F59B)),
            start = Offset.Zero,
            end = Offset(ARENA_W, ARENA_H)
        ),
        topLeft = Offset(-4f, -4f),
        size = Size(ARENA_W + 8f, ARENA_H + 8f),
        cornerRadius = CornerRadius(28f, 28f),
        style = Stroke(width = 7f),
        alpha = glowPulse
    )
    drawCircle(Color(0xFF1A2545), 160f, Offset(ARENA_W / 2f, ARENA_H / 2f), style = Stroke(width = 4f))
    drawLine(Color(0xFF1A2545), Offset(24f, ARENA_H / 2f), Offset(ARENA_W - 24f, ARENA_H / 2f), 3f)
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
                drawRoundRect(Color(0xFF11172B), Offset(x, y), Size(w, h), cr)
            } else {
                val cc = arena.vehicles[owner].color
                drawRoundRect(cc.primary.copy(alpha = 0.62f * dimFactor), Offset(x, y), Size(w, h), cr)
                drawRoundRect(cc.bright.copy(alpha = 0.28f * dimFactor), Offset(x + 4f, y + 4f), Size(w - 8f, (h - 8f) * 0.42f), CornerRadius(4f, 4f))
                drawRoundRect(cc.bright.copy(alpha = 0.55f * dimFactor), Offset(x, y), Size(w, h), cr, style = Stroke(width = 1.6f))
            }
        }
    }
}

private fun DrawScope.drawPowerUpItem(p: PowerUp, time: Float) {
    val bob = sin(time * 5f + p.age * 3f) * 5f
    val pulse = 1f + sin(time * 7f + p.age) * 0.1f
    val cx = p.x
    val cy = p.y + bob

    drawCircle(
        brush = Brush.radialGradient(listOf(p.type.color.copy(alpha = 0.45f), Color.Transparent), Offset(cx, cy), 52f * pulse),
        radius = 52f * pulse,
        center = Offset(cx, cy)
    )
    drawCircle(Color(0xFF0B0F20), 30f * pulse, Offset(cx, cy))
    drawCircle(p.type.color, 30f * pulse, Offset(cx, cy), style = Stroke(width = 4.5f))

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
            drawRoundRect(p.type.accent, Offset(cx - 13f, cy - 11f), Size(26f, 12f), CornerRadius(4f, 4f))
            drawLine(p.type.accent, Offset(cx, cy + 2f), Offset(cx, cy + 16f), 5f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawCrown(cx: Float, cy: Float) {
    val crown = Path().apply {
        moveTo(cx - 18f, cy + 8f)
        lineTo(cx - 22f, cy - 10f)
        lineTo(cx - 8f, cy - 1f)
        lineTo(cx, cy - 16f)
        lineTo(cx + 8f, cy - 1f)
        lineTo(cx + 22f, cy - 10f)
        lineTo(cx + 18f, cy + 8f)
        close()
    }
    drawPath(crown, Color(0xFFFFD000))
    drawPath(crown, Color(0xFFFFF5A8), style = Stroke(width = 2f))
}

fun DrawScope.drawCarShowcase(
    cx: Float,
    cy: Float,
    angleRad: Float,
    carScale: Float,
    design: CarDesign,
    color: CarColor,
    sticker: CarSticker,
    time: Float
) {
    translate(left = cx, top = cy) {
        rotate(degrees = angleRad * 180f / PI.toFloat(), pivot = Offset.Zero) {
            scale(scaleX = carScale, scaleY = carScale, pivot = Offset.Zero) {
                drawNeonCar(
                    design = design,
                    color = color,
                    sticker = sticker,
                    steer = sin(time * 2.2f) * 0.14f,
                    boosting = true,
                    mega = false,
                    frozen = false,
                    time = time
                )
            }
        }
    }
}

fun DrawScope.drawNeonCar(
    design: CarDesign,
    color: CarColor,
    sticker: CarSticker,
    steer: Float,
    boosting: Boolean,
    mega: Boolean,
    frozen: Boolean,
    time: Float
) {
    drawOval(color.primary.copy(alpha = 0.28f), Offset(-64f, -42f), Size(128f, 84f))
    drawOval(Color.Black.copy(alpha = 0.55f), Offset(-46f, -24f), Size(98f, 58f))

    val beamLen = if (boosting) 120f else 90f
    val beamBrush = Brush.horizontalGradient(listOf(Color(0x66FFFFFF), Color.Transparent), 44f, 44f + beamLen)
    drawPath(Path().apply {
        moveTo(42f, -15f); lineTo(44f + beamLen, -40f); lineTo(44f + beamLen, -4f); lineTo(42f, -9f); close()
    }, beamBrush)
    drawPath(Path().apply {
        moveTo(42f, 9f); lineTo(44f + beamLen, 4f); lineTo(44f + beamLen, 40f); lineTo(42f, 15f); close()
    }, beamBrush)

    val flameFlicker = 0.8f + abs(sin(time * 36f)) * 0.45f
    val flameLen = (if (boosting) 46f else 18f) * flameFlicker
    val outerFlame = if (boosting) Color(0xFFFFA800) else color.primary
    for (ey in listOf(-12f, 12f)) {
        drawPath(Path().apply { moveTo(-45f, ey - 6f); lineTo(-45f - flameLen, ey); lineTo(-45f, ey + 6f); close() }, outerFlame.copy(alpha = 0.85f))
        drawPath(Path().apply { moveTo(-45f, ey - 3f); lineTo(-45f - flameLen * 0.6f, ey); lineTo(-45f, ey + 3f); close() }, Color(0xFFFFF8B8))
    }

    if (mega) {
        drawCircle(Color(0x8800F59B), 16f, Offset(-16f, -34f))
        drawCircle(Color(0x8800F59B), 16f, Offset(-16f, 34f))
    }

    val tireColor = Color(0xFF141822)
    val rimColor = color.bright.copy(alpha = 0.6f)
    for (ty in listOf(-29f, 19f)) {
        drawRoundRect(tireColor, Offset(-34f, ty), Size(22f, 10f), CornerRadius(4f, 4f))
        drawRoundRect(rimColor, Offset(-29f, ty + 2f), Size(12f, 6f), CornerRadius(2f, 2f))
    }
    val steerDeg = steer * 38f
    for (ty in listOf(-24f, 24f)) {
        translate(left = 24f, top = ty) {
            rotate(degrees = steerDeg, pivot = Offset.Zero) {
                drawRoundRect(tireColor, Offset(-10f, -5f), Size(20f, 10f), CornerRadius(4f, 4f))
                drawRoundRect(rimColor, Offset(-5f, -3f), Size(10f, 6f), CornerRadius(2f, 2f))
            }
        }
    }

    val bodyPath = Path().apply {
        when (design) {
            CarDesign.APEX_GT -> {
                moveTo(48f, -12f); cubicTo(52f, 0f, 52f, 0f, 48f, 12f)
                lineTo(36f, 24f); lineTo(14f, 26f); lineTo(-14f, 24f); lineTo(-34f, 27f)
                lineTo(-47f, 22f); lineTo(-47f, -22f); lineTo(-34f, -27f); lineTo(-14f, -24f)
                lineTo(14f, -26f); lineTo(36f, -24f); close()
            }
            CarDesign.DRIFT_X -> {
                moveTo(47f, -22f); lineTo(50f, -14f); lineTo(50f, 14f); lineTo(47f, 22f)
                lineTo(24f, 27f); lineTo(-24f, 28f); lineTo(-47f, 24f); lineTo(-49f, 16f)
                lineTo(-49f, -16f); lineTo(-47f, -24f); lineTo(-24f, -28f); lineTo(24f, -27f); close()
            }
            CarDesign.HYPER_V -> {
                moveTo(54f, 0f); lineTo(42f, 16f); lineTo(16f, 25f); lineTo(-4f, 21f)
                lineTo(-28f, 28f); lineTo(-48f, 20f); lineTo(-45f, 0f); lineTo(-48f, -20f)
                lineTo(-28f, -28f); lineTo(-4f, -21f); lineTo(16f, -25f); lineTo(42f, -16f); close()
            }
            CarDesign.CYBER_RX -> {
                moveTo(52f, -8f); lineTo(52f, 8f); lineTo(34f, 28f); lineTo(18f, 24f)
                lineTo(-12f, 28f); lineTo(-48f, 23f); lineTo(-50f, 12f); lineTo(-40f, 0f)
                lineTo(-50f, -12f); lineTo(-48f, -23f); lineTo(-12f, -28f); lineTo(18f, -24f)
                lineTo(34f, -28f); close()
            }
        }
    }

    drawPath(bodyPath, Brush.verticalGradient(listOf(color.bright, color.primary, color.dark), -28f, 28f))
    drawPath(bodyPath, Color.White.copy(alpha = 0.72f), style = Stroke(width = 2.4f))

    when (design) {
        CarDesign.APEX_GT -> {
            drawRect(Color.White.copy(alpha = 0.85f), Offset(-42f, -7f), Size(86f, 4.5f))
            drawRect(Color.White.copy(alpha = 0.85f), Offset(-42f, 2.5f), Size(86f, 4.5f))
        }
        CarDesign.DRIFT_X -> {
            drawRoundRect(Color(0xFF141822), Offset(18f, -8f), Size(20f, 16f), CornerRadius(3f, 3f))
            drawRect(Color(0xCCFFFFFF), Offset(22f, -2f), Size(14f, 4f))
        }
        CarDesign.HYPER_V -> {
            drawRoundRect(Color(0xFF0E1320), Offset(-14f, -22f), Size(18f, 6f), CornerRadius(2f, 2f))
            drawRoundRect(Color(0xFF0E1320), Offset(-14f, 16f), Size(18f, 6f), CornerRadius(2f, 2f))
        }
        CarDesign.CYBER_RX -> {
            drawRoundRect(Color.White, Offset(-34f, -4f), Size(72f, 8f), CornerRadius(4f, 4f))
            drawRoundRect(color.bright, Offset(-30f, -2.5f), Size(64f, 5f), CornerRadius(2.5f, 2.5f))
        }
    }

    // Front sticker decal on hood
    drawCarSticker(sticker, roofPass = false)

    val glassPath = Path().apply {
        moveTo(22f, -15f); lineTo(26f, 0f); lineTo(22f, 15f)
        lineTo(-20f, 14f); lineTo(-25f, 0f); lineTo(-20f, -14f); close()
    }
    drawPath(glassPath, Color(0xFF0A1020))
    drawRoundRect(color.dark, Offset(-12f, -11f), Size(20f, 22f), CornerRadius(5f, 5f))
    drawLine(Color(0xAAFFFFFF), Offset(15f, -11f), Offset(21f, 3f), 3.2f, StrokeCap.Round)
    drawLine(Color(0x66FFFFFF), Offset(10f, -12f), Offset(16f, -1f), 1.8f, StrokeCap.Round)

    // Roof sticker badge drawn on top of roof panel
    drawCarSticker(sticker, roofPass = true)

    val wingColor = Color(0xFF151926)
    when (design) {
        CarDesign.CYBER_RX -> {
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

    drawRoundRect(Color.White, Offset(40f, -18f), Size(6f, 8f), CornerRadius(2f, 2f))
    drawRoundRect(Color.White, Offset(40f, 10f), Size(6f, 8f), CornerRadius(2f, 2f))
    drawRoundRect(Color(0xFFFF1744), Offset(-48f, -18f), Size(4f, 11f), CornerRadius(2f, 2f))
    drawRoundRect(Color(0xFFFF1744), Offset(-48f, 7f), Size(4f, 11f), CornerRadius(2f, 2f))

    if (frozen) {
        drawCircle(Color(0x558CFFFF), 52f, Offset.Zero)
        drawCircle(Color(0xFFE0FFFF), 52f, Offset.Zero, style = Stroke(width = 4.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)))
    } else if (boosting) {
        drawCircle(Color(0xFFFFD000).copy(alpha = 0.78f), 56f + sin(time * 24f) * 3f, Offset.Zero, style = Stroke(width = 3.5f))
    }
}

private fun DrawScope.drawCarSticker(sticker: CarSticker, roofPass: Boolean) {
    if (sticker == CarSticker.NONE) return
    if (!roofPass) {
        when (sticker) {
            CarSticker.FLAMES -> {
                for (s in listOf(-1f, 1f)) {
                    val flame = Path().apply {
                        moveTo(42f, s * 15f)
                        lineTo(24f, s * 21f)
                        lineTo(30f, s * 14f)
                        lineTo(14f, s * 18f)
                        lineTo(26f, s * 7f)
                        close()
                    }
                    drawPath(flame, Color(0xFFFF6D00))
                    drawLine(Color(0xFFFFEA00), Offset(38f, s * 14f), Offset(22f, s * 13f), 3f, StrokeCap.Round)
                }
            }
            CarSticker.BOLT -> {
                val bolt = Path().apply {
                    moveTo(42f, -6f); lineTo(30f, 3f); lineTo(34f, -1f); lineTo(24f, 7f)
                    lineTo(34f, -4f); lineTo(29f, -1f); close()
                }
                drawPath(bolt, Color(0xFFFFEA00))
            }
            CarSticker.CHECKER -> {
                val sq = 5f
                for (row in 0..1) {
                    for (col in 0..7) {
                        val isWhite = (row + col) % 2 == 0
                        drawRect(
                            color = if (isWhite) Color.White else Color(0xFF10131C),
                            topLeft = Offset(26f + row * sq, -20f + col * sq),
                            size = Size(sq, sq)
                        )
                    }
                }
            }
            CarSticker.SHARK -> {
                for (s in listOf(-1f, 1f)) {
                    for (i in 0..2) {
                        val bx = 26f + i * 6.5f
                        drawPath(Path().apply {
                            moveTo(bx, s * 21f)
                            lineTo(bx + 3f, s * 13f)
                            lineTo(bx + 6f, s * 21f)
                            close()
                        }, Color.White)
                    }
                }
            }
            CarSticker.APEX_X -> {
                drawLine(Color(0xFFFFD000), Offset(42f, -15f), Offset(24f, 15f), 4f, StrokeCap.Round)
                drawLine(Color(0xFFFFD000), Offset(42f, 15f), Offset(24f, -15f), 4f, StrokeCap.Round)
            }
            else -> {}
        }
    } else {
        when (sticker) {
            CarSticker.STAR -> {
                val cx = -2f
                val cy = 0f
                val p = Path().apply {
                    for (i in 0 until 10) {
                        val r = if (i % 2 == 0) 9f else 4f
                        val ang = -PI.toFloat() / 2f + i * (PI.toFloat() / 5f)
                        val px = cx + cos(ang) * r
                        val py = cy + sin(ang) * r
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(p, Color(0xFFFFD000))
            }
            CarSticker.SKULL -> {
                drawCircle(Color.White, 7f, Offset(-1f, 0f))
                drawCircle(Color(0xFF0A1020), 2f, Offset(1f, -3f))
                drawCircle(Color(0xFF0A1020), 2f, Offset(1f, 3f))
                drawRect(Color.White, Offset(-8f, -3.5f), Size(4f, 7f))
            }
            CarSticker.BOLT -> {
                val bolt = Path().apply {
                    moveTo(5f, -3f); lineTo(-2f, 2f); lineTo(1f, -1f); lineTo(-7f, 4f)
                    lineTo(1f, -3f); lineTo(-2f, 0f); close()
                }
                drawPath(bolt, Color(0xFFFFEA00))
            }
            CarSticker.APEX_X -> {
                drawLine(Color.White, Offset(-7f, -7f), Offset(4f, 7f), 2.8f, StrokeCap.Round)
                drawLine(Color.White, Offset(-7f, 7f), Offset(4f, -7f), 2.8f, StrokeCap.Round)
            }
            else -> {}
        }
    }
}
