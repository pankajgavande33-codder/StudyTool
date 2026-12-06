package com.example.studyfocus

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.example.studyfocus.databinding.ActivityMainBinding
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            // Nothing to do: the focus service works even if notifications are denied
        }

    /** Refreshes the big MM:SS text 4 times a second while a session is running. */
    private val tickRunnable = object : Runnable {
        override fun run() {
            updateTimerUi()
            if (Prefs.isFocusActive(this@MainActivity)) {
                handler.postDelayed(this, 250L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.etMinutes.setText(Prefs.getMinutes(this).toString())
        binding.etMinutes.doAfterTextChanged {
            if (!Prefs.isFocusActive(this)) {
                showIdleState()
            }
        }

        binding.btnStart.setOnClickListener { startSession() }
        binding.btnStop.setOnClickListener { stopSession() }
        binding.btnSelectApps.setOnClickListener {
            startActivity(Intent(this, AppPickerActivity::class.java))
        }
        binding.tvPermissionStatus.setOnClickListener { openNextMissingPermission() }

        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()

        // Make sure the service is running if a session is still active
        if (Prefs.isFocusActive(this) && Prefs.getEndTime(this) > System.currentTimeMillis()) {
            FocusService.start(this)
        }

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tickRunnable)
    }

    // ---------------------------------------------------------------------
    // Timer / session
    // ---------------------------------------------------------------------

    private fun startSession() {
        val minutes = binding.etMinutes.text.toString().trim().toIntOrNull()
        if (minutes == null || minutes < 1 || minutes > 600) {
            toast(R.string.toast_invalid_minutes)
            return
        }

        if (!PermissionHelper.allGranted(this)) {
            toast(R.string.toast_permissions_first)
            openNextMissingPermission()
            return
        }

        hideKeyboard()
        Prefs.setMinutes(this, minutes)
        Prefs.startSession(this, System.currentTimeMillis() + minutes * 60_000L)
        FocusService.start(this)
        toast(R.string.toast_focus_started)

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    private fun stopSession() {
        Prefs.endSession(this)
        FocusService.stop(this)
        handler.removeCallbacks(tickRunnable)
        toast(R.string.toast_focus_stopped)
        showIdleState()
    }

    private fun updateTimerUi() {
        if (!Prefs.isFocusActive(this)) {
            showIdleState()
            return
        }

        val remainingMs = Prefs.getEndTime(this) - System.currentTimeMillis()
        if (remainingMs <= 0L) {
            // Timer finished while the screen was open
            Prefs.endSession(this)
            FocusService.stop(this)
            Toast.makeText(this, R.string.session_complete, Toast.LENGTH_LONG).show()
            showIdleState()
        } else {
            val totalSeconds = (remainingMs + 999L) / 1000L
            binding.tvTimer.text = formatTime(totalSeconds)
            applyButtonState(true)
        }
    }

    private fun showIdleState() {
        val minutes = binding.etMinutes.text.toString().trim().toIntOrNull()
            ?: Prefs.DEFAULT_MINUTES
        binding.tvTimer.text = formatTime(minutes * 60L)
        applyButtonState(false)
    }

    private fun applyButtonState(active: Boolean) {
        binding.btnStart.isEnabled = !active
        binding.btnStart.alpha = if (active) 0.4f else 1f
        binding.btnStop.isEnabled = active
        binding.btnStop.alpha = if (active) 1f else 0.4f
        binding.etMinutes.isEnabled = !active
    }

    private fun formatTime(totalSeconds: Long): String {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    // ---------------------------------------------------------------------
    // Permissions
    // ---------------------------------------------------------------------

    private fun updatePermissionUi() {
        val overlay = PermissionHelper.hasOverlayPermission(this)
        val usage = PermissionHelper.hasUsageAccess(this)
        val accessibility = PermissionHelper.hasAccessibilityPermission(this)
        val allGranted = overlay && usage && accessibility

        if (allGranted) {
            binding.tvPermissionStatus.setText(R.string.permissions_ok)
            binding.tvPermissionStatus.setBackgroundResource(R.drawable.bg_rounded_green)
        } else {
            binding.tvPermissionStatus.setText(R.string.permissions_needed)
            binding.tvPermissionStatus.setBackgroundResource(R.drawable.bg_rounded_red)
        }

        val lines = mutableListOf<String>()
        lines.add(mark(overlay) + getString(R.string.perm_overlay))
        lines.add(mark(usage) + getString(R.string.perm_usage))
        lines.add(mark(accessibility) + getString(R.string.perm_accessibility))
        if (!accessibility) {
            lines.add("")
            lines.add(getString(R.string.hint_restricted))
        }
        binding.tvPermissionDetail.text = lines.joinToString("\n")
    }

    private fun mark(granted: Boolean): String = if (granted) "✓  " else "✗  "

    private fun openNextMissingPermission() {
        try {
            when {
                !PermissionHelper.hasOverlayPermission(this) -> {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
                !PermissionHelper.hasUsageAccess(this) -> {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
                !PermissionHelper.hasAccessibilityPermission(this) -> {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                else -> toast(R.string.permissions_ok)
            }
        } catch (e: ActivityNotFoundException) {
            toast(R.string.toast_settings_error)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etMinutes.windowToken, 0)
        binding.etMinutes.clearFocus()
    }

    private fun toast(resId: Int) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()
    }
}
