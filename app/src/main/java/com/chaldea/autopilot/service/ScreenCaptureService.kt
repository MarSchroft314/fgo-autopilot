package com.chaldea.autopilot.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.chaldea.autopilot.R
import com.chaldea.autopilot.ai.AutonomousBattleBrain
import com.chaldea.autopilot.ai.WatchAndLearnEngine
import com.chaldea.autopilot.domain.*
import com.chaldea.autopilot.ui.FloatingHudOverlay
import com.chaldea.autopilot.ui.TargetReticle
import com.chaldea.autopilot.ui.TargetReticleOverlay
import com.chaldea.autopilot.viewport.GameViewport
import com.chaldea.autopilot.vision.BattleScreenAnalyzer
import com.chaldea.autopilot.vision.SnipTemplateKey
import com.chaldea.autopilot.vision.TemplateSnipper
import kotlinx.coroutines.*

/**
 * Foreground MediaProjection service running the live Vision + Autonomous AI Brain loop.
 */
class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.chaldea.autopilot.ACTION_START"
        const val ACTION_STOP = "com.chaldea.autopilot.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "fgo_autopilot_channel"
        private const val NOTIF_ID = 1042

        @Volatile
        var currentConfig: AutopilotConfig = AutopilotConfig()

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private lateinit var viewport: GameViewport
    private lateinit var snipper: TemplateSnipper
    private lateinit var analyzer: BattleScreenAnalyzer
    private lateinit var watchAndLearn: WatchAndLearnEngine
    private val brain = AutonomousBattleBrain()
    private var hudOverlay: FloatingHudOverlay? = null
    private var reticleOverlay: TargetReticleOverlay? = null

    @Volatile
    private var isPaused: Boolean = true

    private var completedRuns = 0
    private var wasInBattleThisRun = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        snipper = TemplateSnipper(this)
        initViewport()
        analyzer = BattleScreenAnalyzer(viewport, snipper)
        watchAndLearn = WatchAndLearnEngine(viewport)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIF_ID,
                        buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                } else {
                    startForeground(NOTIF_ID, buildNotification())
                }
                // Always display the Floating Tactical HUD immediately before starting projection
                showHud()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    try {
                        setupProjection(resultCode, resultData)
                        isRunning = true
                        startAutomationLoop()
                    } catch (t: Throwable) {
                        hudOverlay?.updateStatus("Capture error: ${t.message ?: "Retry"}", false, isPaused = true)
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun initViewport() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        viewport = GameViewport(metrics.widthPixels, metrics.heightPixels)
    }

    private fun setupProjection(resultCode: Int, data: Intent) {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, data)
        mediaProjection = projection

        // Android 14+ (API 34) throws IllegalStateException on createVirtualDisplay unless a callback is registered first
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                isPaused = true
                reticleOverlay?.clear()
                hudOverlay?.updateStatus("Screen capture stopped", isMopUp = false, isPaused = true)
            }
        }
        projectionCallback = cb
        projection?.registerCallback(cb, Handler(Looper.getMainLooper()))

        val w = maxOf(viewport.screenWidthPx, viewport.screenHeightPx)
        val h = minOf(viewport.screenWidthPx, viewport.screenHeightPx)
        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "FgoAutopilotDisplay",
            w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )
    }

    private fun showHud() {
        if (reticleOverlay == null) {
            reticleOverlay = TargetReticleOverlay(this).also { it.show() }
        }
        if (hudOverlay != null) return
        hudOverlay = FloatingHudOverlay(
            context = this,
            onTogglePlayPause = {
                isPaused = !isPaused
                if (isPaused) reticleOverlay?.clear()
                val msg = if (isPaused) "Paused — Tap Play to resume" else "AI Active — Scanning screen..."
                hudOverlay?.updateStatus(msg, isMopUp = false, isPaused = isPaused)
            },
            onToggleWatchLearn = {
                if (watchAndLearn.isCurrentlyRecording()) {
                    val profile = watchAndLearn.stopAndFinalize()
                    hudOverlay?.updateStatus("Learned ${profile.steps.size} steps! Ready to run", isMopUp = false, isPaused = isPaused)
                } else {
                    isPaused = true
                    watchAndLearn.startRecording()
                    hudOverlay?.updateStatus("Watch & Learn ON — Play 1 run manually", isMopUp = false, isPaused = true)
                }
            },
            onSnipAttackTemplate = {
                val frame = acquireLatestBitmap()
                if (frame != null) {
                    val ok = snipper.saveTemplateFromScreen(frame, viewport, SnipTemplateKey.ATTACK_BUTTON, viewport.attackButton)
                    frame.recycle()
                    val msg = if (ok) "Snipped Attack template for your device!" else "Snip failed — retry in battle"
                    hudOverlay?.updateStatus(msg, isMopUp = false, isPaused = isPaused)
                }
            },
            onStopService = {
                stopSelf()
            }
        ).also { it.show() }
    }

    private fun startAutomationLoop() {
        loopJob?.cancel()
        loopJob = serviceScope.launch {
            while (isActive) {
                try {
                    if (isPaused) {
                        delay(400L)
                        continue
                    }
                    if (completedRuns >= currentConfig.maxAutoRuns) {
                        isPaused = true
                        hudOverlay?.updateStatus("Target runs ($completedRuns) complete!", isMopUp = false, isPaused = true)
                        delay(1000L)
                        continue
                    }

                    val frame = acquireLatestBitmap()
                    if (frame == null) {
                        delay(350L)
                        continue
                    }

                    val snapshot = analyzer.analyze(frame)
                    val supportCandidates = if (snapshot.phase == BattlePhase.SUPPORT_SELECT_SCREEN) {
                        analyzer.analyzeSupportCandidates(frame)
                    } else {
                        emptyList()
                    }
                    val lottoState = if (currentConfig.mode != AutomationMode.BATTLE_AUTOPILOT) {
                        analyzer.analyzeLottoState(frame)
                    } else {
                        null
                    }
                    frame.recycle()

                    if (snapshot.phase == BattlePhase.SKILL_PHASE || snapshot.phase == BattlePhase.CARD_PHASE) {
                        wasInBattleThisRun = true
                    }

                    val decision = brain.decideForMode(
                        snapshot = snapshot,
                        config = currentConfig,
                        learnedProfile = watchAndLearn.activeProfile,
                        supportCandidates = supportCandidates,
                        lottoState = lottoState
                    )
                    val shouldPause = decision.action is BattleAction.Wait &&
                        decision.action.reason.contains("Full", ignoreCase = true)
                    if (shouldPause) isPaused = true
                    hudOverlay?.updateStatus(decision.thoughtBubble, decision.isMopUpMode, isPaused = shouldPause)

                    executeAction(decision.action)
                    delay(420L)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    hudOverlay?.updateStatus("Vision retry: ${t.message ?: "frame skipped"}", false, isPaused = isPaused)
                    delay(500L)
                }
            }
        }
    }

    private suspend fun executeAction(action: BattleAction) {
        val jitter = currentConfig.humanizerJitterRadiusRatio
        reticleOverlay?.updateTargets(buildReticles(action))

        when (action) {
            is BattleAction.TapEnemyTarget -> TacticalInputEngine.tapHumanized(viewport.enemyTarget(action.enemySlot), jitter)
            is BattleAction.UseServantSkill -> {
                TacticalInputEngine.tapHumanized(viewport.skillButton(action.servantSlot, action.skillIndex), jitter)
                if (action.targetServantSlot != null) {
                    delay(550L)
                    TacticalInputEngine.tapHumanized(viewport.skillTargetServant(action.targetServantSlot), jitter)
                }
            }
            is BattleAction.SelectSkillTarget -> TacticalInputEngine.tapHumanized(viewport.skillTargetServant(action.targetServantSlot), jitter)
            is BattleAction.UseMasterSkill -> {
                TacticalInputEngine.tapHumanized(viewport.masterSkillMenuButton, jitter)
                delay(420L)
                TacticalInputEngine.tapHumanized(viewport.masterSkillButton(action.skillIndex), jitter)
                if (action.targetServantSlot != null) {
                    delay(500L)
                    TacticalInputEngine.tapHumanized(viewport.skillTargetServant(action.targetServantSlot), jitter)
                }
            }
            is BattleAction.OrderChangeSwap -> {
                TacticalInputEngine.tapHumanized(viewport.orderChangeSlot(action.frontSlot), jitter)
                delay(280L)
                TacticalInputEngine.tapHumanized(viewport.orderChangeSlot(action.backSlot), jitter)
                delay(280L)
                TacticalInputEngine.tapHumanized(viewport.orderChangeConfirmButton, jitter)
            }
            is BattleAction.OpenAttackMenu -> TacticalInputEngine.tapHumanized(viewport.attackButton, jitter)
            is BattleAction.ExecuteCardChain -> {
                for (cardId in action.cardIds) {
                    val region = if (cardId >= 5) {
                        viewport.npCardSlot(cardId - 5)
                    } else {
                        viewport.faceCardSlot(cardId)
                    }
                    TacticalInputEngine.tapHumanized(region, jitter)
                    delay(180L)
                }
            }
            is BattleAction.TapResultNext -> {
                TacticalInputEngine.tapHumanized(viewport.resultNextButton, jitter)
                if (wasInBattleThisRun) {
                    completedRuns++
                    wasInBattleThisRun = false
                }
            }
            is BattleAction.TapRepeatQuest -> TacticalInputEngine.tapHumanized(viewport.repeatQuestButton, jitter)
            is BattleAction.RefillApple -> {
                TacticalInputEngine.tapHumanized(viewport.appleOptionButton(action.appleType), jitter)
                if (action.appleType != AppleType.NONE) {
                    delay(480L)
                    TacticalInputEngine.tapHumanized(viewport.appleConfirmButton, jitter)
                } else {
                    isPaused = true
                }
            }
            is BattleAction.PickBestSupport -> TacticalInputEngine.tapHumanized(viewport.firstSupportSlot, jitter)
            is BattleAction.SelectSupportSlot -> TacticalInputEngine.tapHumanized(viewport.supportServantSlot(action.slotIndex), jitter)
            is BattleAction.ScrollSupportList -> {
                val cx = viewport.gameBounds.centerX
                val startY = viewport.gameBounds.top + viewport.gameHeight * 0.72f
                val endY = viewport.gameBounds.top + viewport.gameHeight * 0.32f
                TacticalInputEngine.swipeHumanized(cx, startY, cx, endY)
            }
            is BattleAction.RefreshSupportList -> {
                TacticalInputEngine.tapHumanized(viewport.supportRefreshButton, jitter)
                delay(420L)
                TacticalInputEngine.tapHumanized(viewport.supportRefreshConfirmButton, jitter)
            }
            is BattleAction.TapLottoSpin -> TacticalInputEngine.tapHumanized(viewport.lottoSpinButton, jitter)
            is BattleAction.TapLottoReset -> {
                TacticalInputEngine.tapHumanized(viewport.lottoResetButton, jitter)
                delay(450L)
                TacticalInputEngine.tapHumanized(viewport.lottoResetConfirmButton, jitter)
            }
            is BattleAction.Wait -> delay(450L)
        }
    }

    private fun buildReticles(action: BattleAction): List<TargetReticle> = when (action) {
        is BattleAction.TapEnemyTarget -> listOf(TargetReticle(viewport.enemyTarget(action.enemySlot), "BOSS LOCK", true))
        is BattleAction.UseServantSkill -> buildList {
            add(TargetReticle(viewport.skillButton(action.servantSlot, action.skillIndex), "SKILL", true))
            if (action.targetServantSlot != null) {
                add(TargetReticle(viewport.skillTargetServant(action.targetServantSlot), "TARGET", false))
            }
        }
        is BattleAction.SelectSkillTarget -> listOf(TargetReticle(viewport.skillTargetServant(action.targetServantSlot), "TARGET", true))
        is BattleAction.UseMasterSkill -> listOf(TargetReticle(viewport.masterSkillButton(action.skillIndex), "MASTER", true))
        is BattleAction.OpenAttackMenu -> listOf(TargetReticle(viewport.attackButton, "ATTACK", true))
        is BattleAction.ExecuteCardChain -> action.cardIds.mapIndexed { idx, cardId ->
            val r = if (cardId >= 5) viewport.npCardSlot(cardId - 5) else viewport.faceCardSlot(cardId)
            TargetReticle(r, "CARD #${idx + 1}", idx == 0)
        }
        is BattleAction.SelectSupportSlot -> listOf(TargetReticle(viewport.supportServantSlot(action.slotIndex), "SUPPORT", true))
        is BattleAction.RefreshSupportList -> listOf(TargetReticle(viewport.supportRefreshButton, "REFRESH", true))
        is BattleAction.TapLottoSpin -> listOf(TargetReticle(viewport.lottoSpinButton, "10x SPIN", true))
        is BattleAction.TapLottoReset -> listOf(TargetReticle(viewport.lottoResetButton, "RESET BOX", true))
        is BattleAction.TapResultNext -> listOf(TargetReticle(viewport.resultNextButton, "NEXT", true))
        is BattleAction.TapRepeatQuest -> listOf(TargetReticle(viewport.repeatQuestButton, "REPEAT", true))
        is BattleAction.RefillApple -> listOf(TargetReticle(viewport.appleOptionButton(action.appleType), "APPLE", true))
        else -> emptyList()
    }

    private fun acquireLatestBitmap(): Bitmap? {
        val image = imageReader?.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            if (rowPadding > 0) {
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
                bitmap.recycle()
                cropped
            } else {
                bitmap
            }
        } finally {
            image.close()
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("FGO Autopilot Active (HUD + Pass-Through Target Reticle)")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        loopJob?.cancel()
        serviceScope.cancel()
        hudOverlay?.dismiss()
        reticleOverlay?.dismiss()
        virtualDisplay?.release()
        imageReader?.close()
        projectionCallback?.let { mediaProjection?.unregisterCallback(it) }
        mediaProjection?.stop()
    }
}
