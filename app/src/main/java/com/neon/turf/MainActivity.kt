package com.neon.turf

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Patterns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

// ------------------------------------------------------------
// ACTIVITY ENTRY POINT
// ------------------------------------------------------------

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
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
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val saveManager = remember { SaveManager(context) }
    val audio = remember { SynthAudio() }
    val arena = remember { ArenaSimulation() }
    val nearby = remember { NearbyMultiplayer(context) }
    val nearbyState by nearby.state.collectAsState()

    var progress by remember { mutableStateOf(saveManager.load()) }
    var avatarBitmap by remember { mutableStateOf(AvatarStore.loadAvatarBitmap(context)) }
    val peerAvatars = remember { mutableStateMapOf<Int, Bitmap>() }

    var screen by remember {
        mutableStateOf(if (progress.profileCompleted) GameScreen.MENU else GameScreen.WELCOME)
    }
    var playMode by remember { mutableStateOf(PlayMode.SOLO) }
    var difficulty by remember { mutableStateOf(Difficulty.PRO) }
    var lastResult by remember { mutableStateOf<MatchResult?>(null) }
    var pendingNearbyAction by remember { mutableStateOf<String?>(null) }
    var permissionNotice by remember { mutableStateOf<String?>(null) }

    val currentProgress by rememberUpdatedState(progress)
    val currentDifficulty by rememberUpdatedState(difficulty)
    val currentScreen by rememberUpdatedState(screen)

    fun syncNearbyProfile(p: PlayerProgress) {
        nearby.updateLocalProfile(
            nickname = p.nickname,
            designId = p.selectedDesign.id,
            colorId = p.selectedColor.id,
            stickerId = p.selectedSticker.id,
            engineLv = p.upgradeEngine,
            widthLv = p.upgradeWidth,
            nitroLv = p.upgradeNitro,
            magnetLv = p.upgradeMagnet,
            avatarBytes = AvatarStore.loadAvatarBytesForNet(context)
        )
    }

    fun updateProgress(next: PlayerProgress) {
        progress = next
        saveManager.save(next)
        syncNearbyProfile(next)
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && AvatarStore.saveAvatarFromUri(context, uri)) {
            avatarBitmap = AvatarStore.loadAvatarBitmap(context)
            syncNearbyProfile(currentProgress)
            audio.playClick()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        val action = pendingNearbyAction
        pendingNearbyAction = null
        if (allGranted) {
            permissionNotice = null
            if (action == "HOST") {
                syncNearbyProfile(currentProgress)
                peerAvatars.clear()
                screen = GameScreen.LOBBY
                nearby.startHosting()
            } else if (action == "JOIN") {
                syncNearbyProfile(currentProgress)
                peerAvatars.clear()
                screen = GameScreen.LOBBY
                nearby.startDiscovery()
            }
        } else {
            permissionNotice = "Allow Nearby Wi-Fi & Bluetooth permissions to play locally."
        }
    }

    fun launchNearby(action: String) {
        audio.playClick()
        if (nearby.hasPermissions()) {
            permissionNotice = null
            syncNearbyProfile(currentProgress)
            peerAvatars.clear()
            screen = GameScreen.LOBBY
            if (action == "HOST") nearby.startHosting() else nearby.startDiscovery()
        } else {
            pendingNearbyAction = action
            permissionLauncher.launch(NearbyMultiplayer.requiredPermissions())
        }
    }

    fun startSoloRace() {
        audio.playClick()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        nearby.leaveSession()
        peerAvatars.clear()
        arena.reset(demo = false, progress = currentProgress, diff = currentDifficulty)
        screen = GameScreen.PLAYING
    }

    fun goHome(leaveNet: Boolean = true) {
        audio.playClick()
        if (leaveNet && (nearbyState.role != NetRole.NONE || nearbyState.phase != NetPhase.IDLE)) {
            nearby.leaveSession()
        }
        arena.reset(demo = true, progress = currentProgress, diff = currentDifficulty)
        screen = GameScreen.MENU
    }

    LaunchedEffect(progress.soundEnabled) {
        audio.enabled = progress.soundEnabled
    }

    LaunchedEffect(Unit) {
        syncNearbyProfile(progress)
        arena.reset(demo = true, progress = progress, diff = difficulty)
    }

    DisposableEffect(Unit) {
        val listener = object : NearbyGameListener {
            override fun onMatchStart(roster: List<PeerProfile>, mySlot: Int, roundSec: Float) {
                mainHandler.post {
                    val isHost = (mySlot == 0)
                    arena.reset(
                        demo = false,
                        progress = currentProgress,
                        diff = currentDifficulty,
                        multiplayerRoster = roster,
                        mySlot = mySlot,
                        hostAuthoritative = isHost,
                        roundSec = roundSec
                    )
                    audio.playCountdown(false)
                    screen = GameScreen.PLAYING
                }
            }

            override fun onClientInput(input: NetClientInput) {
                mainHandler.post {
                    if (currentScreen == GameScreen.PLAYING && arena.isMultiplayer && arena.isHostAuthoritative) {
                        arena.applyRemoteInput(input) { ev ->
                            nearby.broadcastEvent(NetGameEvent(ev.type, ev.slot, ev.x, ev.y))
                            if (ev.type == "FREEZE") audio.playFreeze()
                        }
                    }
                }
            }

            override fun onHostSnapshot(snapshot: NetSnapshot) {
                mainHandler.post {
                    if (currentScreen == GameScreen.PLAYING && arena.isMultiplayer && !arena.isHostAuthoritative) {
                        arena.applySnapshot(snapshot)
                    }
                }
            }

            override fun onGameEvent(event: NetGameEvent) {
                mainHandler.post {
                    if (currentScreen == GameScreen.PLAYING && arena.isMultiplayer && !arena.isHostAuthoritative) {
                        arena.applyRemoteEvent(event)
                        when (event.type) {
                            "BOOM" -> audio.playBomb()
                            "NITRO" -> if (event.slot == arena.localSlot) audio.playBoost()
                            "FREEZE" -> audio.playFreeze()
                            "MEGA" -> if (event.slot == arena.localSlot) audio.playMega()
                        }
                    }
                }
            }

            override fun onPeerAvatar(slot: Int, jpegBytes: ByteArray) {
                val bmp = AvatarStore.decodeAvatarBytes(jpegBytes) ?: return
                mainHandler.post {
                    peerAvatars[slot] = bmp
                }
            }
        }
        nearby.setListener(listener)
        onDispose {
            nearby.setListener(null)
            nearby.leaveSession()
            audio.release()
        }
    }

    when (screen) {
        GameScreen.WELCOME -> {
            WelcomeProfileScreen(
                progress = progress,
                avatarBitmap = avatarBitmap,
                onPickAvatar = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onClearAvatar = {
                    AvatarStore.clearAvatar(context)
                    avatarBitmap = null
                    syncNearbyProfile(progress)
                    audio.playClick()
                },
                onComplete = { updated ->
                    updateProgress(updated)
                    audio.playUpgrade()
                    arena.reset(demo = true, progress = updated, diff = difficulty)
                    screen = GameScreen.MENU
                },
                onCancel = if (progress.profileCompleted) {
                    { goHome(leaveNet = false) }
                } else null
            )
        }

        GameScreen.MENU -> {
            HomeScreen(
                arena = arena,
                progress = progress,
                avatarBitmap = avatarBitmap,
                playMode = playMode,
                difficulty = difficulty,
                permissionNotice = permissionNotice,
                onSelectMode = {
                    audio.playClick()
                    playMode = it
                },
                onSelectDifficulty = {
                    audio.playClick()
                    difficulty = it
                },
                onToggleSound = {
                    val toggled = progress.copy(soundEnabled = !progress.soundEnabled)
                    updateProgress(toggled)
                    if (toggled.soundEnabled) audio.playClick()
                },
                onEditProfile = {
                    audio.playClick()
                    screen = GameScreen.WELCOME
                },
                onRaceSolo = { startSoloRace() },
                onHostLocal = { launchNearby("HOST") },
                onJoinLocal = { launchNearby("JOIN") },
                onOpenGarage = {
                    audio.playClick()
                    screen = GameScreen.GARAGE
                }
            )
        }

        GameScreen.LOBBY -> {
            LobbyScreen(
                nearbyState = nearbyState,
                progress = progress,
                localAvatar = avatarBitmap,
                peerAvatars = peerAvatars,
                onJoinRoom = { endpointId ->
                    audio.playClick()
                    nearby.joinRoom(endpointId)
                },
                onRetryScan = {
                    audio.playClick()
                    nearby.startDiscovery()
                },
                onRetryHost = {
                    audio.playClick()
                    nearby.startHosting()
                },
                onToggleReady = { ready ->
                    audio.playClick()
                    nearby.setClientReady(ready)
                },
                onStartMatch = {
                    audio.playClick()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    nearby.broadcastMatchStart(ROUND_DURATION_SEC)
                },
                onLeave = { goHome(leaveNet = true) }
            )
        }

        GameScreen.GARAGE -> {
            GarageScreen(
                progress = progress,
                audio = audio,
                onUpdateProgress = { updateProgress(it) },
                onBack = { goHome(leaveNet = false) },
                onRace = {
                    playMode = PlayMode.SOLO
                    startSoloRace()
                }
            )
        }

        GameScreen.PLAYING -> {
            GamePlayScreen(
                arena = arena,
                progress = progress,
                nearby = nearby,
                audio = audio,
                onUpdateProgress = { updateProgress(it) },
                onExit = { goHome(leaveNet = true) },
                onMatchComplete = { result ->
                    val won = result.playerRank == 1
                    val updated = currentProgress.copy(
                        coins = currentProgress.coins + result.totalCoinsEarned,
                        matches = currentProgress.matches + 1,
                        wins = if (won) currentProgress.wins + 1 else currentProgress.wins,
                        streak = if (won) currentProgress.streak + 1 else 0,
                        bestTurf = max(currentProgress.bestTurf, result.playerTurfPercent)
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
                localAvatar = avatarBitmap,
                peerAvatars = peerAvatars,
                onPlayAgain = {
                    nearby.leaveSession()
                    startSoloRace()
                },
                onGarage = {
                    nearby.leaveSession()
                    audio.playClick()
                    screen = GameScreen.GARAGE
                },
                onHome = { goHome(leaveNet = true) }
            )
        }
    }
}

// ------------------------------------------------------------
// SHARED AVATAR & CHIP COMPONENTS
// ------------------------------------------------------------

@Composable
private fun AvatarCircle(
    bitmap: Bitmap?,
    name: String,
    borderColor: Color,
    size: Dp,
    onClick: (() -> Unit)? = null
) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "R"
    val baseMod = Modifier
        .size(size)
        .clip(CircleShape)
        .background(Color(0xFF131B33))
        .border(2.dp, borderColor, CircleShape)
    val finalMod = if (onClick != null) baseMod.clickable { onClick() } else baseMod

    Box(modifier = finalMod, contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = initial,
                color = borderColor,
                fontWeight = FontWeight.Black,
                fontSize = (size.value * 0.42f).sp
            )
        }
    }
}

