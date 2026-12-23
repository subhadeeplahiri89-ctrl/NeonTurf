package com.neon.turf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.UUID
import kotlin.math.*
import kotlin.random.Random

enum class GameMode { MENU, PLAYING, GAME_OVER }
enum class PowerUpType { PAINT_BOMB, SPEED_BOOST, FREEZE }

enum class PlayerType(val color: Color, val label: String) {
    PLAYER(Color(0xFF00E5FF), "YOU (Cyan)"),
    BOT_MAGENTA(Color(0xFFFF007F), "Bot Magenta"),
    BOT_LIME(Color(0xFF39FF14), "Bot Lime"),
    BOT_ORANGE(Color(0xFFFF6600), "Bot Orange")
}

data class Vehicle(
    val type: PlayerType,
    var x: Float,
    var y: Float,
    var angle: Float,
    var speed: Float = 6f,
    var score: Int = 0,
    var freezeTimer: Int = 0,
    var speedBoostTimer: Int = 0,
    var lastTargetX: Float = 0f,
    var lastTargetY: Float = 0f
)

data class PowerUp(
    val id: String = UUID.randomUUID().toString(),
    val x: Float,
    val y: Float,
    val type: PowerUpType,
    var pulse: Float = 0f
)

data class PaintExplosion(
    val x: Float,
    val y: Float,
    val color: Color,
    var radius: Float,
    val maxRadius: Float = 140f,
    var alpha: Float = 1f
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color(0xFF0A0B10)
            ) {
                NeonTurfGame()
            }
        }
    }
}

