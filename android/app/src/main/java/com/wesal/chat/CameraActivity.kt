package com.wesal.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Surface
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.wesal.chat.databinding.ActivityCameraBinding
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Wesal in-app camera: full-screen preview, flip, flash, retake/confirm.
 * Returns the captured JPEG path via [EXTRA_PHOTO_PATH].
 */
class CameraActivity : AppCompatActivity() {

    private lateinit var b: ActivityCameraBinding
    private var imageCapture: ImageCapture? = null
    private var camera: androidx.camera.core.Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var lensFacing: Int = CameraSelector.LENS_FACING_BACK
    private var flashOn: Boolean = false
    private var capturedFile: File? = null
    private lateinit var cameraExecutor: ExecutorService

    /** The zoom the camera is at right now (1 = no zoom). */
    private var zoomRatio: Float = 1f

    /** What the lens really has: the pinch never goes past it. */
    private var minZoomRatio: Float = 1f
    private var maxZoomRatio: Float = 1f

    /** The pinch: two fingers spreading = closer. */
    private var scaleDetector: android.view.ScaleGestureDetector? = null

    // The camera screen is portrait-locked in the manifest; keep capture
    // orientation tied to that display so confirmation never rotates after shutter.
    private var targetRotation = Surface.ROTATION_0
    private var captureInProgress = false
    private var captureLensFacing = CameraSelector.LENS_FACING_BACK
    private var screenBrightnessBeforeFlash: Float? = null
    private var delayedScreenFlashCapture: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityCameraBinding.inflate(layoutInflater)
        // The preview takes the WHOLE window: no black band above or
        // below it, and the controls sit on top of the picture.
        MediaInsets.edgeToEdge(this, canvas = Color.BLACK)
        setContentView(b.root)
        Motion.pressAll(b.root)
        cameraExecutor = Executors.newSingleThreadExecutor()

