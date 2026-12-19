package com.tyler.eyecontrol

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlin.math.abs
import kotlin.math.hypot

data class GazeState(
    val x: Float,
    val y: Float,
    val ear: Float,
    val blinkTriggered: Boolean,
    val blinkProgress: Float
)

class GazeTracker(
    context: Context,
    modelAssetPath: String = "face_landmarker.task"
) {
    private val landmarker: FaceLandmarker
    private val filterX = OneEuroFilter(minCutoff = 1.2, beta = 0.04)
    private val filterY = OneEuroFilter(minCutoff = 1.2, beta = 0.04)

    // Blink tuning
    private val earThreshold = 0.19f
    private val minClickHoldMs = 380L
    private val clickCooldownMs = 650L

    private var blinkStartMs: Long = 0L
    private var isBlinking = false
    private var clickFiredForThisBlink = false
    private var lastClickMs: Long = 0L

    // Default iris-ratio bounds inside the eye socket
    var minX = 0.35f
    var maxX = 0.65f
    var minY = 0.38f
    var maxY = 0.62f

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetPath)
            .build()

        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setNumFaces(1)
            .build()

        landmarker = FaceLandmarker.createFromOptions(context, options)
    }

    fun analyze(bitmap: Bitmap, nowMs: Long = System.currentTimeMillis()): GazeState? {
        val mpImage = BitmapImageBuilder(bitmap).build()
        val result: FaceLandmarkerResult = landmarker.detect(mpImage)
        if (result.faceLandmarks().isEmpty()) return null

        val lm = result.faceLandmarks()[0]
        if (lm.size < 478) return null

        // Left eye iris ratio (outer=33, inner=133, top=159, bottom=145, iris=468)
        val leftX = ratio(lm[468].x(), lm[33].x(), lm[133].x())
        val leftY = ratio(lm[468].y(), lm[159].y(), lm[145].y())

        // Right eye iris ratio (inner=362, outer=263, top=386, bottom=374, iris=473)
        val rightX = ratio(lm[473].x(), lm[362].x(), lm[263].x())
        val rightY = ratio(lm[473].y(), lm[386].y(), lm[374].y())

        // Mirror X for front camera
        val rawX = 1f - ((leftX + rightX) * 0.5f)
        val rawY = (leftY + rightY) * 0.5f

        val mappedX = ((rawX - minX) / (maxX - minX)).coerceIn(0f, 1f)
        val mappedY = ((rawY - minY) / (maxY - minY)).coerceIn(0f, 1f)

        val nowNs = nowMs * 1_000_000L
        val smoothX = filterX.filter(mappedX.toDouble(), nowNs).toFloat()
        val smoothY = filterY.filter(mappedY.toDouble(), nowNs).toFloat()

        // EAR blink detection
        val leftEar = computeEar(lm[33], lm[160], lm[158], lm[133], lm[153], lm[144])
        val rightEar = computeEar(lm[362], lm[385], lm[387], lm[263], lm[373], lm[380])
        val ear = (leftEar + rightEar) * 0.5f

        var blinkTriggered = false
        var progress = 0f

        if (ear < earThreshold) {
            if (!isBlinking) {
                isBlinking = true
                blinkStartMs = nowMs
                clickFiredForThisBlink = false
            }
            val heldMs = nowMs - blinkStartMs
            progress = (heldMs.toFloat() / minClickHoldMs).coerceIn(0f, 1f)

            if (!clickFiredForThisBlink && heldMs >= minClickHoldMs && (nowMs - lastClickMs) > clickCooldownMs) {
                blinkTriggered = true
                clickFiredForThisBlink = true
                lastClickMs = nowMs
            }
        } else {
            isBlinking = false
            clickFiredForThisBlink = false
            progress = 0f
        }

        return GazeState(
            x = smoothX,
            y = smoothY,
            ear = ear,
            blinkTriggered = blinkTriggered,
            blinkProgress = progress
        )
    }

    private fun ratio(value: Float, start: Float, end: Float): Float {
        val span = end - start
        return if (abs(span) < 1e-5f) 0.5f else (value - start) / span
    }

    private fun computeEar(
        p1: NormalizedLandmark,
        p2: NormalizedLandmark,
        p3: NormalizedLandmark,
        p4: NormalizedLandmark,
        p5: NormalizedLandmark,
        p6: NormalizedLandmark
    ): Float {
        val v1 = hypot((p2.x() - p6.x()).toDouble(), (p2.y() - p6.y()).toDouble())
        val v2 = hypot((p3.x() - p5.x()).toDouble(), (p3.y() - p5.y()).toDouble())
        val h = hypot((p1.x() - p4.x()).toDouble(), (p1.y() - p4.y()).toDouble()).coerceAtLeast(1e-5)
        return ((v1 + v2) / (2.0 * h)).toFloat()
    }

    fun close() {
        landmarker.close()
    }
}
