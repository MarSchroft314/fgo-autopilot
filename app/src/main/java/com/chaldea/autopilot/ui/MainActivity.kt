package com.chaldea.autopilot.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.chaldea.autopilot.R
import com.chaldea.autopilot.ai.AutonomousBattleBrain
import com.chaldea.autopilot.databinding.ActivityMainBinding
import com.chaldea.autopilot.domain.*
import com.chaldea.autopilot.service.AutopilotAccessibilityService
import com.chaldea.autopilot.service.ScreenCaptureService
import com.google.android.material.snackbar.Snackbar

/**
 * Material 3 setup dashboard with single-tap ChipGroup selectors, edge-to-edge insets,
 * live device readiness status, and an on-device Dry-Run AI Brain Tester.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Foreground service still functions cleanly regardless */ }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            if (!saveCurrentConfig()) return@registerForActivityResult
            val intent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            startForegroundService(intent)
            Snackbar.make(binding.root, "Tactical HUD active — switch to FGO.", Snackbar.LENGTH_LONG).show()
            refreshPermissionStatus()
        } else {
            Snackbar.make(binding.root, "Screen capture permission is required for Live Vision.", Snackbar.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeToEdgeInsets()
        setupListeners()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun applyEdgeToEdgeInsets() {
        val basePad = resources.displayMetrics.density.let { (16f * it).toInt() }
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainScrollContainer) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.updatePadding(
                left = basePad + bars.left,
                top = basePad + bars.top,
                right = basePad + bars.right,
                bottom = basePad + bars.bottom
            )
            insets
        }
    }

    private fun setupListeners() {
        binding.btnGrantOverlay.attachTactilePress()
        binding.btnGrantAccessibility.attachTactilePress()
        binding.btnTestLotto.attachTactilePress()
        binding.btnTestMopUp.attachTactilePress()
        binding.btnTestBoss.attachTactilePress()
        binding.btnLaunchAutopilot.attachTactilePress()

        binding.btnGrantOverlay.setOnClickListener { openOverlaySettings() }
        binding.btnGrantAccessibility.setOnClickListener { openAccessibilitySettings() }

        binding.btnTestLotto.setOnClickListener { runDryRunTest(scenario = 0) }
        binding.btnTestMopUp.setOnClickListener { runDryRunTest(scenario = 1) }
        binding.btnTestBoss.setOnClickListener { runDryRunTest(scenario = 2) }

        binding.btnLaunchAutopilot.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Snackbar.make(binding.root, "Overlay HUD permission required.", Snackbar.LENGTH_LONG)
                    .setAction("Grant") { openOverlaySettings() }
                    .show()
                return@setOnClickListener
            }
            if (AutopilotAccessibilityService.instance == null) {
                Snackbar.make(binding.root, "Accessibility gesture service not active.", Snackbar.LENGTH_LONG)
                    .setAction("Enable") { openAccessibilitySettings() }
                    .show()
                return@setOnClickListener
            }
            if (!saveCurrentConfig()) return@setOnClickListener

            if (ScreenCaptureService.isRunning) {
                stopService(Intent(this, ScreenCaptureService::class.java))
                binding.btnLaunchAutopilot.text = "Start Floating Tactical HUD"
            } else {
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
            }
        }
    }

    private fun runDryRunTest(scenario: Int) {
        if (!saveCurrentConfig()) return
        val brain = AutonomousBattleBrain()
        val cfg = ScreenCaptureService.currentConfig

        val snapshot = when (scenario) {
            0 -> BattleSnapshot(
                phase = BattlePhase.SKILL_PHASE,
                currentWave = 1,
                totalWaves = 3,
                servants = listOf(
                    ServantState(0, 0, skills = listOf(SkillState(0, 0, true, SkillCategory.NP_BATTERY, true, 50))),
                    ServantState(1, 50, hasClassAdvantage = true)
                ),
                enemies = listOf(EnemyState(0, true, 65_000L, isTargeted = true))
            )
            1 -> BattleSnapshot(
                phase = BattlePhase.CARD_PHASE,
                currentWave = 1,
                totalWaves = 3,
                servants = listOf(ServantState(0, 100, hasClassAdvantage = true)),
                enemies = listOf(EnemyState(0, true, 12_500L, isTargeted = true)),
                faceCards = listOf(
                    CommandCard(0, 0, CardColor.BUSTER),
                    CommandCard(1, 0, CardColor.ARTS),
                    CommandCard(2, 0, CardColor.ARTS),
                    CommandCard(3, 1, CardColor.ARTS),
                    CommandCard(4, 1, CardColor.QUICK)
                ),
                npCards = listOf(CommandCard(5, 0, CardColor.BUSTER, isNp = true))
            )
            else -> BattleSnapshot(
                phase = BattlePhase.SKILL_PHASE,
                currentWave = 3,
                totalWaves = 3,
                servants = listOf(ServantState(0, 100, hasClassAdvantage = true)),
                enemies = listOf(
                    EnemyState(0, true, 22_000L, isTargeted = true),
                    EnemyState(1, true, 285_000L, isTargeted = false)
                )
            )
        }

        val result = brain.decideForMode(snapshot, cfg)
        binding.tvDryRunResult.text = "Thought: ${result.thoughtBubble}\nAction: ${result.action}"
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun saveCurrentConfig(): Boolean {
        val rawText = binding.etMopUpThreshold.text?.toString()?.trim().orEmpty()
        val parsed = rawText.toLongOrNull()
        if (parsed == null || parsed !in 1_000L..500_000L) {
            binding.tilMopUpThreshold.error = "Enter a valid HP threshold between 1,000 and 500,000"
            return false
        }
        binding.tilMopUpThreshold.error = null

        val modePref = when (binding.cgMode.checkedChipId) {
            R.id.chipModeLotto -> AutomationMode.LOTTO_SPINNER
            R.id.chipModeFp -> AutomationMode.FP_SUMMONER
            else -> AutomationMode.BATTLE_AUTOPILOT
        }

        val carryPref = when (binding.cgCarrySlot.checkedChipId) {
            R.id.chipCarry1 -> CarrySlotPreference.SLOT_1
            R.id.chipCarry2 -> CarrySlotPreference.SLOT_2
            R.id.chipCarry3 -> CarrySlotPreference.SLOT_3
            else -> CarrySlotPreference.AUTO_DETECT
        }

        val applePref = when (binding.cgApple.checkedChipId) {
            R.id.chipAppleGolden -> AppleType.GOLDEN
            R.id.chipAppleSilver -> AppleType.SILVER
            R.id.chipAppleBronze -> AppleType.BRONZE
            R.id.chipAppleNone -> AppleType.NONE
            else -> AppleType.COBALT
        }

        ScreenCaptureService.currentConfig = AutopilotConfig(
            mode = modePref,
            mopUpHpThreshold = parsed,
            autoBossTargetLock = binding.cbBossTargetLock.isChecked,
            holdDangerSkillsUntilFinalWave = binding.cbDangerGuardrail.isChecked,
            preferredCarrySlot = carryPref,
            preferredApple = applePref,
            requireMlbSupportCe = binding.cbRequireMlbCe.isChecked,
            requireMaxSupportSkills = binding.cbRequireMaxSupportSkills.isChecked
        )
        return true
    }

    private fun refreshPermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val accOk = AutopilotAccessibilityService.instance != null

        binding.tvOverlayBadge.text = if (overlayOk) "READY" else "REQUIRED"
        binding.tvOverlayBadge.setTextColor(
            ContextCompat.getColor(this, if (overlayOk) R.color.accent_quick_green else R.color.accent_command_gold)
        )

        binding.tvAccBadge.text = if (accOk) "READY" else "REQUIRED"
        binding.tvAccBadge.setTextColor(
            ContextCompat.getColor(this, if (accOk) R.color.accent_quick_green else R.color.accent_command_gold)
        )

        binding.btnLaunchAutopilot.text = if (ScreenCaptureService.isRunning) {
            "Stop Floating Tactical HUD"
        } else {
            "Start Floating Tactical HUD"
        }
    }
}