@Composable
private fun ActionChip(
    label: String,
    bg: Color,
    fg: Color,
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null
) {
    var mod: Modifier = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(bg)
    if (borderColor != null) {
        mod = mod.border(1.dp, borderColor, RoundedCornerShape(10.dp))
    }
    if (onClick != null) {
        mod = mod.clickable { onClick() }
    }
    Box(
        modifier = mod.padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontWeight = FontWeight.Black,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

// ------------------------------------------------------------
// WELCOME / LOGIN / NICKNAME / AVATAR SCREEN
// ------------------------------------------------------------

@Composable
private fun WelcomeProfileScreen(
    progress: PlayerProgress,
    avatarBitmap: Bitmap?,
    onPickAvatar: () -> Unit,
    onClearAvatar: () -> Unit,
    onComplete: (PlayerProgress) -> Unit,
    onCancel: (() -> Unit)?
) {
    var useEmailAccount by remember { mutableStateOf(!progress.isGuest && progress.email.isNotEmpty()) }
    var nickname by remember { mutableStateOf(if (progress.profileCompleted) progress.nickname else "") }
    var email by remember { mutableStateOf(progress.email) }
    var password by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val accent = progress.selectedColor.primary
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = accent,
        unfocusedBorderColor = Color(0xFF2D395E),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedLabelColor = accent,
        unfocusedLabelColor = Color(0xFF93A1C7),
        cursorColor = accent,
        focusedContainerColor = Color(0xFF0D1326),
        unfocusedContainerColor = Color(0xFF0B1020)
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF080C1B), Color(0xFF060811), Color(0xFF090D1F))
                )
            )
            .systemBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (onCancel != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF141B30))
                            .border(1.dp, Color(0xFF2D3859), RoundedCornerShape(10.dp))
                            .clickable { onCancel() }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text("‹ BACK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            Text(
                text = "NEON TURF",
                fontSize = 40.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 3.sp,
                color = Color.White
            )
            Text(
                text = if (progress.profileCompleted) "EDIT RACER PROFILE" else "RACER SETUP",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                color = Color(0xFFFF4DA6)
            )

            Spacer(modifier = Modifier.height(18.dp))

            AvatarCircle(
                bitmap = avatarBitmap,
                name = nickname.ifBlank { "R" },
                borderColor = accent,
                size = 92.dp,
                onClick = onPickAvatar
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF131A30))
                        .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(50))
                        .clickable { onPickAvatar() }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (avatarBitmap == null) "ADD PHOTO" else "CHANGE PHOTO",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black
                    )
                }
                if (avatarBitmap != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF281322))
                            .border(1.dp, Color(0xFFFF4DA6).copy(alpha = 0.7f), RoundedCornerShape(50))
                            .clickable { onClearAvatar() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("REMOVE", color = Color(0xFFFF8BC6), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0E1426))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (!useEmailAccount) accent else Color.Transparent)
                        .clickable {
                            useEmailAccount = false
                            errorMsg = null
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "QUICK GUEST",
                        color = if (!useEmailAccount) Color(0xFF050811) else Color(0xFFA0AED0),
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (useEmailAccount) accent else Color.Transparent)
                        .clickable {
                            useEmailAccount = true
                            errorMsg = null
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "EMAIL LOGIN",
                        color = if (useEmailAccount) Color(0xFF050811) else Color(0xFFA0AED0),
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = nickname,
                onValueChange = {
                    if (it.length <= 14) {
                        nickname = it
                        errorMsg = null
                    }
                },
                label = { Text("Game Nickname (2–14 chars)") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )

            if (useEmailAccount) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        errorMsg = null
                    },
                    label = { Text("Email Address") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorMsg = null
                    },
                    label = { Text("Password (6+ chars)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Saved locally on this phone (SHA-256 hashed). Cloud sync unlocks in Online v3.2.",
                    color = Color(0xFF7D8CB0),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                )
            }

            if (errorMsg != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = errorMsg!!,
                    color = Color(0xFFFF6B81),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(progress.selectedColor.primary, progress.selectedColor.bright)))
                    .clickable {
                        val cleanName = nickname.trim()
                        if (cleanName.length < 2) {
                            errorMsg = "Enter a nickname (at least 2 characters)."
                            return@clickable
                        }
                        if (useEmailAccount) {
                            val cleanEmail = email.trim()
                            if (!Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
                                errorMsg = "Enter a valid email address."
                                return@clickable
                            }
                            val existingMatch = progress.email.equals(cleanEmail, ignoreCase = true) &&
                                progress.passwordHash.isNotEmpty() &&
                                progress.passwordSalt.isNotEmpty()

                            if (password.isEmpty() && existingMatch) {
                                onComplete(
                                    progress.copy(
                                        profileCompleted = true,
                                        nickname = cleanName,
                                        email = cleanEmail,
                                        isGuest = false
                                    )
                                )
                                return@clickable
                            }
                            if (password.length < 6) {
                                errorMsg = "Enter a password with at least 6 characters."
                                return@clickable
                            }
                            if (existingMatch) {
                                val attempt = PasswordHasher.hash(password, progress.passwordSalt)
                                if (attempt != progress.passwordHash) {
                                    errorMsg = "Incorrect password for this saved local account."
                                    return@clickable
                                }
                                onComplete(
                                    progress.copy(
                                        profileCompleted = true,
                                        nickname = cleanName,
                                        email = cleanEmail,
                                        isGuest = false
                                    )
                                )
                            } else {
                                val salt = PasswordHasher.newSalt()
                                val hashed = PasswordHasher.hash(password, salt)
                                onComplete(
                                    progress.copy(
                                        profileCompleted = true,
                                        nickname = cleanName,
                                        email = cleanEmail,
                                        isGuest = false,
                                        passwordSalt = salt,
                                        passwordHash = hashed
                                    )
                                )
                            }
                        } else {
                            onComplete(
                                progress.copy(
                                    profileCompleted = true,
                                    nickname = cleanName,
                                    isGuest = true
                                )
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (progress.profileCompleted) "SAVE PROFILE" else "ENTER NEON TURF",
                    color = Color(0xFF040710),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.2.sp
                )
            }
        }
    }
}

