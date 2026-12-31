package com.example.screenoffrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.CountDownTimer
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordService : Service() {

    companion object {
        const val ACTION_START = "action_start"
        const val ACTION_STOP = "action_stop"
        const val EXTRA_DURATION_MS = "extra_duration_ms"

        private const val CHANNEL_ID = "record_channel"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "RecordService"

        var isRecording = false
    }

    private var mediaRecorder: MediaRecorder? = null
    private var cameraDevice: CameraDevice? = null
    private var cameraManager: CameraManager? = null
    private var cameraId: String? = null
    private var countDownTimer: CountDownTimer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var outputFile: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        createNotificationChannel()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 10 * 60 * 1000)
                startRecording(durationMs)
            }
            ACTION_STOP -> stopRecording()
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ScreenOffRecorder:RecordWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun startRecording(durationMs: Long) {
        if (isRecording) return
        try {
            // 获取后置摄像头
            cameraId = cameraManager?.cameraIdList?.firstOrNull { id ->
                val chars = cameraManager?.getCameraCharacteristics(id) ?: return@firstOrNull false
                chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                        android.hardware.camera2.CameraMetadata.LENS_FACING_BACK
            } ?: cameraManager?.cameraIdList?.firstOrNull()

            // 创建输出文件
            outputFile = createOutputFile()

            // 初始化录制器
            mediaRecorder = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(outputFile?.absolutePath)
                setVideoEncodingBitRate(6000000)
                setVideoFrameRate(30)
                setVideoSize(1920, 1080)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                prepare()
            }

            // 打开相机并启动录制
            cameraManager?.openCamera(cameraId!!, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    try {
                        val surface = mediaRecorder?.surface ?: return
                        val captureRequest = camera.createCaptureRequest(
                            CameraDevice.TEMPLATE_RECORD
                        ).apply { addTarget(surface) }

                        camera.createCaptureSession(
                            listOf(surface),
                            object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                                    try {
                                        session.setRepeatingRequest(captureRequest.build(), null, null)
                                        mediaRecorder?.start()
                                        isRecording = true
                                        startCountDown(durationMs)
                                        Log.d(TAG, "录制开始: ${outputFile?.absolutePath}")
                                    } catch (e: Exception) {
                                        Log.e(TAG, "启动录制失败", e)
                                        stopSelf()
                                    }
                                }

                                override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                                    stopSelf()
                                }
                            },
                            null
                        )
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "相机配置失败", e)
                        stopSelf()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    stopSelf()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    stopSelf()
                }
            }, null)

            // 启动前台服务（必须，否则息屏会被系统杀死）
            startForeground(NOTIFICATION_ID, buildNotification("后台录像中"))

        } catch (e: Exception) {
            Log.e(TAG, "初始化录制失败", e)
            stopSelf()
        }
    }

    private fun createOutputFile(): File {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val fileName = "VID_$timeStamp.mp4"
        val moviesDir = getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)
            ?: File(filesDir, "Movies")
        moviesDir.mkdirs()
        return File(moviesDir, fileName)
    }

    private fun startCountDown(durationMs: Long) {
        countDownTimer = object : CountDownTimer(durationMs, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val min = millisUntilFinished / 60000
                val sec = (millisUntilFinished % 60000) / 1000
                updateNotification("录制中 - 剩余 ${min}分${sec}秒")
            }
            override fun onFinish() {
                stopRecording()
            }
        }.start()
    }

    private fun stopRecording() {
        isRecording = false
        countDownTimer?.cancel()
        countDownTimer = null

        try {
            mediaRecorder?.stop()
            mediaRecorder?.release()
            mediaRecorder = null
        } catch (e: Exception) {
            Log.e(TAG, "停止录制异常", e)
        }

        try {
            cameraDevice?.close()
            cameraDevice = null
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 刷新相册
        outputFile?.let {
            sendBroadcast(Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(it)))
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(content: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("息屏录像机")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(content: String) {
        val notification = buildNotification(content)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "后台录制服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "息屏录像前台服务通知" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isRecording) stopRecording()
        wakeLock?.release()
        wakeLock = null
    }
}
