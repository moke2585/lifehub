package com.lifehub.app.host

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.lifehub.app.R
import com.lifehub.app.qr.decodeQrLuma
import com.lifehub.pluginapi.PluginQrScanContract

/**
 * 宿主内置扫码页：Camera2 预览 + ZXing 本地解码二维码。
 *
 * 只由声明并获授权 `device.scan` 的插件通过 [com.lifehub.pluginapi.PluginActionResult.RequestQrScan]
 * 触发；取消或权限被拒时返回 RESULT_CANCELED，识别成功返回 RESULT_OK 并在 extras 中携带文本。
 */
class HostQrScanActivity : ComponentActivity() {

    private var textureView: TextureView? = null
    private var previewSurface: Surface? = null
    @Volatile
    private var cameraDevice: CameraDevice? = null
    @Volatile
    private var cameraOpening = false
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    @Volatile
    private var delivered = false
    private var permissionRequested = false
    private var lastDecodeAt = 0L
    private var titleText = ""
    private var hintText = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (textureView?.isAvailable == true) startCamera()
        } else {
            finishWithError(getString(R.string.scan_qr_permission_message))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        delivered = false
        titleText = intent.getStringExtra(EXTRA_TITLE).orEmpty().trim()
            .ifBlank { getString(R.string.scan_qr_default_title) }
            .take(PluginQrScanContract.MAX_TITLE_LENGTH)
        hintText = intent.getStringExtra(EXTRA_HINT).orEmpty().trim()
            .ifBlank { getString(R.string.scan_qr_default_hint) }
            .take(PluginQrScanContract.MAX_HINT_LENGTH)
        buildUi()
        if (!hasCameraPermission()) {
            if (!permissionRequested) {
                permissionRequested = true
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        } else if (textureView?.isAvailable == true) {
            startCamera()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!delivered && hasCameraPermission() && textureView?.isAvailable == true) {
            startCamera()
        }
    }

    override fun onPause() {
        closeCamera()
        super.onPause()
    }

    override fun onDestroy() {
        closeCamera()
        super.onDestroy()
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun buildUi() {
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val root = FrameLayout(this).apply {
            setBackgroundColor(AndroidColor.BLACK)
        }
        val texture = TextureView(this).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(
                    surface: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) {
                    if (!delivered && hasCameraPermission()) startCamera()
                }

                override fun onSurfaceTextureSizeChanged(
                    surface: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) = Unit

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
        textureView = texture
        root.addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(ScanOverlayView(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val titleView = TextView(this).apply {
            text = titleText
            setTextColor(AndroidColor.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 1f, AndroidColor.BLACK)
        }
        root.addView(
            titleView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = dp(64) },
        )

        val cancelView = TextView(this).apply {
            text = getString(R.string.scan_qr_cancel)
            setTextColor(AndroidColor.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { finishCancelled() }
        }
        root.addView(
            cancelView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply {
                    topMargin = dp(24)
                    leftMargin = dp(12)
                },
        )

        val hintView = TextView(this).apply {
            text = hintText
            setTextColor(AndroidColor.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 1f, AndroidColor.BLACK)
        }
        root.addView(
            hintView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply {
                    bottomMargin = dp(72)
                    leftMargin = dp(24)
                    rightMargin = dp(24)
                },
        )
        setContentView(root)
    }

    @SuppressLint("MissingPermission") // 下方 hasCameraPermission() 与 onCreate 权限请求保证已授权
    private fun startCamera() {
        if (cameraDevice != null || cameraOpening || delivered) return
        if (!hasCameraPermission()) return
        val texture = textureView?.surfaceTexture ?: return
        try {
            if (backgroundThread == null) {
                val thread = HandlerThread("lifehub-qr-scan").also { it.start() }
                backgroundThread = thread
                backgroundHandler = Handler(thread.looper)
            }
            val handler = backgroundHandler ?: return
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = chooseCameraId(manager) ?: run {
                finishWithError(getString(R.string.scan_qr_camera_error, "无可用摄像头"))
                return
            }
            val characteristics = manager.getCameraCharacteristics(cameraId)
            val size = choosePreviewSize(characteristics) ?: run {
                finishWithError(getString(R.string.scan_qr_camera_error, "不支持的相机输出尺寸"))
                return
            }
            texture.setDefaultBufferSize(size.width, size.height)
            val surface = Surface(texture)
            previewSurface = surface
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ onFrame(it) }, handler)
            cameraOpening = true
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraOpening = false
                        if (delivered) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createCaptureSession(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        cameraOpening = false
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        cameraOpening = false
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                        runOnUiThread {
                            if (!delivered) {
                                finishWithError(getString(R.string.scan_qr_camera_error, error.toString()))
                            }
                        }
                    }
                },
                handler,
            )
        } catch (error: Exception) {
            cameraOpening = false
            finishWithError(getString(R.string.scan_qr_camera_error, error.message ?: "未知错误"))
        }
    }

    @Suppress("DEPRECATION")
    private fun createCaptureSession(camera: CameraDevice) {
        val reader = imageReader ?: return
        val preview = previewSurface ?: return
        try {
            camera.createCaptureSession(
                listOf(preview, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraDevice == null) {
                            session.close()
                            return
                        }
                        captureSession = session
                        try {
                            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            builder.addTarget(preview)
                            builder.addTarget(reader.surface)
                            builder.set(
                                CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                            )
                            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
                        } catch (error: Exception) {
                            runOnUiThread {
                                finishWithError(
                                    getString(R.string.scan_qr_camera_error, error.message ?: "未知错误"),
                                )
                            }
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        runOnUiThread {
                            finishWithError(getString(R.string.scan_qr_camera_error, "相机会话配置失败"))
                        }
                    }
                },
                backgroundHandler,
            )
        } catch (error: Exception) {
            runOnUiThread {
                finishWithError(getString(R.string.scan_qr_camera_error, error.message ?: "未知错误"))
            }
        }
    }

    private fun onFrame(reader: ImageReader) {
        if (delivered) {
            runCatching { reader.acquireLatestImage()?.close() }
            return
        }
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastDecodeAt < DECODE_INTERVAL_MS) return
            lastDecodeAt = now
            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0) return
            val plane = image.planes.firstOrNull() ?: return
            val luma = extractLuma(plane, width, height) ?: return
            val text = decodeQrLuma(luma, width, height) ?: return
            runOnUiThread { deliverPayload(text) }
        } finally {
            runCatching { image.close() }
        }
    }

    private fun deliverPayload(payload: String) {
        if (delivered) return
        delivered = true
        closeCamera()
        setResult(RESULT_OK, Intent().putExtra(EXTRA_PAYLOAD, payload))
        finish()
    }

    private fun finishCancelled() {
        if (delivered) return
        delivered = true
        closeCamera()
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun finishWithError(message: String) {
        if (delivered) return
        delivered = true
        closeCamera()
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, message))
        finish()
    }

    private fun closeCamera() {
        cameraOpening = false
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { previewSurface?.release() }
        previewSurface = null
        backgroundThread?.let { thread ->
            thread.quitSafely()
            runCatching { thread.join(500) }
        }
        backgroundThread = null
        backgroundHandler = null
    }

    private fun chooseCameraId(manager: CameraManager): String? {
        val ids = runCatching { manager.cameraIdList }.getOrNull().orEmpty()
        if (ids.isEmpty()) return null
        return ids.firstOrNull { id ->
            runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        } ?: ids.first()
    }

    private fun choosePreviewSize(characteristics: CameraCharacteristics): Size? {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val sizes = map.getOutputSizes(ImageFormat.YUV_420_888)
            ?.filter { it.width > 0 && it.height > 0 }
            .orEmpty()
        if (sizes.isEmpty()) return null
        val preferred = sizes.filter { it.width <= MAX_SCAN_SIZE && it.height <= MAX_SCAN_SIZE }
        return (preferred.ifEmpty { sizes }).maxByOrNull { it.width.toLong() * it.height }
    }

    private class ScanOverlayView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height) * 0.66f
            val left = (width - side) / 2f
            val top = (height - side) / 2f
            val right = left + side
            val bottom = top + side
            canvas.drawRect(0f, 0f, width.toFloat(), top, dimPaint)
            canvas.drawRect(0f, bottom, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawRect(0f, top, left, bottom, dimPaint)
            canvas.drawRect(right, top, width.toFloat(), bottom, dimPaint)

            val rect = RectF(left, top, right, bottom)
            val corner = side * 0.14f
            // 四角折线，提示取景范围
            canvas.drawLine(rect.left, rect.top + corner, rect.left, rect.top, framePaint)
            canvas.drawLine(rect.left, rect.top, rect.left + corner, rect.top, framePaint)
            canvas.drawLine(rect.right - corner, rect.top, rect.right, rect.top, framePaint)
            canvas.drawLine(rect.right, rect.top, rect.right, rect.top + corner, framePaint)
            canvas.drawLine(rect.left, rect.bottom - corner, rect.left, rect.bottom, framePaint)
            canvas.drawLine(rect.left, rect.bottom, rect.left + corner, rect.bottom, framePaint)
            canvas.drawLine(rect.right - corner, rect.bottom, rect.right, rect.bottom, framePaint)
            canvas.drawLine(rect.right, rect.bottom, rect.right, rect.bottom - corner, framePaint)
        }
    }

    companion object {
        const val EXTRA_TITLE = "qr_scan_title"
        const val EXTRA_HINT = "qr_scan_hint"
        const val EXTRA_PAYLOAD = "qr_scan_payload"
        const val EXTRA_ERROR = "qr_scan_error"

        private const val MAX_SCAN_SIZE = 1280
        private const val DECODE_INTERVAL_MS = 120L

        /** 从 YUV 的 Y 平面按行跨度提取亮度数组；跨度异常时返回 null。 */
        internal fun extractLuma(plane: Image.Plane, width: Int, height: Int): ByteArray? {
            if (width <= 0 || height <= 0) return null
            if (plane.pixelStride != 1) return null
            val rowStride = plane.rowStride
            if (rowStride < width) return null
            val buffer = plane.buffer
            val limit = buffer.limit()
            val expected = width.toLong() * height.toLong()
            if (expected > Int.MAX_VALUE) return null
            val luma = ByteArray(expected.toInt())
            return runCatching {
                buffer.rewind()
                if (rowStride == width && limit >= expected) {
                    buffer.get(luma, 0, expected.toInt())
                } else {
                    for (row in 0 until height) {
                        val start = row * rowStride
                        if (start + width > limit) break
                        buffer.position(start)
                        buffer.get(luma, row * width, width)
                    }
                }
                luma
            }.getOrNull()
        }
    }
}