// ------------------------------------------------------------
// HOME SCREEN (LIVE DEMO + PROFILE + MODE & CONNECTIVITY PICKER)
// ------------------------------------------------------------

@Composable
private fun HomeScreen(
    arena: ArenaSimulation,
    progress: PlayerProgress,
    avatarBitmap: Bitmap?,
    playMode: PlayMode,
    difficulty: Difficulty,
    permissionNotice: String?,
    onSelectMode: (PlayMode) -> Unit,
    onSelectDifficulty: (Difficulty) -> Unit,
    onToggleSound: () -> Unit,
    onEditProfile: () -> Unit,
    onRaceSolo: () -> Unit,
    onHostLocal: () -> Unit,
    onJoinLocal: () -> Unit,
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
                arena.step(dt, localJoyActive = false, localJoyVec = Offset.Zero) {}
                frameTick++
            }
        }
    }

    val accent = progress.selectedColor.primary
    val canAfford = progress.canAffordAnything()

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF060811))) {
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
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xD8050712), Color(0x9E070A18), Color(0xEC050712))
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC0E1324))
                        .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(50))
                        .clickable { onEditProfile() }
                        .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AvatarCircle(
                        bitmap = avatarBitmap,
                        name = progress.nickname,
                        borderColor = accent,
                        size = 32.dp
                    )
                    Column {
                        Text(
                            text = progress.nickname,
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (progress.isGuest) "GUEST" else "PROFILE",
                            color = accent,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC0E1324))
                            .border(1.5.dp, Color(0xFFFFD000).copy(alpha = 0.7f), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFFD000))
                        )
                        Text(
                            text = "${progress.coins}",
                            color = Color(0xFFFFF08A),
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC0E1324))
                            .border(1.dp, Color(0xFF394466), RoundedCornerShape(50))
                            .clickable { onToggleSound() }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (progress.soundEnabled) "SFX" else "MUTE",
                            color = if (progress.soundEnabled) Color(0xFF8CFFFF) else Color(0xFF8B95B5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "NEON TURF",
                    fontSize = 46.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp,
                    color = accent.copy(alpha = 0.35f),
                    modifier = Modifier.offset(x = 3.dp, y = 3.dp)
                )
                Text(
                    text = "NEON TURF",
                    fontSize = 46.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp,
                    color = Color.White
                )
            }
            Text(
                text = "PAINT • DRIFT • DOMINATE",
                fontSize = 11.sp,
                letterSpacing = 3.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFF4DA6)
            )

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(175.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xCC0B1022), Color(0xE0070A16))))
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(
                            listOf(accent.copy(alpha = 0.85f), Color(0xFFFF1E8E).copy(alpha = 0.65f))
                        ),
                        shape = RoundedCornerShape(22.dp)
                    )
                    .clickable { onOpenGarage() }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f - 12f
                    val pulse = 1f + sin(showroomTime * 3f) * 0.05f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.28f), Color.Transparent),
                            center = Offset(cx, cy),
                            radius = 150f * pulse
                        ),
                        radius = 150f * pulse,
                        center = Offset(cx, cy)
                    )
                    val angle = -PI.toFloat() / 6f + sin(showroomTime * 1.4f) * 0.14f
                    drawCarShowcase(
                        cx = cx,
                        cy = cy,
                        angle = angle,
                        carScale = 1.65f,
                        design = progress.selectedDesign,
                        color = progress.selectedColor,
                        sticker = progress.selectedSticker,
                        time = showroomTime
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xAA060812))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "${progress.selectedDesign.title}  •  ${progress.selectedSticker.title}",
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${progress.selectedColor.title}  •  Turbo:${progress.turboCharges}  Freeze:${progress.freezeCharges}",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "360° GARAGE ›",
                        color = Color(0xFFD0DBF5),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "SELECT MODE & CONNECTIVITY",
                color = Color(0xFF9AA7C7),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.8.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModePill(
                    title = "SOLO",
                    sub = "vs Bots",
                    selected = playMode == PlayMode.SOLO,
                    accent = accent,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectMode(PlayMode.SOLO) }
                )
                ModePill(
                    title = "WI-FI / BT",
                    sub = "Local 4P",
                    selected = playMode == PlayMode.LOCAL_NEARBY,
                    accent = Color(0xFF00F59B),
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectMode(PlayMode.LOCAL_NEARBY) }
                )
                ModePill(
                    title = "ONLINE",
                    sub = "Internet",
                    selected = playMode == PlayMode.ONLINE,
                    accent = Color(0xFFFF4DA6),
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectMode(PlayMode.ONLINE) }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            when (playMode) {
                PlayMode.SOLO -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Difficulty.entries.forEach { diff ->
                            val active = diff == difficulty
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (active) accent.copy(alpha = 0.22f) else Color(0xB80E1324))
                                    .border(
                                        width = if (active) 2.dp else 1.dp,
                                        color = if (active) accent else Color(0xFF28314E),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectDifficulty(diff) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = diff.label,
                                    color = if (active) Color.White else Color(0xFF8D99B8),
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.horizontalGradient(listOf(progress.selectedColor.primary, progress.selectedColor.bright)))
                            .clickable { onRaceSolo() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "RACE NOW  (60s)",
                            color = Color(0xFF040710),
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.4.sp
                        )
                    }
                }

                PlayMode.LOCAL_NEARBY -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xD80C1724))
                            .border(1.5.dp, Color(0xFF00F59B).copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Play offline with up to 4 phones nearby using Wi-Fi Direct & Bluetooth. Nicknames & avatars sync in the lobby.",
                            color = Color(0xFFC5F7E3),
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                        if (permissionNotice != null) {
                            Text(
                                text = permissionNotice,
                                color = Color(0xFFFFD000),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF00F59B))
                                    .clickable { onHostLocal() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "HOST ROOM",
                                    color = Color(0xFF04100B),
                                    fontWeight = FontWeight.Black,
                                    fontSize = 14.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF142430))
                                    .border(1.5.dp, Color(0xFF00F59B), RoundedCornerShape(14.dp))
                                    .clickable { onJoinLocal() },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "JOIN ROOM",
                                    color = Color(0xFFB3FFE1),
                                    fontWeight = FontWeight.Black,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                PlayMode.ONLINE -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xD81D1022))
                            .border(1.5.dp, Color(0xFFFF4DA6).copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "INTERNET MULTIPLAYER • v3.2",
                            color = Color(0xFFFF8BC6),
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "4-digit global rooms and cloud account login require Firebase setup (google-services.json). Use WI-FI / BT today for real multiplayer!",
                            color = Color(0xFFE0CBE8),
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF281938))
                                .border(1.dp, Color(0xFF00F59B), RoundedCornerShape(12.dp))
                                .clickable { onSelectMode(PlayMode.LOCAL_NEARBY) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "SWITCH TO WI-FI / BT LOBBY",
                                color = Color(0xFF9EFFDB),
                                fontWeight = FontWeight.Black,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xD8131A30))
                    .border(1.5.dp, Color(0xFFFF1E8E).copy(alpha = 0.8f), RoundedCornerShape(16.dp))
                    .clickable { onOpenGarage() },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "GARAGE • STICKERS • BOOSTERS",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                    if (canAfford) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFFFD000))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text("NEW", color = Color(0xFF090B12), fontSize = 9.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                MiniStat("WINS", "${progress.wins}", Color(0xFF00F59B))
                MiniStat("STREAK", "x${progress.streak}", Color(0xFFFF4DA6))
                MiniStat("BEST TURF", "${progress.bestTurf}%", Color(0xFFFFD000))
            }
        }
    }
}

@Composable
private fun ModePill(
    title: String,
    sub: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) accent.copy(alpha = 0.2f) else Color(0xC80E1426))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) accent else Color(0xFF283252),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = if (selected) Color.White else Color(0xFFAEBAE0),
            fontWeight = FontWeight.Black,
            fontSize = 12.sp,
            maxLines = 1
        )
        Text(
            text = sub,
            color = if (selected) accent else Color(0xFF6F7EA3),
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            maxLines = 1
        )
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
// LOCAL WI-FI / BLUETOOTH LOBBY SCREEN
// ------------------------------------------------------------