        // The padding of the rows is remembered once, so the insets
        // that arrive again later do not pile up on top of it.
        val topPadStart = b.camTopRow.paddingLeft
        val topPadEnd = b.camTopRow.paddingRight
        val topPadTop = b.camTopRow.paddingTop
        val topPadBottom = b.camTopRow.paddingBottom
        val capturePadBottom = b.camCaptureRow.paddingBottom
        val confirmPadStart = b.camConfirmRow.paddingLeft
        val confirmPadEnd = b.camConfirmRow.paddingRight
        val confirmPadBottom = b.camConfirmRow.paddingBottom
        // The controls never sit under the status bar or the gesture
        // bar — they follow the real insets.
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val top = MediaInsets.topOffset(bars.top, cutout.top)
            val bottom = MediaInsets.bottomOffset(bars.bottom, cutout.bottom)
            // In landscape the notch sits on a side: the controls step
            // aside from it as well.
            val side = MediaInsets.sideOffset(cutout.left, cutout.right)
            b.camTopRow.setPadding(
                topPadStart + side,
                topPadTop + top,
                topPadEnd + side,
                topPadBottom
            )
            b.camCaptureRow.setPadding(
                side,
                0,
                side,
                capturePadBottom + bottom
            )
            b.camConfirmRow.setPadding(
                confirmPadStart + side,
                0,
                confirmPadEnd + side,
                confirmPadBottom + bottom
            )
            insets
        }

        setupPinchToZoom()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            startCamera()
        }

        b.btnCamClose.setOnClickListener { finish() }
        b.btnCamFlip.isFocusable = true
        b.btnCamFlip.setOnClickListener {
            camera?.cameraControl?.enableTorch(false)
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else CameraSelector.LENS_FACING_BACK
            startCamera()
        }
        b.btnCamFlash.isFocusable = true
        b.btnCamFlash.setOnClickListener { toggleFlash() }
        b.btnCapture.setOnClickListener { takePhoto() }
        b.btnCamRetake.setOnClickListener { showPreviewMode() }
        b.btnCamUse.setOnClickListener {
            val file = capturedFile
            if (file != null && file.exists()) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_PHOTO_PATH, file.absolutePath))
                finish()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
                Toast.makeText(this, "محتاج صلاحية الكاميرا للتصوير", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun startCamera() {
        b.tvCamLoading.visibility = View.VISIBLE
        b.tvCamLoading.text = "جاري تشغيل الكاميرا… 📸"
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                // The Activity is portrait-locked; keep the preview and
                // the saved image in the same upright orientation.
                targetRotation = b.cameraPreview.display?.rotation ?: Surface.ROTATION_0
                val previewUseCase = Preview.Builder()
                    .setTargetRotation(targetRotation)
                    .build().also {
                        it.surfaceProvider = b.cameraPreview.surfaceProvider
                    }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setTargetRotation(targetRotation)
                    .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                    .build()
                val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, previewUseCase, imageCapture)
                syncFlashForLens()
                // What the lens has: the pinch is limited by the real
                // zoom range, so the picture never turns to mush. The
                // observer also carries the zoom the camera starts at,
                // so the pinch never jumps.
                try {
                    camera?.cameraInfo?.zoomState?.observe(this) { state ->
                        minZoomRatio = state.minZoomRatio
                        maxZoomRatio = state.maxZoomRatio
                        if (zoomRatio <= 1f) zoomRatio = state.zoomRatio
                    }
                } catch (_: Throwable) {
                }
                // The hint goes away the moment the picture is really
                // on the screen (not after a fixed delay).
                waitForFirstFrame()
            } catch (_: Throwable) {
                // Another app may be holding the camera: try the other
                // lens before giving up.
                if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                    lensFacing = CameraSelector.LENS_FACING_FRONT
                    b.tvCamLoading.text = "بجرّب الكاميرا الأمامية…"
                    startCamera()
                } else {
                    b.tvCamLoading.text = "تعذر تشغيل الكاميرا — جرّب من جديد"
                    Toast.makeText(this, "تعذر تشغيل الكاميرا", Toast.LENGTH_SHORT).show()
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * The hint disappears the moment the preview is really streaming:
     * CameraX tells us the state of the stream, so the user never waits
     * for a guess. If the state never arrives, the hint still goes away
     * after a moment — a picture is better than a spinner.
     */
    private fun waitForFirstFrame() {
        var resolved = false
        val hide = {
            if (!resolved) {
                resolved = true
                b.tvCamLoading.visibility = View.GONE
            }
        }
        try {
            // PreviewView.getPreviewStreamState() — the state of the
            // stream, straight from CameraX.
            b.cameraPreview.previewStreamState.observe(
                this,
                androidx.lifecycle.Observer { state ->
                    if (state == androidx.camera.view.PreviewView.StreamState.STREAMING) hide()
                }
            )
        } catch (_: Throwable) {
            // The API is not there on this version: the fallback below
            // does the job.
        }
        b.cameraPreview.postDelayed(hide, 1200)
    }

    /** Rear camera uses its actual torch; front camera uses a bright screen flash. */
    private fun toggleFlash() {
        val next = !flashOn
        if (lensFacing == CameraSelector.LENS_FACING_BACK && camera?.cameraInfo?.hasFlashUnit() != true) {
            flashOn = false
            syncFlashForLens()
            Toast.makeText(this, "مفيش كشاف خلفي متاح على الجهاز ده", Toast.LENGTH_SHORT).show()
            return
        }
        flashOn = next
        syncFlashForLens()
        Toast.makeText(
            this,
            if (flashOn && lensFacing == CameraSelector.LENS_FACING_FRONT) "فلاش الشاشة الأمامي جاهز للتصوير ✨"
            else if (flashOn) "الكشاف الخلفي شغال 🔦"
            else "الفلاش مطفي",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun syncFlashForLens() {
        val rearWithTorch = lensFacing == CameraSelector.LENS_FACING_BACK &&
            camera?.cameraInfo?.hasFlashUnit() == true
        try {
            camera?.cameraControl?.enableTorch(flashOn && rearWithTorch)
        } catch (_: Throwable) {
        }
        // The rear torch is continuous while enabled; front flash is the
        // display itself, so CameraX's single-shot LED mode stays off.
        b.btnCamFlash.alpha = if (flashOn) 1f else 0.58f
        b.btnCamFlash.text = if (lensFacing == CameraSelector.LENS_FACING_FRONT) "✨" else "⚡"
        b.btnCamFlash.contentDescription = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            if (flashOn) "فلاش الشاشة الأمامي مفعّل" else "تفعيل فلاش الشاشة الأمامي"
        } else {
            if (flashOn && rearWithTorch) "الكشاف الخلفي مفعّل" else "تفعيل الكشاف الخلفي"
        }
    }

    private fun takePhoto() {
        if (captureInProgress || imageCapture == null) return
        captureInProgress = true
        captureLensFacing = lensFacing
        b.btnCamFlip.isEnabled = false
        b.btnCamFlash.isEnabled = false
        if (lensFacing == CameraSelector.LENS_FACING_FRONT && flashOn) {
            val attrs = window.attributes
            screenBrightnessBeforeFlash = attrs.screenBrightness
            attrs.screenBrightness = 1f
            window.attributes = attrs
            b.viewScreenFlash.alpha = 0f
            b.viewScreenFlash.visibility = View.VISIBLE
            b.viewScreenFlash.animate().alpha(0.96f).setDuration(70L).withEndAction {
                val pending = Runnable {
                    delayedScreenFlashCapture = null
                    if (!isFinishing) capturePhotoNow() else finishScreenFlash()
                }
                delayedScreenFlashCapture = pending
                b.root.postDelayed(pending, 110L)
            }.start()
        } else {
            capturePhotoNow()
        }
    }

    private fun capturePhotoNow() {
        val capture = imageCapture ?: run {
            captureInProgress = false
            b.btnCamFlip.isEnabled = true
            b.btnCamFlash.isEnabled = true
            finishScreenFlash()
            return
        }
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "wesal_cam_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                MediaHelper.straightenPhoto(
                    file,
                    mirror = false,
                    frontLens = captureLensFacing == CameraSelector.LENS_FACING_FRONT
                )
                capturedFile = file
                runOnUiThread {
                    captureInProgress = false
                    finishScreenFlash()
                    showConfirmMode(file)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    captureInProgress = false
                    b.btnCamFlip.isEnabled = true
                    b.btnCamFlash.isEnabled = true
                    finishScreenFlash()
                    Toast.makeText(this@CameraActivity, "تعذر التصوير — جرّب تاني", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun finishScreenFlash() {
        delayedScreenFlashCapture?.let { b.root.removeCallbacks(it) }
        delayedScreenFlashCapture = null
        b.viewScreenFlash.animate().cancel()
        b.viewScreenFlash.visibility = View.GONE
        b.viewScreenFlash.alpha = 0f
        screenBrightnessBeforeFlash?.let { brightness ->
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
        screenBrightnessBeforeFlash = null
    }

    private fun showConfirmMode(file: File) {
        val bmp = BitmapFactory.decodeFile(file.absolutePath)
        if (bmp != null) b.imgCaptured.setImageBitmap(bmp)
        camera?.cameraControl?.enableTorch(false)
        b.imgCaptured.visibility = View.VISIBLE
        b.camCaptureRow.visibility = View.GONE
        b.camConfirmRow.visibility = View.VISIBLE
        Motion.heroIn(b.imgCaptured)
    }

    private fun showPreviewMode() {
        b.imgCaptured.visibility = View.GONE
        b.camConfirmRow.visibility = View.GONE
        b.camCaptureRow.visibility = View.VISIBLE
        b.btnCamFlip.isEnabled = true
        b.btnCamFlash.isEnabled = true
        capturedFile?.delete()
        capturedFile = null
        syncFlashForLens()
    }

    override fun onDestroy() {
        finishScreenFlash()
        camera?.cameraControl?.enableTorch(false)
        super.onDestroy()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }

    /**
     * The pinch that zooms.
     *
     * Two fingers spreading bring the scene closer, pinching pushes it
     * away — the way every camera app behaves. The zoom is limited to
     * what the lens really has, so it never turns the picture into
     * mush.
     */
    private fun setupPinchToZoom() {
        val detector = android.view.ScaleGestureDetector(
            this,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                    val cam = camera ?: return false
                    val next = (zoomRatio * d.scaleFactor).coerceIn(minZoomRatio, maxZoomRatio)
                    if (next == zoomRatio) return true
                    zoomRatio = next
                    try {
                        cam.cameraControl.setZoomRatio(next)
                    } catch (_: Throwable) {
                    }
                    return true
                }
            }
        )
        scaleDetector = detector
        b.cameraPreview.setOnTouchListener { _, event ->
            // The detector has to see EVERY event (even the first one),
            // so the listener always reports "handled".
            detector.onTouchEvent(event)
            true
        }
    }

    companion object {
        const val EXTRA_PHOTO_PATH = "extra_camera_photo_path"
        private const val REQ_CAMERA = 701
    }
}
