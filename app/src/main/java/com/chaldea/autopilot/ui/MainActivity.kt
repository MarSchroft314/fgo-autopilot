package com.chaldea.autopilot.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.chaldea.autopilot.R
import com.chaldea.autopilot.databinding.ActivityMainBinding
import com.chaldea.autopilot.domain.AppleType
import com.chaldea.autopilot.domain.AutopilotConfig
import com.chaldea.autopilot.domain.CarrySlotPreference
import com.chaldea.autopilot.service.AutopilotAccessibilityService
import com.chaldea.autopilot.service.ScreenCaptureService
import com.google.android.material.snackbar.Snackbar

/**
 * Main setup dashboard to configure permissions, Autonomous AI parameters,
 * Mop-Up thresholds, Primary Carry slot preferences, and launch the Floating HUD.
 * Hardened with Material 3 edge-to-edge insets, Snackbar feedback, inline threshold
 * validation, and tactile scale(0.97) button physics.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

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
        setupSpinners()
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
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

    private fun setupSpinners() {
        val carryLabels = listOf(
            "Auto-Detect (Recommended)",
            "Frontline Slot 1",
            "Frontline Slot 2",
            "Frontline Slot 3"
        )
        binding.spinnerCarrySlot.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            carryLabels
        )

        val appleLabels = AppleType.entries.map { it.label }
        binding.spinnerAppleType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            appleLabels
        )
    }

    private fun setupListeners() {
        attachTactilePress(binding.btnGrantOverlay)
        attachTactilePress(binding.btnGrantAccessibility)
        attachTactilePress(binding.btnLaunchAutopilot)

        binding.btnGrantOverlay.setOnClickListener { openOverlaySettings() }
        binding.btnGrantAccessibility.setOnClickListener { openAccessibilitySettings() }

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

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTactilePress(view: View) {
        view.setOnTouchListener { v, event ->
            val animScale = Settings.Global.getFloat(
                contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            if (animScale > 0f) {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80L)
                            .setInterpolator(DecelerateInterpolator()).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140L)
                            .setInterpolator(DecelerateInterpolator()).start()
                    }
                }
            }
            false
        }
    }

    private fun saveCurrentConfig(): Boolean {
        val rawText = binding.etMopUpThreshold.text?.toString()?.trim().orEmpty()
        val parsed = rawText.toLongOrNull()
        if (parsed == null || parsed !in 1_000L..500_000L) {
            binding.tilMopUpThreshold.error = "Enter a valid HP threshold between 1,000 and 500,000"
            return false
        }
        binding.tilMopUpThreshold.error = null

        val carryPref = CarrySlotPreference.entries.getOrElse(binding.spinnerCarrySlot.selectedItemPosition) {
            CarrySlotPreference.AUTO_DETECT
        }
        val applePref = AppleType.entries.getOrElse(binding.spinnerAppleType.selectedItemPosition) {
            AppleType.COBALT
        }

        ScreenCaptureService.currentConfig = AutopilotConfig(
            mopUpHpThreshold = parsed,
            autoBossTargetLock = binding.cbBossTargetLock.isChecked,
            holdDangerSkillsUntilFinalWave = binding.cbDangerGuardrail.isChecked,
            preferredCarrySlot = carryPref,
            preferredApple = applePref
        )
        return true
    }

    private fun refreshPermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val accOk = AutopilotAccessibilityService.instance != null
        binding.tvPermissionStatus.text = buildString {
            append("Overlay HUD: ").append(if (overlayOk) "READY" else "REQUIRED")
            append("  •  Accessibility: ").append(if (accOk) "READY" else "REQUIRED")
        }
        val statusColor = if (overlayOk && accOk) R.color.accent_quick_green else R.color.accent_command_gold
        binding.tvPermissionStatus.setTextColor(ContextCompat.getColor(this, statusColor))
        binding.btnLaunchAutopilot.text = if (ScreenCaptureService.isRunning) {
            "Stop Floating Tactical HUD"
        } else {
            "Start Floating Tactical HUD"
        }
    }
}
