package com.example.camera

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import java.text.SimpleDateFormat
import java.util.*


class CameraActivity : ComponentActivity() {

    private lateinit var viewFinder: PreviewView
    private lateinit var scaleGestureDetector: ScaleGestureDetector
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var lensFacing: Int = CameraSelector.LENS_FACING_BACK
    private var flashMode: Int = ImageCapture.FLASH_MODE_OFF
    private var camera: Camera? = null
    private lateinit var thumbnailView: ImageView
    private var lastMediaUri: Uri? = null





    private val permissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera)
        viewFinder = findViewById(R.id.previewView)


        val btnTakePhoto: Button = findViewById(R.id.btn_take_photo)
        val btnRecordVideo: Button = findViewById(R.id.btn_record_video)
        val btnSwitchCamera: Button = findViewById(R.id.btn_switch_camera)
        val btnFlash: Button = findViewById(R.id.btn_flash)
        val focusOverlay: FrameLayout = findViewById(R.id.focus_overlay)
        thumbnailView = findViewById(R.id.iv_thumbnail)


        btnTakePhoto.setOnClickListener {
            takePhoto()
        }
        btnRecordVideo.setOnClickListener {
            if (recording == null) {
                    startRecording()
                    btnRecordVideo.text = "停止"
            } else {
                stopRecording()
                btnRecordVideo.text = "录像"
            }
        }
        btnSwitchCamera.setOnClickListener {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                CameraSelector.LENS_FACING_FRONT
            else
                CameraSelector.LENS_FACING_BACK
            startCamera() // 重启相机以切换摄像头
        }
        btnFlash.setOnClickListener {
            // 循环切换：AUTO -> ON -> OFF
            flashMode = when (flashMode) {
                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON
                ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_AUTO
                else -> ImageCapture.FLASH_MODE_OFF
            }
            updateFlashUI(btnFlash)

            // 重新设置ImageCapture闪光模式
            imageCapture?.flashMode = flashMode
        }
        thumbnailView.setOnClickListener {
            openGallery()
        }
        loadLatestThumbnail()


        scaleGestureDetector = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val currentRatio = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
                    val scale = detector.scaleFactor
                    val minZoom = camera?.cameraInfo?.zoomState?.value?.minZoomRatio ?: 1f
                    val maxZoom = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 10f
                    val newRatio = (currentRatio * scale).coerceIn(minZoom, maxZoom)
                    camera?.cameraControl?.setZoomRatio(newRatio)
                    return true
                }
            }
        )
        viewFinder.setOnTouchListener { v, event ->
            if (event.pointerCount == 2) {
                // 如果两指及以上，则交给scaleGestureDetector处理
                scaleGestureDetector.onTouchEvent(event)
                return@setOnTouchListener true
            } else if (event.pointerCount == 1) {
                // 只允许ACTION_UP做对焦
                if (event.action == MotionEvent.ACTION_UP) {
                    val factory = viewFinder.meteringPointFactory
                    val point = factory.createPoint(event.x, event.y)
                    focusAt(point)
                    showFocusIndicator(event.x, event.y)
                }
                // 返回true让事件继续下去
                return@setOnTouchListener true
            }
            false
        }



        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, permissions, 10)
        }

        updateFlashUI(btnFlash)
    }

    private fun loadLatestThumbnail() {
        var latestImageUri: Uri? = null
        var latestVideoUri: Uri? = null
        var latestImageTime: Long = 0
        var latestVideoTime: Long = 0

        // 查图片
        val imageCursor = contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED),
            null, null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )
        imageCursor?.use {
            if (it.moveToFirst()) {
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                latestImageUri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                latestImageTime = it.getLong(it.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
            }
        }

        // 查视频
        val videoCursor = contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_ADDED),
            null, null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )
        videoCursor?.use {
            if (it.moveToFirst()) {
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                latestVideoUri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())
                latestVideoTime = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED))
            }
        }

        // 选最新的作为缩略图
        if (latestImageTime >= latestVideoTime && latestImageUri != null) {
            lastMediaUri = latestImageUri
            Glide.with(this).load(latestImageUri).into(thumbnailView)
        } else if (latestVideoUri != null) {
            lastMediaUri = latestVideoUri
            // 用Glide加载视频缩略图
            Glide.with(this)
                .load(latestVideoUri)
                .frame(1000000) // 可选，取1s处视频帧
                .into(thumbnailView)
        }
    }


    private fun openGallery() {
        lastMediaUri?.let { uri ->
            // 自动判断图片和视频
            val mimeType = contentResolver.getType(uri) ?: "image/*"
            val intent = Intent(Intent.ACTION_VIEW)
            intent.setDataAndType(uri, mimeType)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(intent)
        } ?: run {
            Toast.makeText(this, "未找到最新媒体文件", Toast.LENGTH_SHORT).show()
        }
    }


    private fun allPermissionsGranted(): Boolean = permissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun updateFlashUI(btn: Button) {
        btn.text = when(flashMode) {
            ImageCapture.FLASH_MODE_ON -> "闪光:开"
            ImageCapture.FLASH_MODE_AUTO -> "闪光:自动"
            else -> "闪光:关"
        }
    }

    private fun focusAt(point: MeteringPoint) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            try {
                val camera = cameraProvider.bindToLifecycle(
                    this, CameraSelector.Builder().requireLensFacing(lensFacing).build(),
                    imageCapture, videoCapture
                )
                val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
                    .disableAutoCancel()
                    .build()
                camera.cameraControl.startFocusAndMetering(action)
            } catch (_: Exception) {}
        }, ContextCompat.getMainExecutor(this))
    }

    private fun showFocusIndicator(x: Float, y: Float) {
        val focusView: FocusView = findViewById(R.id.focusView)
        focusView.show(x, y)
    }


    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, permissions, 10)
            finish()
        }
    }


    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(viewFinder.surfaceProvider)
            }
            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()
            try {
                cameraProvider.unbindAll()
                imageCapture = ImageCapture.Builder()
                    .setFlashMode(flashMode)
                    .build()
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
                    .build()
                videoCapture = VideoCapture.withOutput(recorder)
                camera = cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageCapture, videoCapture
                )
            } catch (exc: Exception) {
                Toast.makeText(this, "启动相机失败: ${exc.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // 拍照方法
    fun takePhoto() {
        if (allPermissionsGranted()) {
            Toast.makeText(this, "未获得权限，无法拍照", Toast.LENGTH_SHORT).show()
            return
        }
        val capture = imageCapture ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            .format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
            }
        }
        val outputOptions = ImageCapture.OutputFileOptions
            .Builder(contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues)
            .build()
        try {
            capture.takePicture(outputOptions, ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        Toast.makeText(
                            this@CameraActivity,
                            "图片已保存: ${outputFileResults.savedUri}",
                            Toast.LENGTH_SHORT
                        ).show()
                        loadLatestThumbnail()
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Toast.makeText(
                            this@CameraActivity,
                            "拍照失败: ${exception.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        } catch (e: SecurityException) {
            Toast.makeText(this, "安全异常，权限可能被收回", Toast.LENGTH_SHORT).show()
        }
    }

    // 开始录像
    fun startRecording() {
        if (allPermissionsGranted()) {
            Toast.makeText(this, "未获得权限，无法录像", Toast.LENGTH_SHORT).show()
            return
        }
        val capture = videoCapture ?: return
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            .format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
            }
        }
        val mediaStoreOutput = MediaStoreOutputOptions
            .Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(contentValues)
            .build()
        try {
            recording = capture.output
                .prepareRecording(this, mediaStoreOutput)
                .withAudioEnabled()
                .start(ContextCompat.getMainExecutor(this)) { recordEvent ->
                    when (recordEvent) {
                        is VideoRecordEvent.Start -> {
                            Toast.makeText(this, "开始录像", Toast.LENGTH_SHORT).show()
                        }
                        is VideoRecordEvent.Finalize -> {
                            if (recordEvent.hasError()) {
                                Toast.makeText(this, "录像失败", Toast.LENGTH_SHORT).show()
                            } else {

                                Toast.makeText(this, "视频已保存", Toast.LENGTH_SHORT).show()
                                loadLatestThumbnail()
                            }
                        }
                    }
                }
        } catch (e: SecurityException) {
            Toast.makeText(this, "安全异常，权限可能被收回", Toast.LENGTH_SHORT).show()
        }
    }

    // 停止录像
    fun stopRecording() {
        try {
            recording?.stop()
            recording = null
        } catch (e: Exception) {
            Toast.makeText(this, "停止录像失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}