@Composable
private fun LobbyScreen(
    nearbyState: NearbyUiState,
    progress: PlayerProgress,
    localAvatar: Bitmap?,
    peerAvatars: Map<Int, Bitmap>,
    onJoinRoom: (String) -> Unit,
    onRetryScan: () -> Unit,
    onRetryHost: () -> Unit,
    onToggleReady: (Boolean) -> Unit,
    onStartMatch: () -> Unit,
    onLeave: () -> Unit
) {
    val isHost = nearbyState.role == NetRole.HOST
    val accent = Color(0xFF00F59B)
    val myEntry = nearbyState.roster.firstOrNull { it.slot == nearbyState.mySlot }
    val amReady = myEntry?.ready ?: true

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060811))
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF13192E))
                    .border(1.dp, Color(0xFF2D3859), RoundedCornerShape(12.dp))
                    .clickable { onLeave() }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text("‹ LEAVE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Text(
                text = if (isHost) "HOST LOBBY" else "LOCAL LOBBY",
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 18.sp,
                letterSpacing = 1.5.sp
            )
            ActionChip(
                label = "${nearbyState.roster.size.coerceAtLeast(1)}/4",
                bg = accent.copy(alpha = 0.2f),
                fg = accent
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (nearbyState.phase == NetPhase.ERROR) Color(0xFF36121C) else Color(0xFF0D1726))
                .border(
                    width = 1.dp,
                    color = if (nearbyState.phase == NetPhase.ERROR) Color(0xFFFF4D6D) else accent.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(12.dp)
        ) {
            Text(
                text = nearbyState.statusText,
                color = if (nearbyState.phase == NetPhase.ERROR) Color(0xFFFF9AA7) else Color(0xFFCCFFEA),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!isHost && nearbyState.phase == NetPhase.DISCOVERING) {
                Text(
                    text = "NEARBY ROOMS",
                    color = Color(0xFF93A1C7),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                if (nearbyState.discoveredRooms.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF0F1528))
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Keep Bluetooth, Wi-Fi & Location ON on all phones.\nAsk your friend to tap HOST ROOM.",
                            color = Color(0xFF8C9BC0),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp
                        )
                    }
                } else {
                    nearbyState.discoveredRooms.forEach { room ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF102032))
                                .border(1.5.dp, accent, RoundedCornerShape(14.dp))
                                .clickable { onJoinRoom(room.endpointId) }
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(room.hostName, color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                                Text("Tap to connect via Wi-Fi / BT", color = accent, fontSize = 11.sp)
                            }
                            ActionChip("JOIN", accent, Color(0xFF04100B))
                        }
                    }
                }
            }

            if (nearbyState.roster.isNotEmpty()) {
                Text(
                    text = "PLAYERS IN ROOM (empty slots fill with bots)",
                    color = Color(0xFF93A1C7),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
                nearbyState.roster.forEach { peer ->
                    val pColor = CarColor.fromId(peer.colorId)
                    val pDesign = CarDesign.fromId(peer.designId)
                    val pSticker = CarSticker.fromId(peer.stickerId)
                    val isMe = peer.slot == nearbyState.mySlot
                    val bmp = if (isMe) localAvatar else peerAvatars[peer.slot]

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isMe) pColor.primary.copy(alpha = 0.16f) else Color(0xFF0F1528))
                            .border(
                                width = if (isMe) 1.5.dp else 1.dp,
                                color = pColor.primary.copy(alpha = if (isMe) 1f else 0.55f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AvatarCircle(bmp, peer.nickname, pColor.primary, 42.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = peer.nickname + (if (isMe) " (YOU)" else ""),
                                color = Color.White,
                                fontWeight = FontWeight.Black,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${pDesign.title} • ${pColor.title} • ${pSticker.title}",
                                color = pColor.bright,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        ActionChip(
                            label = when {
                                peer.isHost -> "HOST"
                                peer.ready -> "READY"
                                else -> "WAIT"
                            },
                            bg = when {
                                peer.isHost -> Color(0xFFFFD000)
                                peer.ready -> Color(0xFF00F59B)
                                else -> Color(0xFF283252)
                            },
                            fg = if (peer.isHost || peer.ready) Color(0xFF060912) else Color.White
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when {
            nearbyState.phase == NetPhase.ERROR -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(accent)
                        .clickable { if (isHost) onRetryHost() else onRetryScan() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isHost) "RETRY HOSTING" else "RESCAN ROOMS",
                        color = Color(0xFF04100B),
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                }
            }
            isHost -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.horizontalGradient(listOf(accent, Color(0xFF9EFFDB))))
                        .clickable { onStartMatch() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (nearbyState.roster.size > 1) {
                            "START RACE (${nearbyState.roster.size}P + BOTS)"
                        } else {
                            "START RACE NOW"
                        },
                        color = Color(0xFF04100B),
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                }
            }
            nearbyState.phase == NetPhase.LOBBY -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (amReady) Color(0xFF1A2A40) else accent)
                        .border(1.5.dp, accent, RoundedCornerShape(16.dp))
                        .clickable { onToggleReady(!amReady) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (amReady) "WAITING FOR HOST TO START..." else "TAP WHEN READY",
                        color = if (amReady) Color(0xFFB3FFE1) else Color(0xFF04100B),
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp
                    )
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141B30))
                        .clickable { onRetryScan() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("RESCAN", color = Color(0xFF8CFFFF), fontWeight = FontWeight.Black, fontSize = 14.sp)
                }
            }
        }
    }
}

