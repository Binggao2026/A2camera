package com.example.screenoffrecorder

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var btnRecord: Button
    private lateinit var etDuration: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvSavePath: TextView
    private var isRecording = false

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            startRecording()
        } else {
            Toast.makeText(this, "请授予相机和录音权限", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        initViews()
        showDefaultSavePath()
    }

    private fun initViews() {
        btnRecord = findViewById(R.id.btnRecord)
        etDuration = findViewById(R.id.etDuration)
        tvStatus = findViewById(R.id.tvStatus)
        tvSavePath = findViewById(R.id.tvSavePath)

        btnRecord.setOnClickListener {
            if (isRecording) {
                stopRecording()
            } else {
                checkPermissionsAndStart()
            }
        }
    }

    private fun showDefaultSavePath() {
        val path = getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.absolutePath
            ?: "${filesDir.absolutePath}/Movies"
        tvSavePath.text = "保存位置：$path"
    }

    private fun checkPermissionsAndStart() {
        val permissions = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissions.launch(permissions.toTypedArray())
    }

    private fun startRecording() {
        val durationMin = etDuration.text.toString().toLongOrNull() ?: 10L
        val durationMs = durationMin * 60 * 1000

        val intent = Intent(this, RecordService::class.java).apply {
            action = RecordService.ACTION_START
            putExtra(RecordService.EXTRA_DURATION_MS, durationMs)
        }
        ContextCompat.startForegroundService(this, intent)

        isRecording = true
        btnRecord.text = "停止录制"
        btnRecord.setBackgroundColor(getColor(android.R.color.holo_red_dark))
        tvStatus.text = "录制中，息屏不中断"
        Toast.makeText(this, "录制已开始，可按电源键息屏", Toast.LENGTH_SHORT).show()
    }

    private fun stopRecording() {
        val intent = Intent(this, RecordService::class.java).apply {
            action = RecordService.ACTION_STOP
        }
        startService(intent)

        isRecording = false
        btnRecord.text = "开始录制"
        btnRecord.setBackgroundColor(getColor(com.google.android.material.R.color.design_default_color_primary))
        tvStatus.text = "已停止"
    }

    override fun onResume() {
        super.onResume()
        isRecording = RecordService.isRecording
        if (isRecording) {
            btnRecord.text = "停止录制"
            btnRecord.setBackgroundColor(getColor(android.R.color.holo_red_dark))
            tvStatus.text = "录制中"
        }
    }
}