@Composable
fun NeonTurfGame() {
    var gameMode by remember { mutableStateOf(GameMode.MENU) }
    var timeRemaining by remember { mutableStateOf(90) }
    var joystickOffset by remember { mutableStateOf(Offset.Zero) }
    var isDraggingJoystick by remember { mutableStateOf(false) }

    // Game Arena dimensions (virtual units)
    val arenaWidth = 1000f
    val arenaHeight = 1500f
    val gridRows = 30
    val gridCols = 20

    // Grid representing owned cell index: -1 = unpainted, 0 = Cyan, 1 = Magenta, 2 = Lime, 3 = Orange
    val gridState = remember { mutableStateListOf<Int>().apply { addAll(List(gridRows * gridCols) { -1 }) } }

    val vehicles = remember {
        mutableStateListOf(
            Vehicle(PlayerType.PLAYER, 150f, 200f, 0f),
            Vehicle(PlayerType.BOT_MAGENTA, 850f, 200f, PI.toFloat()),
            Vehicle(PlayerType.BOT_LIME, 150f, 1300f, 0f),
            Vehicle(PlayerType.BOT_ORANGE, 850f, 1300f, PI.toFloat())
        )
    }

    val powerUps = remember { mutableStateListOf<PowerUp>() }
    val explosions = remember { mutableStateListOf<PaintExplosion>() }
    val scores = remember { mutableStateListOf(0, 0, 0, 0) }

    fun resetGame() {
        gridState.clear()
        gridState.addAll(List(gridRows * gridCols) { -1 })
        vehicles[0] = Vehicle(PlayerType.PLAYER, 150f, 200f, 0f)
        vehicles[1] = Vehicle(PlayerType.BOT_MAGENTA, 850f, 200f, PI.toFloat())
        vehicles[2] = Vehicle(PlayerType.BOT_LIME, 150f, 1300f, 0f)
        vehicles[3] = Vehicle(PlayerType.BOT_ORANGE, 850f, 1300f, PI.toFloat())
        powerUps.clear()
        explosions.clear()
        scores.fill(0)
        timeRemaining = 90
        gameMode = GameMode.PLAYING
    }

    // Coroutine Game Loop (60 FPS & 1s Timer)
    LaunchedEffect(gameMode) {
        if (gameMode == GameMode.PLAYING) {
            var lastTimerTick = System.currentTimeMillis()
            var lastPowerUpSpawn = System.currentTimeMillis()

            while (isActive && gameMode == GameMode.PLAYING) {
                val now = System.currentTimeMillis()

                // 1. Timer Countdown
                if (now - lastTimerTick >= 1000) {
                    timeRemaining--
                    lastTimerTick = now

                    // Countdown effects on status
                    vehicles.forEach { v ->
                        if (v.freezeTimer > 0) v.freezeTimer--
                        if (v.speedBoostTimer > 0) v.speedBoostTimer--
                    }

                    if (timeRemaining <= 0) {
                        gameMode = GameMode.GAME_OVER
                        break
                    }
                }

                // 2. Spawn Power-ups (Max 3 on field, every 6 seconds)
                if (now - lastPowerUpSpawn >= 6000 && powerUps.size < 3) {
                    powerUps.add(
                        PowerUp(
                            x = Random.nextFloat() * (arenaWidth - 100f) + 50f,
                            y = Random.nextFloat() * (arenaHeight - 100f) + 50f,
                            type = PowerUpType.entries.random()
                        )
                    )
                    lastPowerUpSpawn = now
                }

                // 3. Update Explosions
                explosions.forEach { exp ->
                    exp.radius += 8f
                    exp.alpha = max(0f, 1f - (exp.radius / exp.maxRadius))
                }
                explosions.removeAll { it.alpha <= 0f }

                // 4. Update Player & Bot Movements
                vehicles.forEachIndexed { index, v ->
                    if (v.freezeTimer > 0) return@forEachIndexed

                    // Determine speed based on boost status
                    val currentSpeed = if (v.speedBoostTimer > 0) 10f else 5.5f

                    if (index == 0) {
                        // Human Player Movement via Joystick
                        if (isDraggingJoystick && joystickOffset != Offset.Zero) {
                            v.angle = atan2(joystickOffset.y, joystickOffset.x)
                            v.x = (v.x + cos(v.angle) * currentSpeed).coerceIn(20f, arenaWidth - 20f)
                            v.y = (v.y + sin(v.angle) * currentSpeed).coerceIn(20f, arenaHeight - 20f)
                        }
                    } else {
                        // AI Bot Behavior
                        var targetX = v.lastTargetX
                        var targetY = v.lastTargetY

                        // Change target toward nearest power-up or unpainted cluster
                        val nearestPowerUp = powerUps.minByOrNull { hypot(it.x - v.x, it.y - v.y) }
                        if (nearestPowerUp != null && hypot(nearestPowerUp.x - v.x, nearestPowerUp.y - v.y) < 400f) {
                            targetX = nearestPowerUp.x
                            targetY = nearestPowerUp.y
                        } else if (Random.nextFloat() < 0.03f || hypot(targetX - v.x, targetY - v.y) < 50f) {
                            targetX = Random.nextFloat() * (arenaWidth - 100f) + 50f
                            targetY = Random.nextFloat() * (arenaHeight - 100f) + 50f
                        }

                        v.lastTargetX = targetX
                        v.lastTargetY = targetY

                        val targetAngle = atan2(targetY - v.y, targetX - v.x)
                        // Smooth steering
                        var angleDiff = targetAngle - v.angle
                        while (angleDiff < -PI) angleDiff += (2 * PI).toFloat()
                        while (angleDiff > PI) angleDiff -= (2 * PI).toFloat()
                        v.angle += angleDiff.coerceIn(-0.15f, 0.15f)

                        v.x = (v.x + cos(v.angle) * currentSpeed).coerceIn(20f, arenaWidth - 20f)
                        v.y = (v.y + sin(v.angle) * currentSpeed).coerceIn(20f, arenaHeight - 20f)
                    }

                    // Paint current cell
                    val cellX = (v.x / (arenaWidth / gridCols)).toInt().coerceIn(0, gridCols - 1)
                    val cellY = (v.y / (arenaHeight / gridRows)).toInt().coerceIn(0, gridRows - 1)
                    gridState[cellY * gridCols + cellX] = index

                    // Power-up Collision Check
                    val collidedPowerUp = powerUps.find { hypot(it.x - v.x, it.y - v.y) < 35f }
                    if (collidedPowerUp != null) {
                        powerUps.remove(collidedPowerUp)
                        when (collidedPowerUp.type) {
                            PowerUpType.PAINT_BOMB -> {
                                explosions.add(PaintExplosion(v.x, v.y, v.type.color, 15f))
                                // Paint 5x5 area around vehicle
                                val blastCellX = (v.x / (arenaWidth / gridCols)).toInt()
                                val blastCellY = (v.y / (arenaHeight / gridRows)).toInt()
                                for (dy in -2..2) {
                                    for (dx in -2..2) {
                                        val nx = blastCellX + dx
                                        val ny = blastCellY + dy
                                        if (nx in 0 until gridCols && ny in 0 until gridRows) {
                                            gridState[ny * gridCols + nx] = index
                                        }
                                    }
                                }
                            }
                            PowerUpType.SPEED_BOOST -> {
                                v.speedBoostTimer = 5
                            }
                            PowerUpType.FREEZE -> {
                                // Freeze all other players
                                vehicles.forEachIndexed { oIdx, other ->
                                    if (oIdx != index) other.freezeTimer = 3
                                }
                            }
                        }
                    }
                }

                // Update score counts
                val counts = IntArray(4) { 0 }
                gridState.forEach { if (it in 0..3) counts[it]++ }
                for (i in 0..3) {
                    scores[i] = ((counts[i].toFloat() / (gridRows * gridCols)) * 100).toInt()
                }

                delay(16) // ~60 FPS
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (gameMode) {
            GameMode.MENU -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF090A10))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "NEON TURF",
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF00E5FF),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "SHORT BREAK • FAST PACED",
                        fontSize = 14.sp,
                        color = Color(0xFFFF007F),
                        modifier = Modifier.padding(bottom = 40.dp)
                    )

                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF131622)),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Text("HOW TO PLAY", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("• Drag the joystick to steer your Cyan vehicle.", color = Color.LightGray, fontSize = 13.sp)
                            Text("• Paint the most grid territory to win!", color = Color.LightGray, fontSize = 13.sp)
                            Text("• Grab Power-Ups: Paint Bomb, Speed, Freeze.", color = Color.LightGray, fontSize = 13.sp)
                            Text("• Round length: 90 seconds.", color = Color.LightGray, fontSize = 13.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(40.dp))

                    Button(
                        onClick = { resetGame() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.width(220.dp).height(56.dp)
                    ) {
                        Text("PLAY SOLO (vs BOTS)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                }
            }

            GameMode.PLAYING -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Render Arena Canvas
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { isDraggingJoystick = true },
                                    onDragEnd = {
                                        isDraggingJoystick = false
                                        joystickOffset = Offset.Zero
                                    },
                                    onDragCancel = {
                                        isDraggingJoystick = false
                                        joystickOffset = Offset.Zero
                                    },
                                    onDrag = { _, dragAmount ->
                                        joystickOffset = Offset(
                                            (joystickOffset.x + dragAmount.x).coerceIn(-100f, 100f),
                                            (joystickOffset.y + dragAmount.y).coerceIn(-100f, 100f)
                                        )
                                    }
                                )
                            }
                    ) {
                        val scaleX = size.width / arenaWidth
                        val scaleY = size.height / arenaHeight
                        val cellW = (arenaWidth / gridCols) * scaleX
                        val cellH = (arenaHeight / gridRows) * scaleY

                        // 1. Draw Grid Cells & Paint
                        for (r in 0 until gridRows) {
                            for (c in 0 until gridCols) {
                                val owner = gridState[r * gridCols + c]
                                val x = c * cellW
                                val y = r * cellH
                                if (owner != -1) {
                                    val baseColor = vehicles[owner].type.color
                                    drawRect(
                                        color = baseColor.copy(alpha = 0.45f),
                                        topLeft = Offset(x, y),
                                        size = Size(cellW - 0.5f, cellH - 0.5f)
                                    )
                                } else {
                                    drawRect(
                                        color = Color(0xFF10121D),
                                        topLeft = Offset(x, y),
                                        size = Size(cellW - 0.5f, cellH - 0.5f)
                                    )
                                }
                            }
                        }

                        // Grid Lines
                        for (r in 0..gridRows) {
                            drawLine(Color(0xFF1E2235), Offset(0f, r * cellH), Offset(size.width, r * cellH), 1f)
                        }
                        for (c in 0..gridCols) {
                            drawLine(Color(0xFF1E2235), Offset(c * cellW, 0f), Offset(c * cellW, size.height), 1f)
                        }

                        // 2. Draw Power-Ups
                        powerUps.forEach { p ->
                            val px = p.x * scaleX
                            val py = p.y * scaleY
                            val color = when (p.type) {
                                PowerUpType.PAINT_BOMB -> Color(0xFFFF007F)
                                PowerUpType.SPEED_BOOST -> Color(0xFFFFCC00)
                                PowerUpType.FREEZE -> Color(0xFF00E5FF)
                            }
                            drawCircle(color, 18f * scaleX, Offset(px, py))
                            drawCircle(color.copy(alpha = 0.3f), (28f + sin(System.currentTimeMillis() * 0.01f) * 6f) * scaleX, Offset(px, py))
                        }

                        // 3. Draw Paint Explosions
                        explosions.forEach { exp ->
                            drawCircle(
                                color = exp.color.copy(alpha = exp.alpha),
                                radius = exp.radius * scaleX,
                                center = Offset(exp.x * scaleX, exp.y * scaleY),
                                style = Stroke(width = 8f)
                            )
                        }

                        // 4. Draw Vehicles
                        vehicles.forEach { v ->
                            val vx = v.x * scaleX
                            val vy = v.y * scaleY

                            // Status Ring (Freeze/Boost)
                            if (v.freezeTimer > 0) {
                                drawCircle(Color(0xFF00E5FF), 28f * scaleX, Offset(vx, vy), style = Stroke(4f))
                            } else if (v.speedBoostTimer > 0) {
                                drawCircle(Color(0xFFFFCC00), 26f * scaleX, Offset(vx, vy), style = Stroke(4f))
                            }

                            // Vehicle shape
                            val path = Path().apply {
                                moveTo(vx + cos(v.angle) * 22f * scaleX, vy + sin(v.angle) * 22f * scaleX)
                                lineTo(vx + cos(v.angle + 2.4f) * 15f * scaleX, vy + sin(v.angle + 2.4f) * 15f * scaleX)
                                lineTo(vx + cos(v.angle + PI.toFloat()) * 8f * scaleX, vy + sin(v.angle + PI.toFloat()) * 8f * scaleX)
                                lineTo(vx + cos(v.angle - 2.4f) * 15f * scaleX, vy + sin(v.angle - 2.4f) * 15f * scaleX)
                                close()
                            }
                            drawPath(path, v.type.color)
                            drawCircle(Color.White, 5f * scaleX, Offset(vx + cos(v.angle) * 12f * scaleX, vy + sin(v.angle) * 12f * scaleX))
                        }
                    }

                    // Scoreboard & Timer Overlay
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp, start = 16.dp, end = 16.dp)
                            .background(Color(0xCC07080D), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("TIME: ${timeRemaining}s", color = Color(0xFFFFCC00), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            scores.forEachIndexed { i, s ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .background(vehicles[i].type.color, RoundedCornerShape(3.dp))
                                    )
                                    Text("$s%", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Virtual On-Screen Joystick
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 60.dp)
                            .size(120.dp)
                            .background(Color(0x33FFFFFF), RoundedCornerShape(60.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .offset(joystickOffset.x.dp / 3, joystickOffset.y.dp / 3)
                                .size(50.dp)
                                .background(Color(0xFF00E5FF), RoundedCornerShape(25.dp))
                        )
                    }
                }
            }

            GameMode.GAME_OVER -> {
                val sortedResults = vehicles.indices.sortedByDescending { scores[it] }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF090A10))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "MATCH OVER",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFF007F)
                    )
                    Spacer(modifier = Modifier.height(24.dp))

                    Card(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF131622)),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            sortedResults.forEachIndexed { rank, idx ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "#${rank + 1} ${vehicles[idx].type.label}",
                                        color = vehicles[idx].type.color,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                    Text(
                                        text = "${scores[idx]}% TURF",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(30.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Button(
                            onClick = { resetGame() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("PLAY AGAIN", color = Color.Black, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { gameMode = GameMode.MENU },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF212638)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("MAIN MENU", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

