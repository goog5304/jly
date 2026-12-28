package com.ace6jly.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var btnFront: Button
    private lateinit var btnBack: Button
    private lateinit var btnStop: Button
    private lateinit var tvStatus: TextView
    private lateinit var btnSettings: ImageButton

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUiState()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val camGranted = result[Manifest.permission.CAMERA] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!camGranted) {
            Toast.makeText(this, "需要相机权限才能录像", Toast.LENGTH_LONG).show()
        }
        checkAllFilesAccessPermission()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnFront = findViewById(R.id.btnFront)
        btnBack = findViewById(R.id.btnBack)
        btnStop = findViewById(R.id.btnStop)
        tvStatus = findViewById(R.id.tvStatus)
        btnSettings = findViewById(R.id.btnSettings)

        btnFront.setOnClickListener {
            if (ensureReady()) {
                HouService.sendAction(this, HouService.ACTION_TOGGLE_FRONT)
            }
        }

        btnBack.setOnClickListener {
            if (ensureReady()) {
                HouService.sendAction(this, HouService.ACTION_TOGGLE_BACK)
            }
        }

        btnStop.setOnClickListener {
            HouService.sendAction(this, HouService.ACTION_STOP_ALL)
        }

        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        requestBasicPermissions()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(HouService.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(stateReceiver, filter)
        }
        refreshUiState()
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
    }

    private fun refreshUiState() {
        val frontOn = HouService.isFrontRecording
        val backOn = HouService.isBackRecording

        btnFront.setBackgroundColor(if (frontOn) Color.parseColor("#E53935") else Color.parseColor("#2E3440"))
        btnFront.text = if (frontOn) "前\n(录制中)" else "前"

        btnBack.setBackgroundColor(if (backOn) Color.parseColor("#E53935") else Color.parseColor("#2E3440"))
        btnBack.text = if (backOn) "后\n(录制中)" else "后"

        tvStatus.text = HouService.statusMessage
    }

    private fun ensureReady(): Boolean {
        val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasCam) {
            requestBasicPermissions()
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            checkAllFilesAccessPermission()
            return false
        }
        return true
    }

    private fun requestBasicPermissions() {
        val perms = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun checkAllFilesAccessPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this)
                .setTitle("需要所有文件访问权限")
                .setMessage("为了将视频直接保存到自定义目录（如 /storage/emulated/0/路过的风景），请在下一页开启「允许管理所有文件」。")
                .setPositiveButton("去开启") { _, _ ->
                    try {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.parse("package:$packageName")
                        }
                        startActivity(intent)
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
                .setNegativeButton("稍后", null)
                .show()
        }
    }
}
