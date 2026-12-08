package com.example.manualcamera

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class MainActivity : Activity() {
    private lateinit var texture: TextureView
    private lateinit var status: TextView
    private lateinit var exposureInput: EditText
    private lateinit var isoInput: EditText
    private lateinit var zoomInput: EditText
    private lateinit var bitrateInput: EditText
    private lateinit var fpsInput: EditText
    private lateinit var cameraManager: CameraManager
    private var cameraId: String = ""
    private var characteristics: CameraCharacteristics? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewRequest: CaptureRequest.Builder? = null
    private var recorder: MediaRecorder? = null
    private var recording = false
    private var videoUri: Uri? = null
    private var videoFile: File? = null
    private var sensorRect: android.graphics.Rect? = null
    private var exposureRange: Range<Long> = Range(100_000L, 100_000_000L)
    private var isoRange: Range<Int> = Range(100, 1600)
    private var zoomMax = 1f
    private var videoBitrate = 12_000_000
    private var exposureNs = 10_000_000L
    private var iso = 400
    private var zoom = 1f
    private var videoFps = 30
    private val requestCode = 41

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        cameraManager = getSystemService(CAMERA_SERVICE) as CameraManager
        if (hasPermissions()) openCamera() else ActivityCompat.requestPermissions(
            this, arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), requestCode
        )
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xFF101418.toInt())
        }
        texture = TextureView(this)
        root.addView(texture, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply {
            text = "Ожидание камеры…"
            setTextColor(0xFFECEFF1.toInt())
            textSize = 12f
            setPadding(0, 8, 0, 8)
        }
        root.addView(status)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        exposureInput = addField(controls, "Выдержка, с", "0.01")
        isoInput = addField(controls, "ISO", "400")
        zoomInput = addField(controls, "Зум", "1.0")
        bitrateInput = addField(controls, "Битрейт видео, Мбит/с", "12")
        fpsInput = addField(controls, "FPS видео (40–20000)", "30")
        val apply = Button(this).apply {
            text = "Применить настройки"
            setOnClickListener { applySettings() }
        }
        controls.addView(apply)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "Фото"
            setOnClickListener { takePhoto() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(Button(this).apply {
            text = "Начать видео"
            setOnClickListener { if (recording) stopRecording() else startRecording() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(buttons)
        val scroll = ScrollView(this).apply { addView(controls) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                if (hasPermissions() && device == null) openCamera()
                else createPreviewSession()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    private fun addField(parent: LinearLayout, label: String, value: String): EditText {
        val tv = TextView(this).apply {
            text = label
            setTextColor(0xFFCFD8DC.toInt())
            textSize = 12f
        }
        parent.addView(tv)
        val edit = EditText(this).apply {
            setSingleLine(true)
            setText(value)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF90A4AE.toInt())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(8, 2, 8, 2)
        }
        parent.addView(edit)
        return edit
    }

    private fun hasPermissions() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == this.requestCode && hasPermissions()) openCamera()
        else status.text = "Нужны разрешения камеры и микрофона."
    }

    @Suppress("MissingPermission")
    private fun openCamera() {
        if (!texture.isAvailable || device != null) return
        try {
            cameraId = cameraManager.cameraIdList.firstOrNull {
                cameraManager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager.cameraIdList.first()
            characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val c = characteristics!!
            sensorRect = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { exposureRange = it }
            c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { isoRange = it }
            zoomMax = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            exposureNs = exposureRange.lower.coerceAtMost(10_000_000L).coerceAtLeast(exposureRange.lower)
            iso = isoRange.lower.coerceAtMost(400).coerceAtLeast(isoRange.lower)
            zoom = 1f
            status.text = "Камера: $cameraId · ISO ${isoRange.lower}–${isoRange.upper} · зум до ${"%.1f".format(zoomMax)}×"
            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    createPreviewSession()
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); device = null }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close(); device = null
                    status.text = "Ошибка камеры: $error"
                }
            }, null)
        } catch (e: Exception) { status.text = "Не удалось открыть камеру: ${e.message}" }
    }

    private fun createPreviewSession() {
        val camera = device ?: return
        if (!texture.isAvailable || recording) return
        try {
            val st = texture.surfaceTexture ?: return
            st.setDefaultBufferSize(1920, 1080)
            val surface = Surface(st)
            previewRequest = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    applyRequestSettings()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { status.text = "Не удалось настроить предпросмотр" }
            }, null)
        } catch (e: Exception) { status.text = "Ошибка предпросмотра: ${e.message}" }
    }

    private fun readSettings() {
        // Выдержка: пользователь вводит секунды, конвертируем в наносекунды
        val exposureSec = exposureInput.text.toString().toDoubleOrNull() ?: (exposureNs / 1_000_000_000.0)
        exposureNs = (exposureSec * 1_000_000_000.0).toLong()

        iso = isoInput.text.toString().toIntOrNull() ?: iso
        zoom = zoomInput.text.toString().toFloatOrNull() ?: zoom

        // Битрейт: пользователь вводит Мбит/с, конвертируем в бит/с
        val bitrateMbps = bitrateInput.text.toString().toDoubleOrNull() ?: (videoBitrate / 1_000_000.0)
        videoBitrate = (bitrateMbps * 1_000_000.0).toInt()

        videoFps = fpsInput.text.toString().toIntOrNull()?.coerceIn(1, 20000) ?: videoFps

        // Ограничения сняты — пользователь вводит что хочет
        videoBitrate = videoBitrate.coerceIn(250_000, 100_000_000)

        // Обновляем поля в удобных единицах
        exposureInput.setText("%.4f".format(Locale.US, exposureNs / 1_000_000_000.0))
        isoInput.setText(iso.toString())
        zoomInput.setText("%.2f".format(Locale.US, zoom))
        bitrateInput.setText("%.1f".format(Locale.US, videoBitrate / 1_000_000.0))
        fpsInput.setText(videoFps.toString())
    }

    private fun applySettings() {
        readSettings()
        applyRequestSettings()
        val exposureSec = "%.4f".format(Locale.US, exposureNs / 1_000_000_000.0)
        val bitrateMbps = "%.1f".format(Locale.US, videoBitrate / 1_000_000.0)
        status.text = "Применено: выдержка ${exposureSec}с · ISO $iso · зум ${"%.2f".format(zoom)}× · битрейт ${bitrateMbps} Мбит/с"
    }

    private fun applyRequestSettings() {
        val builder = previewRequest ?: return
        val s = session ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, max(exposureNs, 33_333_333L))
            setZoom(builder)
            s.setRepeatingRequest(builder.build(), null, null)
        } catch (e: Exception) { status.text = "Камера отклонила параметры: ${e.message}" }
    }

    private fun setZoom(builder: CaptureRequest.Builder) {
        val rect = sensorRect ?: return
        val ratio = zoom.coerceAtLeast(1f)
        val cropW = (rect.width() / ratio).toInt()
        val cropH = (rect.height() / ratio).toInt()
        val left = rect.centerX() - cropW / 2
        val top = rect.centerY() - cropH / 2
        builder.set(CaptureRequest.SCALER_CROP_REGION,
            android.graphics.Rect(left, top, left + cropW, top + cropH))
    }

    private fun takePhoto() {
        if (recording) { status.text = "Остановите видео перед съёмкой фото"; return }
        val camera = device ?: return
        readSettings()
        try {
            val reader = android.media.ImageReader.newInstance(1920, 1080, android.graphics.ImageFormat.JPEG, 1)
            val output = createImageOutput()
            reader.setOnImageAvailableListener({ r ->
                r.acquireNextImage()?.use { image ->
                    contentResolver.openOutputStream(output)?.use { stream ->
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        stream.write(bytes)
                    }
                }
                runOnUiThread { status.text = "Фото сохранено в галерею" }
                reader.close()
            }, null)
            val capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
                set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                setZoom(this)
            }
            camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(photoSession: CameraCaptureSession) {
                    photoSession.capture(capture.build(), object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                            createPreviewSession()
                            photoSession.close()
                        }
                    }, null)
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    status.text = "Не удалось сделать фото"
                    reader.close()
                }
            }, null)
        } catch (e: Exception) { status.text = "Ошибка фото: ${e.message}" }
    }

    private fun createImageOutput(): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "ManualCamera_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ManualCamera")
        }
        return contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
    }

    private fun startRecording() {
        val camera = device ?: return
        readSettings()
        try {
            val outputValues = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "ManualCamera_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ManualCamera")
            }
            videoUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, outputValues)
            val descriptor = contentResolver.openFileDescriptor(videoUri!!, "w")!!
            val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = mr
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setOutputFile(descriptor.fileDescriptor)
            mr.setVideoEncodingBitRate(videoBitrate)
            mr.setVideoFrameRate(videoFps)
            mr.setVideoSize(1920, 1080)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.prepare()
            val previewSurface = Surface(texture.surfaceTexture)
            val recordSurface = mr.surface
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(previewSurface)
                addTarget(recordSurface)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
                set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                setZoom(this)
            }
            camera.createCaptureSession(listOf(previewSurface, recordSurface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        s.setRepeatingRequest(request.build(), null, null)
                        mr.start()
                        recording = true
                        val bitrateMbps = "%.1f".format(Locale.US, videoBitrate / 1_000_000.0)
                        runOnUiThread { status.text = "Идёт запись · битрейт ${bitrateMbps} Мбит/с" }
                    } catch (e: Exception) { runOnUiThread { status.text = "Не удалось начать запись: ${e.message}" } }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    runOnUiThread { status.text = "Не удалось настроить запись" }
                    releaseRecorder()
                }
            }, null)
        } catch (e: Exception) { status.text = "Ошибка записи: ${e.message}"; releaseRecorder() }
    }

    private fun stopRecording() {
        try {
            recorder?.stop()
            status.text = "Видео сохранено в галерею"
        } catch (_: Exception) {
            videoUri?.let { contentResolver.delete(it, null, null) }
            status.text = "Запись не удалось сохранить"
        } finally {
            recording = false
            releaseRecorder()
            session?.close()
            session = null
            createPreviewSession()
        }
    }

    private fun releaseRecorder() {
        try { recorder?.reset(); recorder?.release() } catch (_: Exception) {}
        recorder = null
    }

    override fun onPause() {
        super.onPause()
        if (recording) stopRecording()
        session?.close(); session = null
        device?.close(); device = null
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseRecorder()
    }
}
