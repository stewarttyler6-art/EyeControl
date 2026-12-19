package com.eyecontrol.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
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
    private var cursorView: View? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var cameraExecutor: ExecutorService
    private var gazeTracker: GazeTracker? = null

    private var screenWidth = 1080
    private var screenHeight = 2340

    private var lastCursorX = 540f
    private var lastCursorY = 1170f

    override fun onServiceConnected() {
        super.onServiceConnected()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        lifecycleRegistry.currentState = Lifecycle.State.STARTED

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels

        setupCursorOverlay()
        cameraExecutor = Executors.newSingleThreadExecutor()
        startCamera()
    }

    private fun setupCursorOverlay() {
        val size = 44
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(190, 0, 230, 118))
                setStroke(4, Color.WHITE)
            }
        }

        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth / 2
            y = screenHeight / 2
        }

        windowManager.addView(dot, params)
        cursorView = dot
        cursorParams = params
    }

    private fun startCamera() {
        gazeTracker = GazeTracker(this, screenWidth, screenHeight) { event ->
            val targetX = event.normX * screenWidth
            val targetY = event.normY * screenHeight
            lastCursorX = targetX
            lastCursorY = targetY

            mainHandler.post {
                cursorParams?.let { params ->
                    params.x = (targetX - 22).toInt().coerceIn(0, screenWidth - 44)
                    params.y = (targetY - 22).toInt().coerceIn(0, screenHeight - 44)
                    windowManager.updateViewLayout(cursorView, params)
                }

                (cursorView?.background as? GradientDrawable)?.setColor(
                    if (event.isBlinking) Color.argb(220, 255, 82, 82)
                    else Color.argb(190, 0, 230, 118)
                )

                if (event.shouldTap) {
                    performTap(lastCursorX, lastCursorY)
                }
            }
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        gazeTracker?.processFrame(imageProxy)
                    }
                }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
            } catch (_: Exception) {
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun performTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        gazeTracker?.close()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        cursorView?.let { windowManager.removeView(it) }
        super.onDestroy()
    }
}
