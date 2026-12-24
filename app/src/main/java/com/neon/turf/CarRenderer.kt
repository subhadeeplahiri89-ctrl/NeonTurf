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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// ------------------------------------------------------------
// FULL ARENA CANVAS RENDERER
// ------------------------------------------------------------

fun DrawScope.drawArenaFull(
    arena: ArenaSimulation,
    textMeasurer: TextMeasurer,
    textCache: MutableMap<String, TextLayoutResult>,
    showPlayerMarkers: Boolean,
    joystickActive: Boolean,
    joystickVec: Offset,
    dimFactor: Float
) {
    if (textCache.size > 48) {
        textCache.clear()
    }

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
            val localCar = arena.vehicles.firstOrNull { it.isLocalHuman }
            if (localCar != null && showPlayerMarkers) {
                for (p in arena.powerUps) {
                    if (p.pulledByPlayer) {
                        drawLine(
                            color = p.type.accent.copy(alpha = 0.65f),
                            start = Offset(localCar.x, localCar.y),
                            end = Offset(p.x, p.y),
                            strokeWidth = 4f,
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(12f, 10f),
                                arena.simTime * 70f
                            )
                        )
                    }
                }
            }

            // Power-Up pickups
            for (p in arena.powerUps) {
                drawPowerUpItem(p, arena.simTime)
            }

            // Expanding blast / EMP shockwaves
            for (s in arena.shockwaves) {
                drawCircle(
                    color = s.color.copy(alpha = s.alpha * 0.85f),
                    radius = s.radius,
                    center = Offset(s.x, s.y),
                    style = Stroke(width = s.thickness * (0.4f + s.alpha * 0.6f))
                )
            }

            // Exhaust sparks & paint droplets
            for (pt in arena.particles) {
                val a = (pt.life / pt.maxLife).coerceIn(0f, 1f)
                drawCircle(
                    color = pt.color.copy(alpha = a),
                    radius = pt.size * (0.4f + a * 0.6f),
                    center = Offset(pt.x, pt.y)
                )
            }

            // Player spotlight ring & steering arrow underneath cars
            if (showPlayerMarkers && localCar != null) {
                val pulse = 1f + sin(arena.simTime * 7f) * 0.08f
                val ringRadius = if (arena.countdownRemaining > 0f) {
                    76f + (arena.countdownRemaining / COUNTDOWN_SEC) * 95f
                } else {
                    68f * pulse
                }
                drawCircle(
                    color = localCar.color.primary.copy(alpha = 0.22f),
                    radius = ringRadius + 10f,
                    center = Offset(localCar.x, localCar.y)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = ringRadius,
                    center = Offset(localCar.x, localCar.y),
                    style = Stroke(
                        width = 5f,
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(22f, 12f),
                            arena.simTime * 45f
                        )
                    )
                )

                // Direction chevron ahead of car while dragging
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

            // Draw all 4 detailed top-down cars (local player drawn last so always on top)
            val drawOrder = arena.vehicles.sortedBy { if (it.isLocalHuman) 1 else 0 }
            for (v in drawOrder) {
                val carScale = if (v.isLocalHuman) 1.08f else 0.98f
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
                    if (v.isLocalHuman) {
                        // Leader Crown sits above YOU badge
                        if (v.id == arena.leaderId) {
                            drawCrown(v.x, v.y - 108f)
                        }
                        drawPlayerBadge(
                            cx = v.x,
                            bottomY = v.y - 54f,
                            label = "YOU",
                            borderColor = v.color.primary,
                            textMeasurer = textMeasurer,
                            textCache = textCache
                        )
                    } else {
                        // Show rival / friend nicknames cleanly above every other car
                        val rivalLabel = v.displayName.trim().take(11).ifEmpty { "Racer" }
                        if (v.id == arena.leaderId) {
                            drawCrown(v.x, v.y - 98f)
                        }
                        drawRivalNicknameBadge(
                            cx = v.x,
                            bottomY = v.y - 49f,
                            label = rivalLabel,
                            color = v.color,
                            textMeasurer = textMeasurer,
                            textCache = textCache
                        )
                    }
                }
            }

            // Floating Action Callouts ("BOOM!", "NITRO!", "FREEZE!", "MEGA PAINT!")
            for (ft in arena.popups) {
                val alpha = (ft.life / ft.maxLife).coerceIn(0f, 1f)
                val key = "POP_${ft.text}"
                val layout = textCache.getOrPut(key) {
                    textMeasurer.measure(
                        text = ft.text,
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Black
                        ),
                        maxLines = 1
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

private fun DrawScope.drawPlayerBadge(
    cx: Float,
    bottomY: Float,
    label: String,
    borderColor: Color,
    textMeasurer: TextMeasurer,
    textCache: MutableMap<String, TextLayoutResult>
) {
    val layout = textCache.getOrPut("SELF_$label") {
        textMeasurer.measure(
            text = label,
            style = TextStyle(
                color = Color(0xFF040710),
                fontSize = 20.sp,
                fontWeight = FontWeight.Black
            ),
            maxLines = 1
        )
    }
    val pillW = layout.size.width + 26f
    val pillH = layout.size.height + 8f
    val pillLeft = (cx - pillW / 2f).coerceIn(10f, ARENA_W - pillW - 10f)
    val pillTop = (bottomY - pillH - 10f).coerceAtLeast(10f)

    drawRoundRect(
        color = Color.White,
        topLeft = Offset(pillLeft, pillTop),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(18f, 18f)
    )
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(pillLeft, pillTop),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(18f, 18f),
        style = Stroke(width = 3.2f)
    )
    val pointerX = cx.coerceIn(pillLeft + 14f, pillLeft + pillW - 14f)
    val pointer = Path().apply {
        moveTo(pointerX - 9f, pillTop + pillH - 1f)
        lineTo(pointerX + 9f, pillTop + pillH - 1f)
        lineTo(pointerX, pillTop + pillH + 11f)
        close()
    }
    drawPath(pointer, Color.White)
    drawText(
        textLayoutResult = layout,
        topLeft = Offset(pillLeft + (pillW - layout.size.width) / 2f, pillTop + 4f)
    )
}

private fun DrawScope.drawRivalNicknameBadge(
    cx: Float,
    bottomY: Float,
    label: String,
    color: CarColor,
    textMeasurer: TextMeasurer,
    textCache: MutableMap<String, TextLayoutResult>
) {
    val layout = textCache.getOrPut("RIVAL_$label") {
        textMeasurer.measure(
            text = label,
            style = TextStyle(
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            ),
            maxLines = 1
        )
    }
    val pillW = layout.size.width + 22f
    val pillH = layout.size.height + 6f
    val pillLeft = (cx - pillW / 2f).coerceIn(10f, ARENA_W - pillW - 10f)
    val pillTop = (bottomY - pillH - 6f).coerceAtLeast(10f)

    drawRoundRect(
        color = Color(0xD80A1022),
        topLeft = Offset(pillLeft, pillTop),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(14f, 14f)
    )
    drawRoundRect(
        color = color.primary.copy(alpha = 0.88f),
        topLeft = Offset(pillLeft, pillTop),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(14f, 14f),
        style = Stroke(width = 2.4f)
    )
    drawText(
        textLayoutResult = layout,
        color = color.bright,
        topLeft = Offset(pillLeft + (pillW - layout.size.width) / 2f, pillTop + 3f)
    )
}

private fun DrawScope.drawCyberArenaFrame(time: Float) {
    drawRoundRect(
        color = Color(0xFF0B0F1F),
        topLeft = Offset(0f, 0f),
        size = Size(ARENA_W, ARENA_H),
        cornerRadius = CornerRadius(24f, 24f)
    )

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

            val ownerCar = if (owner in 0..3) arena.vehicles.getOrNull(owner) else null
            if (ownerCar == null) {
                drawRoundRect(
                    color = Color(0xFF11172B),
                    topLeft = Offset(x, y),
                    size = Size(w, h),
                    cornerRadius = cr
                )
            } else {
                val cc = ownerCar.color
                drawRoundRect(
                    color = cc.primary.copy(alpha = 0.62f * dimFactor),
                    topLeft = Offset(x, y),
                    size = Size(w, h),
                    cornerRadius = cr
                )
                drawRoundRect(
                    color = cc.bright.copy(alpha = 0.28f * dimFactor),
                    topLeft = Offset(x + 4f, y + 4f),
                    size = Size(w - 8f, (h - 8f) * 0.42f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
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

    when (p.type) {
        PowerUpType.PAINT_BOMB -> {
            drawCircle(color = p.type.accent, radius = 11f, center = Offset(cx, cy + 3f))
            drawLine(
                color = Color.White,
                start = Offset(cx + 5f, cy - 6f),
                end = Offset(cx + 12f, cy - 15f),
                strokeWidth = 4f,
                cap = StrokeCap.Round
            )
            drawCircle(color = Color(0xFFFFD000), radius = 4.5f, center = Offset(cx + 13f, cy - 16f))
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
            drawCircle(color = Color.White, radius = 5f, center = Offset(cx, cy))
        }
        PowerUpType.MEGA_PAINT -> {
            drawRoundRect(
                color = p.type.accent,
                topLeft = Offset(cx - 13f, cy - 11f),
                size = Size(26f, 12f),
                cornerRadius = CornerRadius(4f, 4f)
            )
            drawLine(
                color = p.type.accent,
                start = Offset(cx, cy + 2f),
                end = Offset(cx, cy + 16f),
                strokeWidth = 5f,
                cap = StrokeCap.Round
            )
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

// ------------------------------------------------------------
// SHOWROOM & 360° TURNTABLE HELPERS
// ------------------------------------------------------------

fun DrawScope.drawTurntableRing(
    cx: Float,
    cy: Float,
    radius: Float,
    angleRad: Float,
    accent: Color
) {
    // Base orbit track
    drawCircle(
        color = accent.copy(alpha = 0.2f),
        radius = radius,
        center = Offset(cx, cy),
        style = Stroke(width = 3f)
    )

    // 24 compass tick marks (360° / 15° steps)
    for (i in 0 until 24) {
        val a = i * (PI.toFloat() / 12f)
        val major = i % 3 == 0
        val innerR = radius - (if (major) 15f else 8f)
        val outerR = radius + (if (major) 4f else 0f)
        drawLine(
            color = if (major) accent.copy(alpha = 0.72f) else Color(0xFF39466E),
            start = Offset(cx + cos(a) * innerR, cy + sin(a) * innerR),
            end = Offset(cx + cos(a) * outerR, cy + sin(a) * outerR),
            strokeWidth = if (major) 3f else 1.5f,
            cap = StrokeCap.Round
        )
    }

    // Highlighted arc showing live spin orientation
    val deg = angleRad * 180f / PI.toFloat()
    drawArc(
        color = accent,
        startAngle = deg - 32f,
        sweepAngle = 64f,
        useCenter = false,
        topLeft = Offset(cx - radius, cy - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = 4.5f, cap = StrokeCap.Round)
    )

    // Glowing indicator node at car nose heading
    val beadX = cx + cos(angleRad) * radius
    val beadY = cy + sin(angleRad) * radius
    drawCircle(color = accent.copy(alpha = 0.4f), radius = 11f, center = Offset(beadX, beadY))
    drawCircle(color = Color.White, radius = 5.5f, center = Offset(beadX, beadY))
}

fun DrawScope.drawCarShowcase(
    cx: Float,
    cy: Float,
    angle: Float,
    carScale: Float,
    design: CarDesign,
    color: CarColor,
    sticker: CarSticker,
    time: Float,
    showExhaust: Boolean = true
) {
    translate(left = cx, top = cy) {
        rotate(degrees = angle * 180f / PI.toFloat(), pivot = Offset.Zero) {
            scale(scaleX = carScale, scaleY = carScale, pivot = Offset.Zero) {
                drawNeonCar(
                    design = design,
                    color = color,
                    sticker = sticker,
                    steer = sin(time * 2.2f) * 0.16f,
                    boosting = showExhaust,
                    mega = false,
                    frozen = false,
                    time = time
                )
            }
        }
    }
}

// ------------------------------------------------------------
// HIGH-DETAIL TOP-DOWN CAR + STICKERS
// ------------------------------------------------------------

/**
 * Draws a top-down cyberpunk sports car facing RIGHT (+X), centered at (0, 0).
 * Approximate footprint: ~100 units long x ~56 units wide.
 */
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
        drawCircle(color = Color(0x8800F59B), radius = 16f, center = Offset(-16f, -34f))
        drawCircle(color = Color(0x8800F59B), radius = 16f, center = Offset(-16f, 34f))
    }

    // 5. Four Wheels (front wheels angle visibly with steering)
    val tireColor = Color(0xFF141822)
    val rimColor = color.bright.copy(alpha = 0.65f)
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

    // 6. Sculpted Body Chassis by Selected Car Design
    val bodyPath = Path().apply {
        when (design) {
            CarDesign.APEX_GT -> {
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

    // 7. Design-specific base livery details
    when (design) {
        CarDesign.APEX_GT -> {
            drawRect(Color.White.copy(alpha = 0.78f), Offset(-42f, -7f), Size(86f, 4.2f))
            drawRect(Color.White.copy(alpha = 0.78f), Offset(-42f, 2.8f), Size(86f, 4.2f))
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

    // 8. Cockpit Windshield, Roof & Rear Glass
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
    drawRoundRect(
        color = color.dark,
        topLeft = Offset(-12f, -11f),
        size = Size(20f, 22f),
        cornerRadius = CornerRadius(5f, 5f)
    )
    drawLine(Color(0xAAFFFFFF), Offset(15f, -11f), Offset(21f, 3f), 3.2f, StrokeCap.Round)
    drawLine(Color(0x66FFFFFF), Offset(10f, -12f), Offset(16f, -1f), 1.8f, StrokeCap.Round)

    // 9. Equipped Sticker / Decal (drawn cleanly over hood/fenders/roof)
    if (sticker != CarSticker.NONE) {
        drawCarSticker(sticker, color)
    }

    // 10. Rear Spoiler / Aero Wing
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

    // 11. Crisp LED Headlights & Crimson Tail Light Bar
    drawRoundRect(Color.White, Offset(40f, -18f), Size(6f, 8f), CornerRadius(2f, 2f))
    drawRoundRect(Color.White, Offset(40f, 10f), Size(6f, 8f), CornerRadius(2f, 2f))
    drawRoundRect(Color(0xFFFF1744), Offset(-48f, -18f), Size(4f, 11f), CornerRadius(2f, 2f))
    drawRoundRect(Color(0xFFFF1744), Offset(-48f, 7f), Size(4f, 11f), CornerRadius(2f, 2f))

    // 12. Status Rings (Freeze / Nitro Boost)
    if (frozen) {
        drawCircle(color = Color(0x558CFFFF), radius = 52f, center = Offset.Zero)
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

private fun DrawScope.drawCarSticker(sticker: CarSticker, color: CarColor) {
    when (sticker) {
        CarSticker.NONE -> Unit

        CarSticker.BOLT -> {
            // Twin gold lightning bolts across hood & roof badge
            val hoodBolt = Path().apply {
                moveTo(43f, -2f)
                lineTo(35f, -10f)
                lineTo(35f, -3f)
                lineTo(27f, 2f)
                lineTo(34f, 10f)
                lineTo(34f, 3f)
                close()
            }
            drawPath(hoodBolt, Color(0xFFFFD000))
            drawPath(hoodBolt, Color.White, style = Stroke(width = 1.4f))

            // Side fender mini bolts
            for (sy in listOf(-1f, 1f)) {
                val side = Path().apply {
                    moveTo(16f, 20f * sy)
                    lineTo(8f, 16f * sy)
                    lineTo(10f, 19f * sy)
                    lineTo(2f, 18f * sy)
                    lineTo(9f, 22f * sy)
                    close()
                }
                drawPath(side, Color(0xFFFFF08A))
            }
        }

        CarSticker.FLAME -> {
            // Sweeping orange-to-yellow flames licking back from front fenders
            for (sy in listOf(-1f, 1f)) {
                val outer = Path().apply {
                    moveTo(39f, 9f * sy)
                    cubicTo(30f, 15f * sy, 22f, 11f * sy, 10f, 18f * sy)
                    cubicTo(19f, 19f * sy, 25f, 22f * sy, 8f, 24f * sy)
                    cubicTo(22f, 23f * sy, 32f, 19f * sy, 39f, 14f * sy)
                    close()
                }
                drawPath(outer, Color(0xFFFF5722))

                val inner = Path().apply {
                    moveTo(36f, 11f * sy)
                    lineTo(22f, 17f * sy)
                    lineTo(19f, 21f * sy)
                    lineTo(35f, 14f * sy)
                    close()
                }
                drawPath(inner, Color(0xFFFFEB3B))
            }
        }

        CarSticker.STAR -> {
            // Rally star on hood + crisp smaller star on roof
            drawStarDecal(cx = 34f, cy = 0f, outerR = 8.5f, innerR = 3.8f, fill = Color.White, rim = Color(0xFFFFD000))
            drawStarDecal(cx = -2f, cy = 0f, outerR = 7.2f, innerR = 3.2f, fill = Color(0xFFFFD000), rim = Color.White)
        }

        CarSticker.CHECKER -> {
            // Checkered finish line across front hood + rear deck
            val sq = 4.2f
            for (row in 0..1) {
                for (col in 0..6) {
                    val isWhite = (row + col) % 2 == 0
                    val x = 28f + row * sq
                    val y = -14.7f + col * sq
                    drawRect(
                        color = if (isWhite) Color.White else Color(0xFF10131C),
                        topLeft = Offset(x, y),
                        size = Size(sq, sq)
                    )
                }
            }
            for (row in 0..1) {
                for (col in 0..5) {
                    val isWhite = (row + col) % 2 == 1
                    val x = -40f + row * sq
                    val y = -12.6f + col * sq
                    drawRect(
                        color = if (isWhite) Color.White else Color(0xFF10131C),
                        topLeft = Offset(x, y),
                        size = Size(sq, sq)
                    )
                }
            }
        }

        CarSticker.SHARK -> {
            // Fierce white jaw teeth along both front side fenders
            for (sy in listOf(-1f, 1f)) {
                val jaw = Path().apply {
                    moveTo(42f, 10f * sy)
                    lineTo(25f, 17f * sy)
                    lineTo(26f, 22f * sy)
                    lineTo(42f, 14f * sy)
                    close()
                }
                drawPath(jaw, Color(0xFFB71C1C))
                drawPath(jaw, Color.White, style = Stroke(width = 1.2f))

                for (tx in listOf(38f, 34f, 30f)) {
                    val tooth = Path().apply {
                        moveTo(tx, 12f * sy)
                        lineTo(tx - 2f, 17.5f * sy)
                        lineTo(tx - 4f, 13.5f * sy)
                        close()
                    }
                    drawPath(tooth, Color.White)
                }
                // Slanted menacing eye
                drawCircle(color = Color.White, radius = 2.4f, center = Offset(32f, 9f * sy))
                drawCircle(color = Color(0xFF0A0D18), radius = 1.1f, center = Offset(33f, 9f * sy))
            }
        }

        CarSticker.SKULL -> {
            // High-contrast phantom skull crest centered on the dark roof
            drawCircle(color = Color.White, radius = 6.8f, center = Offset(-0.5f, 0f))
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(-9.5f, -4.2f),
                size = Size(7f, 8.4f),
                cornerRadius = CornerRadius(2f, 2f)
            )
            // Eye sockets (angled toward car nose +X)
            drawOval(color = Color(0xFF090C18), topLeft = Offset(-2.5f, -4.6f), size = Size(3.6f, 3f))
            drawOval(color = Color(0xFF090C18), topLeft = Offset(-2.5f, 1.6f), size = Size(3.6f, 3f))
            // Glowing pupil pinpoint matching car accent
            drawCircle(color = color.primary, radius = 0.9f, center = Offset(-0.6f, -3.1f))
            drawCircle(color = color.primary, radius = 0.9f, center = Offset(-0.6f, 3.1f))
            // Teeth slits on jaw
            drawLine(Color(0xFF090C18), Offset(-9f, -1.8f), Offset(-6f, -1.8f), 1.1f)
            drawLine(Color(0xFF090C18), Offset(-9f, 0f), Offset(-6f, 0f), 1.1f)
            drawLine(Color(0xFF090C18), Offset(-9f, 1.8f), Offset(-6f, 1.8f), 1.1f)
        }

        CarSticker.CROSSHAIR -> {
            // Tactical neon target reticle on front hood + mini tick on roof
            val hx = 34f
            drawCircle(
                color = Color(0xFF00F59B),
                radius = 7.5f,
                center = Offset(hx, 0f),
                style = Stroke(width = 1.9f)
            )
            drawCircle(color = Color.White, radius = 2.2f, center = Offset(hx, 0f))
            drawLine(Color.White, Offset(hx - 10.5f, 0f), Offset(hx - 5f, 0f), 1.7f, StrokeCap.Round)
            drawLine(Color.White, Offset(hx + 5f, 0f), Offset(hx + 10.5f, 0f), 1.7f, StrokeCap.Round)
            drawLine(Color.White, Offset(hx, -10.5f), Offset(hx, -5f), 1.7f, StrokeCap.Round)
            drawLine(Color.White, Offset(hx, 5f), Offset(hx, 10.5f), 1.7f, StrokeCap.Round)

            drawCircle(
                color = Color(0xFF00F59B),
                radius = 5.8f,
                center = Offset(-2f, 0f),
                style = Stroke(width = 1.5f)
            )
        }
    }
}

private fun DrawScope.drawStarDecal(
    cx: Float,
    cy: Float,
    outerR: Float,
    innerR: Float,
    fill: Color,
    rim: Color
) {
    val path = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outerR else innerR
        val a = i * (PI.toFloat() / 5f)
        val px = cx + cos(a) * r
        val py = cy + sin(a) * r
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    drawPath(path, fill)
    drawPath(path, rim, style = Stroke(width = 1.4f))
}