// ------------------------------------------------------------
// GARAGE SCREEN (360° TURNTABLE + LIVE PREVIEW BEFORE BUY)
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
    var spinAngleRad by remember { mutableFloatStateOf(-0.35f) }
    var autoSpin by remember { mutableStateOf(false) }

    // Local-only preview state: unpurchased items stay here and never leak into races
    var previewDesign by remember { mutableStateOf(progress.selectedDesign) }
    var previewColor by remember { mutableStateOf(progress.selectedColor) }
    var previewSticker by remember { mutableStateOf(progress.selectedSticker) }

    LaunchedEffect(autoSpin) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                last = now
                time += dt
                if (autoSpin) {
                    spinAngleRad += dt * 1.15f
                }
            }
        }
    }

    val designUnlocked = previewDesign.id in progress.unlockedDesigns
    val colorUnlocked = previewColor.id in progress.unlockedColors
    val stickerUnlocked = previewSticker.id in progress.unlockedStickers
    val lockedCount = (if (!designUnlocked) 1 else 0) +
        (if (!colorUnlocked) 1 else 0) +
        (if (!stickerUnlocked) 1 else 0)
    val hasLockedPreview = lockedCount > 0
    val previewTotalCost = (if (!designUnlocked) previewDesign.cost else 0) +
        (if (!colorUnlocked) previewColor.cost else 0) +
        (if (!stickerUnlocked) previewSticker.cost else 0)
    val canAffordPreview = hasLockedPreview && progress.coins >= previewTotalCost

    val accent = previewColor.primary
    val showroomBorderColor = if (hasLockedPreview) Color(0xFFFFD000) else accent.copy(alpha = 0.7f)
    val displayDeg = (((spinAngleRad * 180f / PI.toFloat()).roundToInt() % 360) + 360) % 360

    fun buyPreviewedItems() {
        if (!canAffordPreview) return
        audio.playUpgrade()
        val nextDesigns = if (!designUnlocked) progress.unlockedDesigns + previewDesign.id else progress.unlockedDesigns
        val nextColors = if (!colorUnlocked) progress.unlockedColors + previewColor.id else progress.unlockedColors
        val nextStickers = if (!stickerUnlocked) progress.unlockedStickers + previewSticker.id else progress.unlockedStickers
        onUpdateProgress(
            progress.copy(
                coins = progress.coins - previewTotalCost,
                unlockedDesigns = nextDesigns,
                unlockedColors = nextColors,
                unlockedStickers = nextStickers,
                selectedDesign = if (!designUnlocked) previewDesign else progress.selectedDesign,
                selectedColor = if (!colorUnlocked) previewColor else progress.selectedColor,
                selectedSticker = if (!stickerUnlocked) previewSticker else progress.selectedSticker
            )
        )
    }

    fun resetPreviewToOwned() {
        audio.playClick()
        previewDesign = progress.selectedDesign
        previewColor = progress.selectedColor
        previewSticker = progress.selectedSticker
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060811))
            .systemBarsPadding()
    ) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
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
                Box(modifier = Modifier.size(13.dp).clip(CircleShape).background(Color(0xFFFFD000)))
                Text("${progress.coins}", color = Color(0xFFFFF08A), fontWeight = FontWeight.Black, fontSize = 14.sp)
            }
        }

        // Interactive Touch-Drag 360° Turntable Showroom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(212.dp)
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF0A0E1D))
                .border(if (hasLockedPreview) 2.dp else 1.5.dp, showroomBorderColor, RoundedCornerShape(22.dp))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { autoSpin = false },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val curr = change.position
                            val prev = curr - dragAmount
                            val v1x = prev.x - cx
                            val v1y = prev.y - cy
                            val v2x = curr.x - cx
                            val v2y = curr.y - cy
                            if (hypot(v1x, v1y) > 26f && hypot(v2x, v2y) > 26f) {
                                val cross = v1x * v2y - v1y * v2x
                                val dot = v1x * v2x + v1y * v2y
                                spinAngleRad += atan2(cross, dot)
                            } else {
                                spinAngleRad += dragAmount.x * 0.015f
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val step = 44f
                var gx = 0f
                while (gx < size.width) {
                    drawLine(Color(0xFF141B33), Offset(gx, 0f), Offset(gx, size.height), 1f)
                    gx += step
                }
                var gy = 0f
                while (gy < size.height) {
                    drawLine(Color(0xFF141B33), Offset(0f, gy), Offset(size.width, gy), 1f)
                    gy += step
                }

                val cx = size.width / 2f
                val cy = size.height / 2f - 4f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.3f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = 200f
                    ),
                    radius = 200f,
                    center = Offset(cx, cy)
                )

                drawTurntableRing(
                    cx = cx,
                    cy = cy,
                    radius = 128f,
                    angleRad = spinAngleRad,
                    accent = accent
                )

                drawCarShowcase(
                    cx = cx,
                    cy = cy,
                    angle = spinAngleRad,
                    carScale = 2.08f,
                    design = previewDesign,
                    color = previewColor,
                    sticker = previewSticker,
                    time = time
                )
            }

            // Top-left 360° degree badge
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xCC0A1024))
                    .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("360°", color = accent, fontWeight = FontWeight.Black, fontSize = 10.sp)
                Text("$displayDeg°", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            }

            // Top-right auto-spin toggle
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (autoSpin) accent else Color(0xCC0A1024))
                    .border(1.dp, accent, RoundedCornerShape(50))
                    .clickable {
                        audio.playClick()
                        autoSpin = !autoSpin
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (autoSpin) "SPIN ON" else "DRAG / SPIN",
                    color = if (autoSpin) Color(0xFF040710) else Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 10.sp
                )
            }

            // Bottom bar: previewed car title + locked indicator + reset
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (hasLockedPreview) {
                        Box(
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFFFD000))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "PREVIEW • LOCKED",
                                color = Color(0xFF050811),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.6.sp
                            )
                        }
                    }
                    Text(
                        text = previewDesign.title,
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${previewColor.title}  •  ${previewSticker.title}",
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (hasLockedPreview) {
                    Box(
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC0D1326))
                            .border(1.dp, Color(0xFFFFD000).copy(alpha = 0.8f), RoundedCornerShape(50))
                            .clickable { resetPreviewToOwned() }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "RESET",
                            color = Color(0xFFFFF08A),
                            fontWeight = FontWeight.Black,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }

        // Category Tabs (DESIGN, COLOR, STICKER, UPGRADE)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            GarageTab.entries.forEach { t ->
                val selected = t == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) accent else Color(0xFF12182D))
                        .border(1.dp, if (selected) accent else Color(0xFF283354), RoundedCornerShape(12.dp))
                        .clickable {
                            audio.playClick()
                            tab = t
                        }
                        .padding(vertical = 10.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = t.name,
                        color = if (selected) Color(0xFF060912) else Color(0xFFAEBAE0),
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Scrollable Tab Body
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
                        val isPreviewing = design == previewDesign
                        val canBuy = progress.coins >= design.cost
                        val lockedActive = isPreviewing && !unlocked

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    when {
                                        lockedActive -> Color(0x22FFD000)
                                        equipped -> progress.selectedColor.primary.copy(alpha = 0.14f)
                                        else -> Color(0xFF0F1528)
                                    }
                                )
                                .border(
                                    width = if (lockedActive || equipped) 2.dp else 1.dp,
                                    color = when {
                                        lockedActive -> Color(0xFFFFD000)
                                        equipped -> progress.selectedColor.primary
                                        else -> Color(0xFF26304E)
                                    },
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable {
                                    audio.playClick()
                                    previewDesign = design
                                    if (unlocked && !equipped) {
                                        onUpdateProgress(progress.copy(selectedDesign = design))
                                    }
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .size(width = 92.dp, height = 58.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF080C18))
                            ) {
                                drawCarShowcase(
                                    cx = size.width / 2f,
                                    cy = size.height / 2f,
                                    angle = 0f,
                                    carScale = 0.88f,
                                    design = design,
                                    color = previewColor,
                                    sticker = previewSticker,
                                    time = time,
                                    showExhaust = false
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(design.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                                Text(
                                    text = if (!unlocked && isPreviewing) "Previewing • Tap BUY" else design.tag,
                                    color = if (!unlocked && isPreviewing) Color(0xFFFFF08A) else Color(0xFF93A1C7),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            ActionChip(
                                label = when {
                                    equipped -> "EQUIPPED"
                                    unlocked -> "EQUIP"
                                    isPreviewing && canBuy -> "BUY ${design.cost}"
                                    isPreviewing -> "LOCKED ${design.cost}"
                                    else -> "${design.cost}"
                                },
                                bg = when {
                                    equipped -> progress.selectedColor.primary
                                    unlocked -> Color(0xFF202B4A)
                                    isPreviewing && canBuy -> Color(0xFFFFD000)
                                    else -> Color(0xFF1A2033)
                                },
                                fg = when {
                                    equipped -> Color(0xFF040710)
                                    isPreviewing && canBuy -> Color(0xFF090B12)
                                    unlocked -> Color.White
                                    canBuy -> Color(0xFFFFF08A)
                                    else -> Color(0xFF6B7799)
                                },
                                borderColor = if (!unlocked && !isPreviewing && canBuy) {
                                    Color(0xFFFFD000).copy(alpha = 0.55f)
                                } else null,
                                onClick = if (!unlocked && isPreviewing && canBuy) {
                                    {
                                        audio.playUpgrade()
                                        onUpdateProgress(
                                            progress.copy(
                                                coins = progress.coins - design.cost,
                                                unlockedDesigns = progress.unlockedDesigns + design.id,
                                                selectedDesign = design
                                            )
                                        )
                                    }
                                } else null
                            )
                        }
                    }
                }

                GarageTab.COLOR -> {
                    CarColor.entries.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { c ->
                                val unlocked = c.id in progress.unlockedColors
                                val equipped = c == progress.selectedColor
                                val isPreviewing = c == previewColor
                                val canBuy = progress.coins >= c.cost
                                val lockedActive = isPreviewing && !unlocked

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(
                                            when {
                                                lockedActive -> Color(0x22FFD000)
                                                equipped -> c.primary.copy(alpha = 0.16f)
                                                else -> Color(0xFF0F1528)
                                            }
                                        )
                                        .border(
                                            width = if (lockedActive || equipped) 2.dp else 1.dp,
                                            color = when {
                                                lockedActive -> Color(0xFFFFD000)
                                                equipped -> c.primary
                                                else -> Color(0xFF26304E)
                                            },
                                            shape = RoundedCornerShape(16.dp)
                                        )
                                        .clickable {
                                            audio.playClick()
                                            previewColor = c
                                            if (unlocked && !equipped) {
                                                onUpdateProgress(progress.copy(selectedColor = c))
                                            }
                                        }
                                        .padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(Brush.radialGradient(listOf(c.bright, c.primary, c.dark)))
                                            .border(2.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(c.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    ActionChip(
                                        label = when {
                                            equipped -> "ACTIVE"
                                            unlocked -> "SELECT"
                                            isPreviewing && canBuy -> "BUY ${c.cost}"
                                            isPreviewing -> "LOCKED ${c.cost}"
                                            else -> "${c.cost}"
                                        },
                                        bg = when {
                                            equipped -> c.primary
                                            unlocked -> Color(0xFF202B4A)
                                            isPreviewing && canBuy -> Color(0xFFFFD000)
                                            else -> Color(0xFF1A2033)
                                        },
                                        fg = when {
                                            equipped -> Color(0xFF060912)
                                            isPreviewing && canBuy -> Color(0xFF090B12)
                                            unlocked -> Color.White
                                            canBuy -> Color(0xFFFFF08A)
                                            else -> Color(0xFF6B7799)
                                        },
                                        borderColor = if (!unlocked && !isPreviewing && canBuy) {
                                            Color(0xFFFFD000).copy(alpha = 0.55f)
                                        } else null,
                                        onClick = if (!unlocked && isPreviewing && canBuy) {
                                            {
                                                audio.playUpgrade()
                                                onUpdateProgress(
                                                    progress.copy(
                                                        coins = progress.coins - c.cost,
                                                        unlockedColors = progress.unlockedColors + c.id,
                                                        selectedColor = c
                                                    )
                                                )
                                            }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }

                GarageTab.STICKER -> {
                    CarSticker.entries.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { st ->
                                val unlocked = st.id in progress.unlockedStickers
                                val equipped = st == progress.selectedSticker
                                val isPreviewing = st == previewSticker
                                val canBuy = progress.coins >= st.cost
                                val lockedActive = isPreviewing && !unlocked

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(
                                            when {
                                                lockedActive -> Color(0x22FFD000)
                                                equipped -> progress.selectedColor.primary.copy(alpha = 0.16f)
                                                else -> Color(0xFF0F1528)
                                            }
                                        )
                                        .border(
                                            width = if (lockedActive || equipped) 2.dp else 1.dp,
                                            color = when {
                                                lockedActive -> Color(0xFFFFD000)
                                                equipped -> progress.selectedColor.primary
                                                else -> Color(0xFF26304E)
                                            },
                                            shape = RoundedCornerShape(16.dp)
                                        )
                                        .clickable {
                                            audio.playClick()
                                            previewSticker = st
                                            if (unlocked && !equipped) {
                                                onUpdateProgress(progress.copy(selectedSticker = st))
                                            }
                                        }
                                        .padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Canvas(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(64.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF080C18))
                                    ) {
                                        drawCarShowcase(
                                            cx = size.width / 2f,
                                            cy = size.height / 2f,
                                            angle = 0f,
                                            carScale = 1.05f,
                                            design = previewDesign,
                                            color = previewColor,
                                            sticker = st,
                                            time = time,
                                            showExhaust = false
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(st.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp, maxLines = 1)
                                    Text(st.desc, color = Color(0xFF8C9BC0), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    ActionChip(
                                        label = when {
                                            equipped -> "ON CAR"
                                            unlocked -> "APPLY"
                                            isPreviewing && canBuy -> "BUY ${st.cost}"
                                            isPreviewing -> "LOCKED ${st.cost}"
                                            else -> "${st.cost}"
                                        },
                                        bg = when {
                                            equipped -> progress.selectedColor.primary
                                            unlocked -> Color(0xFF202B4A)
                                            isPreviewing && canBuy -> Color(0xFFFFD000)
                                            else -> Color(0xFF1A2033)
                                        },
                                        fg = when {
                                            equipped -> Color(0xFF060912)
                                            isPreviewing && canBuy -> Color(0xFF090B12)
                                            unlocked -> Color.White
                                            canBuy -> Color(0xFFFFF08A)
                                            else -> Color(0xFF6B7799)
                                        },
                                        borderColor = if (!unlocked && !isPreviewing && canBuy) {
                                            Color(0xFFFFD000).copy(alpha = 0.55f)
                                        } else null,
                                        onClick = if (!unlocked && isPreviewing && canBuy) {
                                            {
                                                audio.playUpgrade()
                                                onUpdateProgress(
                                                    progress.copy(
                                                        coins = progress.coins - st.cost,
                                                        unlockedStickers = progress.unlockedStickers + st.id,
                                                        selectedSticker = st
                                                    )
                                                )
                                            }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }

                GarageTab.UPGRADE -> {
                    Text(
                        text = "IN-MATCH BOOSTERS (max $MAX_CHARGES_PER_MATCH per race)",
                        color = Color(0xFFFFD000),
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp,
                        letterSpacing = 1.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        BoosterShopCard(
                            title = "TURBO",
                            stock = progress.turboCharges,
                            cost = TURBO_CHARGE_COST,
                            color = Color(0xFFFFD000),
                            canBuy = progress.coins >= TURBO_CHARGE_COST && progress.turboCharges < MAX_BOOSTER_STOCK,
                            modifier = Modifier.weight(1f),
                            onBuy = {
                                audio.playUpgrade()
                                onUpdateProgress(
                                    progress.copy(
                                        coins = progress.coins - TURBO_CHARGE_COST,
                                        turboCharges = progress.turboCharges + 1
                                    )
                                )
                            }
                        )
                        BoosterShopCard(
                            title = "FREEZE",
                            stock = progress.freezeCharges,
                            cost = FREEZE_CHARGE_COST,
                            color = Color(0xFF00E5FF),
                            canBuy = progress.coins >= FREEZE_CHARGE_COST && progress.freezeCharges < MAX_BOOSTER_STOCK,
                            modifier = Modifier.weight(1f),
                            onBuy = {
                                audio.playUpgrade()
                                onUpdateProgress(
                                    progress.copy(
                                        coins = progress.coins - FREEZE_CHARGE_COST,
                                        freezeCharges = progress.freezeCharges + 1
                                    )
                                )
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "PERMANENT CAR UPGRADES",
                        color = Color(0xFF93A1C7),
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp,
                        letterSpacing = 1.sp
                    )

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
                                .border(1.dp, if (canBuy) progress.selectedColor.primary.copy(alpha = 0.65f) else Color(0xFF26304E), RoundedCornerShape(16.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(stat.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp, maxLines = 1)
                                    Text("LV $level/$MAX_UPGRADE_LEVEL", color = progress.selectedColor.primary, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                                }
                                Text(stat.desc, color = Color(0xFF93A1C7), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(modifier = Modifier.height(7.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    for (i in 1..MAX_UPGRADE_LEVEL) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (i <= level) progress.selectedColor.primary else Color(0xFF1E2742))
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .widthIn(min = 78.dp)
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
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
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
                                    lineHeight = 14.sp,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Fixed Bottom Action Bar (switches cleanly between BUY previewed & RACE OWNED)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xF0060811))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!hasLockedPreview) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(progress.selectedColor.primary, progress.selectedColor.bright)
                            )
                        )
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
            } else {
                val singleName = when {
                    !designUnlocked -> previewDesign.title
                    !colorUnlocked -> previewColor.title.uppercase()
                    else -> previewSticker.title
                }
                val buyLabel = when {
                    canAffordPreview && lockedCount == 1 -> "BUY $singleName  •  $previewTotalCost"
                    canAffordPreview -> "BUY $lockedCount ITEMS  •  $previewTotalCost"
                    else -> "NEED ${previewTotalCost - progress.coins} MORE COINS"
                }

                val buyBaseMod = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (canAffordPreview) {
                            Brush.horizontalGradient(listOf(Color(0xFFFFD000), Color(0xFFFFEA70)))
                        } else {
                            Brush.horizontalGradient(listOf(Color(0xFF232B42), Color(0xFF1A2136)))
                        }
                    )
                val buyFinalMod = if (canAffordPreview) buyBaseMod else {
                    buyBaseMod.border(1.dp, Color(0xFF475478), RoundedCornerShape(16.dp))
                }

                Box(
                    modifier = buyFinalMod
                        .clickable(enabled = canAffordPreview) { buyPreviewedItems() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = buyLabel,
                        color = if (canAffordPreview) Color(0xFF050811) else Color(0xFF9EABC9),
                        fontWeight = FontWeight.Black,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .height(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF131B33))
                        .border(1.5.dp, progress.selectedColor.primary, RoundedCornerShape(16.dp))
                        .clickable { onRace() }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "RACE\nOWNED",
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun BoosterShopCard(
    title: String,
    stock: Int,
    cost: Int,
    color: Color,
    canBuy: Boolean,
    modifier: Modifier = Modifier,
    onBuy: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0F1528))
            .border(1.5.dp, color.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = color, fontWeight = FontWeight.Black, fontSize = 13.sp)
        Text("OWNED: $stock/$MAX_BOOSTER_STOCK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (canBuy) Color(0xFFFFD000) else Color(0xFF1A2033))
                .clickable(enabled = canBuy) { onBuy() }
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (stock >= MAX_BOOSTER_STOCK) "FULL" else "+1  ($cost)",
                color = if (canBuy) Color(0xFF060912) else Color(0xFF6B7799),
                fontWeight = FontWeight.Black,
                fontSize = 11.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

// ------------------------------------------------------------
// ACTIVE GAMEPLAY SCREEN (WITH BOTTOM-RIGHT TURBO & FREEZE)
// ------------------------------------------------------------

@Composable
private fun GamePlayScreen(
    arena: ArenaSimulation,
    progress: PlayerProgress,
    nearby: NearbyMultiplayer,
    audio: SynthAudio,
    onUpdateProgress: (PlayerProgress) -> Unit,
    onExit: () -> Unit,
    onMatchComplete: (MatchResult) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val textCache = remember { HashMap<String, TextLayoutResult>() }
    val latestProgress by rememberUpdatedState(progress)

    var frameTick by remember { mutableIntStateOf(0) }
    var timeLeftSec by remember { mutableIntStateOf(ROUND_DURATION_SEC.toInt()) }
    var countdownText by remember { mutableStateOf("3") }
    var showCountdown by remember { mutableStateOf(true) }
    var matchFinished by remember { mutableStateOf(false) }

    var joyActive by remember { mutableStateOf(false) }
    var joyBase by remember { mutableStateOf(Offset.Zero) }
    var joyOffset by remember { mutableStateOf(Offset.Zero) }
    val joyMaxRadius = 115f

    val scorePcts = remember { mutableStateListOf(0, 0, 0, 0) }
    var activeBoostFrac by remember { mutableFloatStateOf(0f) }
    var activeMegaFrac by remember { mutableFloatStateOf(0f) }
    var playerFrozen by remember { mutableStateOf(false) }
    var turboCdFrac by remember { mutableFloatStateOf(0f) }
    var freezeCdFrac by remember { mutableFloatStateOf(0f) }
    var turboLeftMatch by remember { mutableIntStateOf(MAX_CHARGES_PER_MATCH) }
    var freezeLeftMatch by remember { mutableIntStateOf(MAX_CHARGES_PER_MATCH) }

    fun normalizedJoy(): Offset {
        val d = joyOffset.getDistance()
        return if (joyActive && d > 4f) Offset(joyOffset.x / d, joyOffset.y / d) else Offset.Zero
    }

    fun triggerBooster(kind: String) {
        if (matchFinished || showCountdown) return
        val slot = arena.localSlot
        val p = latestProgress
        val stock = if (kind == "TURBO") p.turboCharges else p.freezeCharges
        val used = if (kind == "TURBO") arena.turboUsedThisMatch[slot] else arena.freezeUsedThisMatch[slot]
        val cd = if (kind == "TURBO") arena.turboCooldown[slot] else arena.freezeCooldown[slot]
        val frozenNow = (arena.vehicles.getOrNull(slot)?.freezeTimer ?: 0f) > 0f

        if (stock <= 0 || used >= MAX_CHARGES_PER_MATCH || cd > 0f) return
        if (kind == "TURBO" && frozenNow) return

        if (arena.isMultiplayer && !arena.isHostAuthoritative) {
            val vec = normalizedJoy()
            nearby.sendClientInput(joyActive, vec.x, vec.y, action = kind)
            if (kind == "TURBO") {
                arena.turboUsedThisMatch[slot]++
                arena.turboCooldown[slot] = BOOSTER_COOLDOWN_SEC
                onUpdateProgress(p.copy(turboCharges = p.turboCharges - 1))
                audio.playBoost()
            } else {
                arena.freezeUsedThisMatch[slot]++
                arena.freezeCooldown[slot] = BOOSTER_COOLDOWN_SEC
                onUpdateProgress(p.copy(freezeCharges = p.freezeCharges - 1))
                audio.playFreeze()
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        } else {
            val ev = if (kind == "TURBO") arena.activateTurbo(slot) else arena.activateFreeze(slot)
            if (ev != null) {
                if (kind == "TURBO") {
                    onUpdateProgress(p.copy(turboCharges = p.turboCharges - 1))
                    audio.playBoost()
                } else {
                    onUpdateProgress(p.copy(freezeCharges = p.freezeCharges - 1))
                    audio.playFreeze()
                }
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (arena.isMultiplayer && arena.isHostAuthoritative) {
                    nearby.broadcastEvent(NetGameEvent(ev.type, ev.slot, ev.x, ev.y))
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        var snapAccum = 0f
        var fullHealAccum = 0f
        var sentInitialFull = false
        var inputAccum = 0f
        var prevJoyActive = false

        while (!matchFinished) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) 0.016f
                else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                lastNanos = now

                val normVec = normalizedJoy()

                if (arena.isMultiplayer && !arena.isHostAuthoritative) {
                    inputAccum += dt
                    if (joyActive != prevJoyActive || (joyActive && inputAccum >= 0.05f)) {
                        nearby.sendClientInput(joyActive, normVec.x, normVec.y)
                        inputAccum = 0f
                        prevJoyActive = joyActive
                    }
                }

                val finished = arena.step(dt, joyActive, normVec) { ev ->
                    when (ev.type) {
                        "BEEP" -> audio.playCountdown(false)
                        "GO" -> {
                            audio.playCountdown(true)
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        "BOOM" -> {
                            audio.playBomb()
                            if (ev.byLocalHuman) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        "NITRO" -> if (ev.byLocalHuman) {
                            audio.playBoost()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        "FREEZE" -> {
                            audio.playFreeze()
                            if (ev.byLocalHuman) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        "MEGA" -> if (ev.byLocalHuman) {
                            audio.playMega()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    if (arena.isMultiplayer && arena.isHostAuthoritative &&
                        ev.type in setOf("BOOM", "NITRO", "FREEZE", "MEGA")
                    ) {
                        nearby.broadcastEvent(NetGameEvent(ev.type, ev.slot, ev.x, ev.y))
                    }
                }

                if (arena.isMultiplayer && arena.isHostAuthoritative) {
                    snapAccum += dt
                    fullHealAccum += dt
                    if (!sentInitialFull || snapAccum >= 0.065f) {
                        val forceFull = !sentInitialFull || fullHealAccum >= 3.0f
                        nearby.broadcastSnapshot(arena.buildSnapshot(forceFullGrid = forceFull))
                        sentInitialFull = true
                        snapAccum = 0f
                        if (forceFull) fullHealAccum = 0f
                    }
                }

                timeLeftSec = ceil(arena.timeRemaining).toInt().coerceAtLeast(0)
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

                val mySlot = arena.localSlot
                val myCar = arena.vehicles.getOrNull(mySlot)
                activeBoostFrac = ((myCar?.boostTimer ?: 0f) / 4f).coerceIn(0f, 1f)
                activeMegaFrac = ((myCar?.megaTimer ?: 0f) / 4.8f).coerceIn(0f, 1f)
                playerFrozen = (myCar?.freezeTimer ?: 0f) > 0f
                turboCdFrac = (arena.turboCooldown[mySlot] / BOOSTER_COOLDOWN_SEC).coerceIn(0f, 1f)
                freezeCdFrac = (arena.freezeCooldown[mySlot] / BOOSTER_COOLDOWN_SEC).coerceIn(0f, 1f)
                turboLeftMatch = (MAX_CHARGES_PER_MATCH - arena.turboUsedThisMatch[mySlot]).coerceAtLeast(0)
                freezeLeftMatch = (MAX_CHARGES_PER_MATCH - arena.freezeUsedThisMatch[mySlot]).coerceAtLeast(0)

                frameTick++

                if (finished) {
                    if (arena.isMultiplayer && arena.isHostAuthoritative) {
                        nearby.broadcastSnapshot(arena.buildSnapshot(forceFullGrid = true))
                    }
                    matchFinished = true
                    onMatchComplete(arena.buildMatchResult(latestProgress.streak))
                }
            }
        }
    }

    val playerColor = arena.vehicles.getOrNull(arena.localSlot)?.color?.primary ?: progress.selectedColor.primary
    val playerBright = arena.vehicles.getOrNull(arena.localSlot)?.color?.bright ?: progress.selectedColor.bright
    val urgentTime = timeLeftSec <= 12

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060811))
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xF0080C1A))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (urgentTime) Color(0xFF470C1D) else Color(0xFF141C35))
                        .border(1.5.dp, if (urgentTime) Color(0xFFFF334B) else Color(0xFFFFD000), RoundedCornerShape(10.dp))
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "${timeLeftSec}s",
                        color = if (urgentTime) Color(0xFFFF9AA7) else Color(0xFFFFF08A),
                        fontWeight = FontWeight.Black,
                        fontSize = 15.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (i in 0..3) {
                        val v = arena.vehicles.getOrNull(i) ?: continue
                        val isMe = v.isLocalHuman
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isMe) v.color.primary.copy(alpha = 0.25f) else Color(0xFF12182B))
                                .border(
                                    width = if (isMe) 1.5.dp else 1.dp,
                                    color = v.color.primary.copy(alpha = if (isMe) 1f else 0.55f),
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(v.color.primary))
                            Text(
                                text = "${scorePcts[i]}%",
                                color = if (isMe) Color.White else Color(0xFFD0D8F0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }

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

            Spacer(modifier = Modifier.height(6.dp))

            val totalPainted = scorePcts.sum().coerceAtLeast(1).toFloat()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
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

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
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
                            joystickVec = normalizedJoy(),
                            dimFactor = 1f
                        )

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
                            drawCircle(color = playerColor.copy(alpha = 0.45f), radius = 50f, center = knobPos)
                            drawCircle(color = playerBright, radius = 34f, center = knobPos)
                        }
                    }
                }
            }

            val turboAvailable = minOf(progress.turboCharges, turboLeftMatch)
            val freezeAvailable = minOf(progress.freezeCharges, freezeLeftMatch)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BoosterHudButton(
                    isTurbo = true,
                    count = turboAvailable,
                    cooldownFrac = turboCdFrac,
                    enabled = turboAvailable > 0 && turboCdFrac <= 0f && !playerFrozen && !showCountdown,
                    onClick = { triggerBooster("TURBO") }
                )
                BoosterHudButton(
                    isTurbo = false,
                    count = freezeAvailable,
                    cooldownFrac = freezeCdFrac,
                    enabled = freezeAvailable > 0 && freezeCdFrac <= 0f && !showCountdown,
                    onClick = { triggerBooster("FREEZE") }
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (activeBoostFrac > 0f) {
                    StatusBarPill("NITRO", activeBoostFrac, Color(0xFFFFD000))
                }
                if (activeMegaFrac > 0f) {
                    StatusBarPill("MEGA", activeMegaFrac, Color(0xFF00F59B))
                }
                if (playerFrozen) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xDD0B2D3D))
                            .border(1.5.dp, Color(0xFF8CFFFF), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text("FROZEN!", color = Color(0xFFB3FAFF), fontWeight = FontWeight.Black, fontSize = 11.sp)
                    }
                }
            }

            if (showCountdown) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0x4503050C)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = countdownText,
                            color = playerBright,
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
                                text = "DRAG TO STEER • RIGHT BUTTONS: BOOSTERS",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoosterHudButton(
    isTurbo: Boolean,
    count: Int,
    cooldownFrac: Float,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val color = if (isTurbo) Color(0xFFFFD000) else Color(0xFF00E5FF)
    Box(
        modifier = Modifier
            .size(60.dp)
            .clip(CircleShape)
            .background(if (enabled) Color(0xBB0A1224) else Color(0x88080B14))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeW = 4.5f
            drawCircle(
                color = if (enabled) color.copy(alpha = 0.85f) else Color(0x553B4666),
                radius = size.minDimension / 2f - strokeW,
                style = Stroke(width = strokeW)
            )
            if (cooldownFrac > 0f) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 360f * cooldownFrac,
                    useCenter = false,
                    topLeft = Offset(strokeW, strokeW),
                    size = Size(size.width - strokeW * 2f, size.height - strokeW * 2f),
                    style = Stroke(width = 6f, cap = StrokeCap.Round)
                )
            }

            val cx = size.width / 2f
            val cy = size.height / 2f - 4f
            val iconColor = if (enabled) color else Color(0x887C8AA8)
            if (isTurbo) {
                val bolt = Path().apply {
                    moveTo(cx + 5f, cy - 18f)
                    lineTo(cx - 12f, cy + 2f)
                    lineTo(cx + 1f, cy + 2f)
                    lineTo(cx - 6f, cy + 18f)
                    lineTo(cx + 12f, cy - 3f)
                    lineTo(cx, cy - 3f)
                    close()
                }
                drawPath(bolt, iconColor)
            } else {
                val crystal = Path().apply {
                    moveTo(cx, cy - 17f)
                    lineTo(cx + 14f, cy)
                    lineTo(cx, cy + 17f)
                    lineTo(cx - 14f, cy)
                    close()
                }
                drawPath(crystal, iconColor)
                drawCircle(Color.White.copy(alpha = if (enabled) 0.9f else 0.4f), 4.5f, Offset(cx, cy))
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 3.dp)
                .clip(RoundedCornerShape(50))
                .background(if (enabled) color else Color(0xFF28324F))
                .padding(horizontal = 6.dp, vertical = 1.dp)
        ) {
            Text(
                text = "$count",
                color = if (enabled) Color(0xFF040710) else Color(0xFF8C9AB8),
                fontSize = 9.sp,
                fontWeight = FontWeight.Black
            )
        }
    }
}

@Composable
private fun StatusBarPill(label: String, fraction: Float, color: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xCC0B1022))
            .border(1.dp, color, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label, color = color, fontWeight = FontWeight.Black, fontSize = 10.sp)
        Box(
            modifier = Modifier
                .width(44.dp)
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
// GAME OVER & PAYOUT SCREEN
// ------------------------------------------------------------

@Composable
private fun GameOverScreen(
    arena: ArenaSimulation,
    result: MatchResult?,
    progress: PlayerProgress,
    localAvatar: Bitmap?,
    peerAvatars: Map<Int, Bitmap>,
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
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 22.dp),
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
                fontSize = 42.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp
            )
            if (result != null) {
                Text(
                    text = "${result.modeLabel}  •  ${result.playerTurfPercent}% TURF",
                    color = Color(0xFFD0DBF5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xE00C1226))
                    .border(1.5.dp, Color(0xFF283459), RoundedCornerShape(20.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                result?.rankings?.forEachIndexed { idx, rp ->
                    val bmp = when {
                        rp.isLocalHuman -> localAvatar
                        !rp.isBot -> peerAvatars[rp.slot]
                        else -> null
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (rp.isLocalHuman) rp.color.primary.copy(alpha = 0.2f) else Color(0xFF131A30))
                            .border(
                                width = if (rp.isLocalHuman) 1.5.dp else 1.dp,
                                color = if (rp.isLocalHuman) rp.color.primary else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "#${idx + 1}",
                                color = if (idx == 0) Color(0xFFFFD000) else Color(0xFF8D99BD),
                                fontWeight = FontWeight.Black,
                                fontSize = 15.sp
                            )
                            AvatarCircle(bmp, rp.label, rp.color.primary, 28.dp)
                            Text(
                                text = if (rp.isLocalHuman) "${rp.label} (YOU)" else rp.label,
                                color = if (rp.isLocalHuman) Color.White else rp.color.bright,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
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
                    PayoutRow("Multiplier", "x${result.difficultyMult}")
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2E3354)))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("TOTAL EARNED", color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                        Text("+${result.totalCoinsEarned} COINS", color = Color(0xFFFFF08A), fontWeight = FontWeight.Black, fontSize = 19.sp)
                    }
                    Text(
                        text = "Wallet: ${progress.coins} Coins",
                        color = Color(0xFF9EB0D6),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(progress.selectedColor.primary, progress.selectedColor.bright)))
                    .clickable { onPlayAgain() },
                contentAlignment = Alignment.Center
            ) {
                Text("PLAY SOLO AGAIN", color = Color(0xFF040710), fontWeight = FontWeight.Black, fontSize = 16.sp)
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
                    Text("GARAGE / SHOP", color = Color(0xFFFFF08A), fontWeight = FontWeight.Black, fontSize = 13.sp)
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
