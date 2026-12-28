package com.ace6jly.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Range
import android.util.Size
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File

class HouService : Service() {

    companion object {
        const val ACTION_TOGGLE_FRONT = "com.ace6jly.app.ACTION_TOGGLE_FRONT"
        const val ACTION_TOGGLE_BACK = "com.ace6jly.app.ACTION_TOGGLE_BACK"
        const val ACTION_STOP_ALL = "com.ace6jly.app.ACTION_STOP_ALL"
        const val ACTION_STATE_CHANGED = "com.ace6jly.app.ACTION_STATE_CHANGED"

        private const val CHANNEL_ID = "ace_dashcam_channel"
        private const val NOTIFICATION_ID = 10086

        @Volatile
        var isFrontRecording: Boolean = false
            private set

        @Volatile
        var isBackRecording: Boolean = false
            private set

        @Volatile
        var statusMessage: String = "待机中"
            private set

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, HouService::class.java).apply {
                this.action = action
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private lateinit var cameraManager: CameraManager
    private lateinit var cameraThread: HandlerThread
    private lateinit var cameraHandler: Handler
    private val mainHandler = Handler(Looper.getMainLooper())

    private var frontSession: RecorderSession? = null
    private var backSession: RecorderSession? = null
    private var audioOwner: CameraSide? = null
    override fun onCreate() {
        super.onCreate()
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        cameraThread = HandlerThread("AceCameraEngine").apply { start() }
        cameraHandler = Handler(cameraThread.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        when (intent?.action) {
            ACTION_TOGGLE_FRONT -> {
                if (isFrontRecording) stopCameraRecording(CameraSide.FRONT)
                else startCameraRecording(CameraSide.FRONT)
            }
            ACTION_TOGGLE_BACK -> {
                if (isBackRecording) stopCameraRecording(CameraSide.BACK)
                else startCameraRecording(CameraSide.BACK)
            }
            ACTION_STOP_ALL -> stopAllAndFinish()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMic = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (hasMic) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCameraRecording(side: CameraSide) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showToast("请先授予相机权限")
            checkStopServiceIfIdle()
            return
        }

        val profile = ConfigManager.loadProfile(this, side)
        val cameraId = findCameraId(side)
        if (cameraId == null) {
            showToast("未找到${side.displayName}")
            checkStopServiceIfIdle()
            return
        }

        enforceFolderQuota(profile)

        val useMic = (audioOwner == null) &&
                (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        if (useMic) {
            audioOwner = side
        }
        val session = RecorderSession(
            context = this,
            cameraManager = cameraManager,
            cameraHandler = cameraHandler,
            cameraId = cameraId,
            profile = profile,
            withAudio = useMic,
            onStarted = { actualSize, actualFps ->
                if (side == CameraSide.FRONT) isFrontRecording = true else isBackRecording = true
                val resTag = if (actualSize.width >= 3840) "4K" else "1080P"
                showToast("${side.displayName}开始录制 ($resTag ${actualFps}fps)")
                broadcastState()
            },
            onError = { msg ->
                showToast(msg)
                if (audioOwner == side) audioOwner = null
                if (side == CameraSide.FRONT) {
                    isFrontRecording = false
                    frontSession = null
                } else {
                    isBackRecording = false
                    backSession = null
                }
                broadcastState()
                checkStopServiceIfIdle()
            },
            onFileSaved = { savedFile ->
                scanMediaFile(savedFile)
                enforceFolderQuota(profile)
            }
        )

        if (side == CameraSide.FRONT) frontSession = session else backSession = session
        session.start()
    }

    private fun stopCameraRecording(side: CameraSide) {
        val session = if (side == CameraSide.FRONT) frontSession else backSession
        session?.stopAndRelease { savedFile ->
            if (savedFile != null && savedFile.exists()) {
                scanMediaFile(savedFile)
                showToast("${side.displayName}已保存: ${savedFile.name}")
            }
        }
        if (side == CameraSide.FRONT) {
            frontSession = null
            isFrontRecording = false
        } else {
            backSession = null
            isBackRecording = false
        }
        if (audioOwner == side) audioOwner = null
        broadcastState()
        checkStopServiceIfIdle()
    }

    private fun stopAllAndFinish() {
        frontSession?.stopAndRelease { it?.let { f -> scanMediaFile(f) } }
        backSession?.stopAndRelease { it?.let { f -> scanMediaFile(f) } }
        frontSession = null
        backSession = null
        isFrontRecording = false
        isBackRecording = false
        audioOwner = null
        showToast("已停止全部录制并保存")
        broadcastState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun checkStopServiceIfIdle() {
        if (!isFrontRecording && !isBackRecording && frontSession == null && backSession == null) {
            broadcastState()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun broadcastState() {
        statusMessage = when {
            isFrontRecording && isBackRecording -> "前后双摄同时录制中..."
            isBackRecording -> "后置摄像头录制中..."
            isFrontRecording -> "前置摄像头录制中..."
            else -> "待机中"
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        TileSyncHelper.requestRefreshAllTiles(this)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, HouService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_back)
            .setContentTitle("行车记录助手")
            .setContentText(statusMessage)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "全部停止并保存", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "后台录像服务", NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun findCameraId(side: CameraSide): String? {
        val targetFacing = if (side == CameraSide.FRONT) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return cameraManager.cameraIdList.firstOrNull { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.LENS_FACING) == targetFacing
        }
    }

    private fun enforceFolderQuota(profile: CameraProfile) {
        try {
            val dir = File(profile.savePath)
            if (!dir.exists() || !dir.isDirectory) return
            val maxBytes = profile.maxFolderGB.toLong() * 1024L * 1024L * 1024L
            val files = dir.listFiles { f -> f.isFile && (f.name.endsWith(".mp4") || f.name.endsWith(".mkv")) }
                ?.sortedBy { it.lastModified() }
                ?.toMutableList() ?: return

            var totalBytes = files.sumOf { it.length() }
            while (totalBytes > maxBytes && files.size > 1) {
                val oldest = files.removeAt(0)
                val len = oldest.length()
                if (oldest.delete()) {
                    totalBytes -= len
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun scanMediaFile(file: File) {
        MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), null, null)
    }

    private fun showToast(text: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        frontSession?.stopAndRelease(null)
        backSession?.stopAndRelease(null)
        cameraThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private class RecorderSession(
        private val context: Context,
        private val cameraManager: CameraManager,
        private val cameraHandler: Handler,
        private val cameraId: String,
        private val profile: CameraProfile,
        private val withAudio: Boolean,
        private val onStarted: (Size, Int) -> Unit,
        private val onError: (String) -> Unit,
        private val onFileSaved: (File) -> Unit
    ) {
        private var cameraDevice: CameraDevice? = null
        private var captureSession: CameraCaptureSession? = null
        private var mediaRecorder: MediaRecorder? = null
        private var currentFile: File? = null
        private var isHighSpeedMode = false
        private var chosenSize = Size(1920, 1080)
        private var chosenFps = 30
        private var isClosed = false

        private val sliceRunnable = Runnable { rotateNextSlice() }

        @SuppressLint("MissingPermission")
        fun start() {
            cameraHandler.post {
                try {
                    resolveBestCapability()
                    prepareMediaRecorder()
                    cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            if (isClosed) { camera.close(); return }
                            cameraDevice = camera
                            createRecordSession()
                        }
                        override fun onDisconnected(camera: CameraDevice) {
                            camera.close()
                            onError("${profile.side.displayName}已断开")
                        }
                        override fun onError(camera: CameraDevice, error: Int) {
                            camera.close()
                            onError("${profile.side.displayName}打开失败(错误码:$error)")
                        }
                    }, cameraHandler)
                } catch (e: Exception) {
                    onError("启动异常: ${e.message}")
                }
            }
        }

        private fun resolveBestCapability() {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
            val desiredSize = if (profile.is4K) Size(3840, 2160) else Size(1920, 1080)
            val normalSizes = map.getOutputSizes(MediaRecorder::class.java)?.toList() ?: emptyList()

            if (profile.fps >= 120) {
                val hsSizes = map.highSpeedVideoSizes?.toList() ?: emptyList()
                val matchHs = hsSizes.firstOrNull { it == desiredSize } ?: hsSizes.firstOrNull { it == Size(1920, 1080) }
                if (matchHs != null) {
                    val maxRange = map.getHighSpeedVideoFpsRangesFor(matchHs)?.maxByOrNull { it.upper }
                    if (maxRange != null && maxRange.upper >= 120) {
                        chosenSize = matchHs; chosenFps = 120; isHighSpeedMode = true; return
                    }
                }
            }
            isHighSpeedMode = false
            chosenSize = normalSizes.firstOrNull { it == desiredSize } ?: normalSizes.firstOrNull { it == Size(1920, 1080) } ?: Size(1920, 1080)
            val maxSupportedFps = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.maxOfOrNull { it.upper } ?: 30
            chosenFps = minOf(profile.fps, maxSupportedFps).coerceAtMost(60)
        }
        @Suppress("DEPRECATION")
        private fun prepareMediaRecorder() {
            val file = profile.buildOutputFile(context)
            currentFile = file
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            if (withAudio) recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setOutputFile(file.absolutePath)

            val bitRate = when {
                chosenSize.width >= 3840 && chosenFps >= 60 -> 50_000_000
                chosenSize.width >= 3840 -> 35_000_000
                chosenFps >= 120 -> 28_000_000
                chosenFps >= 60 -> 18_000_000
                else -> 12_000_000
            }
            recorder.setVideoEncodingBitRate(bitRate)
            recorder.setVideoFrameRate(chosenFps)
            recorder.setVideoSize(chosenSize.width, chosenSize.height)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withAudio) {
                recorder.setAudioEncodingBitRate(128_000)
                recorder.setAudioSamplingRate(44100)
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            }
            val sensorOrientation = cameraManager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            recorder.setOrientationHint(sensorOrientation)
            recorder.prepare()
            mediaRecorder = recorder
        }

        @Suppress("DEPRECATION")
        private fun createRecordSession() {
            val device = cameraDevice ?: return
            val recorder = mediaRecorder ?: return
            val surface = recorder.surface
            if (isHighSpeedMode) {
                device.createConstrainedHighSpeedCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (isClosed) return
                        captureSession = session
                        val hs = session as CameraConstrainedHighSpeedCaptureSession
                        val req = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(surface); set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(chosenFps, chosenFps))
                        }
                        hs.setRepeatingBurst(hs.createHighSpeedRequestList(req.build()), null, cameraHandler)
                        recorder.start(); scheduleNextSlice(); onStarted(chosenSize, chosenFps)
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) = onError("高帧率会话配置失败")
                }, cameraHandler)
            } else {
                device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (isClosed) return
                        captureSession = session
                        val req = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(surface); set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(chosenFps, chosenFps))
                        }
                        session.setRepeatingRequest(req.build(), null, cameraHandler)
                        recorder.start(); scheduleNextSlice(); onStarted(chosenSize, chosenFps)
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) = onError("录制会话配置失败")
                }, cameraHandler)
            }
        }

        private fun scheduleNextSlice() {
            cameraHandler.removeCallbacks(sliceRunnable)
            cameraHandler.postDelayed(sliceRunnable, profile.sliceMinutes * 60 * 1000L)
        }

        private fun rotateNextSlice() {
            if (isClosed) return
            try {
                val old = currentFile
                val next = profile.buildOutputFile(context)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mediaRecorder?.setNextOutputFile(next)
                    currentFile = next; old?.let { onFileSaved(it) }; scheduleNextSlice()
                }
            } catch (_: Exception) {
                val old = currentFile; releaseInternal(); old?.let { onFileSaved(it) }; isClosed = false; start()
            }
        }

        fun stopAndRelease(onComplete: ((File?) -> Unit)?) {
            isClosed = true
            cameraHandler.post { val saved = currentFile; releaseInternal(); onComplete?.invoke(saved) }
        }

        private fun releaseInternal() {
            cameraHandler.removeCallbacks(sliceRunnable)
            try { captureSession?.stopRepeating(); captureSession?.close() } catch (_: Exception) {}
            captureSession = null
            try { mediaRecorder?.stop() } catch (_: Exception) {}
            try { mediaRecorder?.reset(); mediaRecorder?.release() } catch (_: Exception) {}
            mediaRecorder = null
            try { cameraDevice?.close() } catch (_: Exception) {}
            cameraDevice = null
        }
    }
}
