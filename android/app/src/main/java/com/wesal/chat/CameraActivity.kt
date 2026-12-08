package com.wesal.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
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
    private var cameraProvider: ProcessCameraProvider? = null
    private var lensFacing: Int = CameraSelector.LENS_FACING_BACK
    private var flashOn: Boolean = false
    private var capturedFile: File? = null
    private lateinit var cameraExecutor: ExecutorService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityCameraBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        cameraExecutor = Executors.newSingleThreadExecutor()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            startCamera()
        }

        b.btnCamClose.setOnClickListener { finish() }
        b.btnCamFlip.setOnClickListener {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else CameraSelector.LENS_FACING_BACK
            startCamera()
        }
        b.btnCamFlash.setOnClickListener {
            flashOn = !flashOn
            imageCapture?.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
            b.btnCamFlash.alpha = if (flashOn) 1f else 0.55f
            Toast.makeText(this, if (flashOn) "الفلاش شغال ⚡" else "الفلاش مطفي", Toast.LENGTH_SHORT).show()
        }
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
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = b.cameraPreview.surfaceProvider
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setFlashMode(if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                    .build()
                val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, imageCapture)
                // The first frames arrive a moment later: the hint goes
                // away as soon as the picture is really on screen.
                b.cameraPreview.postDelayed({ b.tvCamLoading.visibility = View.GONE }, 600)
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

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "wesal_cam_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                capturedFile = file
                runOnUiThread { showConfirmMode(file) }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    Toast.makeText(this@CameraActivity, "تعذر التصوير — جرّب تاني", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun showConfirmMode(file: File) {
        val bmp = BitmapFactory.decodeFile(file.absolutePath)
        if (bmp != null) b.imgCaptured.setImageBitmap(bmp)
        b.imgCaptured.visibility = View.VISIBLE
        b.camCaptureRow.visibility = View.GONE
        b.camConfirmRow.visibility = View.VISIBLE
    }

    private fun showPreviewMode() {
        b.imgCaptured.visibility = View.GONE
        b.camConfirmRow.visibility = View.GONE
        b.camCaptureRow.visibility = View.VISIBLE
        capturedFile?.delete()
        capturedFile = null
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }

    companion object {
        const val EXTRA_PHOTO_PATH = "extra_camera_photo_path"
        private const val REQ_CAMERA = 701
    }
}
