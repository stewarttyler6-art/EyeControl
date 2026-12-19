package com.tyler.eyecontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class EyeControlService : AccessibilityService(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private lateinit var windowManager: WindowManager
    private lateinit var cursorView: CursorOverlayView
    private lateinit var cursorParams: WindowManager.LayoutParams

    private var gazeTracker: GazeTracker? = null
    private lateinit var cameraExecutor: ExecutorService
    private val mainHandler = Handler(Looper.getMainLooper())

    private var screenWidth = 1080
    private var screenHeight = 2340

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        cameraExecutor = Executors.newSingleThreadExecutor()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels

        setupCursorOverlay()
        gazeTracker = GazeTracker(this)
        startCamera()
    }

    private fun setupCursorOverlay() {
        cursorView = CursorOverlayView(this)
        val sizePx = (48 * resources.displayMetrics.density).toInt()
        cursorParams = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth / 2 - sizePx / 2
            y = screenHeight / 2 - sizePx / 2
        }
        windowManager.addView(cursorView, cursorParams)
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()

            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                processFrame(imageProxy)
            }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )
            } catch (_: Exception) {
                // Camera permission not granted yet or camera unavailable
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processFrame(imageProxy: ImageProxy) {
        try {
            val bitmap = imageProxy.toBitmap()
            val rotation = imageProxy.imageInfo.rotationDegrees
            val upright = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            } else {
                bitmap
            }

            val state = gazeTracker?.analyze(upright)
            if (state != null) {
                val targetX = state.x * screenWidth
                val targetY = state.y * screenHeight

                mainHandler.post {
                    updateCursor(targetX, targetY, state.blinkProgress)
                    if (state.blinkTriggered) {
                        performTap(targetX, targetY)
                    }
                }
            }
        } catch (_: Exception) {
            // Skip bad frame
        } finally {
            imageProxy.close()
        }
    }

    private fun updateCursor(x: Float, y: Float, blinkProgress: Float) {
        val half = cursorView.width / 2
        cursorParams.x = (x - half).toInt()
        cursorParams.y = (y - half).toInt()
        cursorView.blinkProgress = blinkProgress
        cursorView.invalidate()
        try {
            windowManager.updateViewLayout(cursorView, cursorParams)
        } catch (_: Exception) {
        }
    }

    private fun performTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        try {
            if (::cursorView.isInitialized) {
                windowManager.removeView(cursorView)
            }
        } catch (_: Exception) {
        }
        gazeTracker?.close()
        cameraExecutor.shutdown()
    }

    private class CursorOverlayView(service: AccessibilityService) : View(service) {
        var blinkProgress: Float = 0f

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            color = Color.parseColor("#00E5FF")
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#5500E5FF")
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val maxR = (minOf(width, height) / 2f) - 6f

            canvas.drawCircle(cx, cy, maxR, ringPaint)
            if (blinkProgress > 0f) {
                fillPaint.color = if (blinkProgress >= 0.95f) {
                    Color.parseColor("#CC00E676")
                } else {
                    Color.parseColor("#6600E5FF")
                }
                canvas.drawCircle(cx, cy, maxR * blinkProgress, fillPaint)
            } else {
                canvas.drawCircle(cx, cy, 5f, ringPaint)
            }
        }
    }
}
