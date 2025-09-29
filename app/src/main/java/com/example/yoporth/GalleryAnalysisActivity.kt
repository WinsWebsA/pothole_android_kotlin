package com.example.yoporth

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.min


class GalleryAnalysisActivity : AppCompatActivity(), Detector.DetectorListener {

    private lateinit var detector: Detector
    private lateinit var imageView: ImageView
    private lateinit var overlayView: OverlayViewGallery
    private lateinit var inferenceTimeTextView: TextView
    private lateinit var placeholderText: TextView
    private lateinit var selectImageButton: Button

    private var imageBitmap: Bitmap? = null
    private var detectorInitialized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery_analysis)

        // Initialize UI components
        imageView = findViewById(R.id.photo_image_view)
        overlayView = findViewById(R.id.overlay_view)
        inferenceTimeTextView = findViewById(R.id.inference_time_text)
        placeholderText = findViewById(R.id.placeholder_text)
        selectImageButton = findViewById(R.id.select_image_button)

        // --- Initialize Detector with Error Handling ---
        try {
            detector = Detector(
                context = this,
                modelPath = Constants.MODEL_PATH,
                labelPath = Constants.LABELS_PATH,
                detectorListener = this
            )
            // Attempt to load the model file from assets
            detector.setup()
            detectorInitialized = true
        } catch (e: Exception) {
            // This is critical: if setup fails (e.g., missing TFLite file),
            // the app crashes immediately upon trying to instantiate the Detector or call setup().
            e.printStackTrace()
            Toast.makeText(this, "ERROR: Failed to load detection model or labels: ${e.message}", Toast.LENGTH_LONG).show()

            // Disable the button since the core functionality is broken
            selectImageButton.isEnabled = false
            placeholderText.text = "Model failed to initialize. Check assets."
            return
        }

        // Set up button click listener ONLY if initialization succeeded
        selectImageButton.setOnClickListener {
            if (detectorInitialized) {
                // Check for read permission before launching gallery
                checkGalleryPermissionsAndLaunch()
            }
        }

        // Add a listener to wait for the ImageView to be laid out
        imageView.post {
            // Run detection on the loaded image after the view dimensions are known
            if (imageBitmap != null && detectorInitialized) {
                runDetection(imageBitmap!!)
            }
        }
    }

    // Handles runtime permission check (for READ_EXTERNAL_STORAGE/READ_MEDIA_IMAGES)
    private fun checkGalleryPermissionsAndLaunch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            == PackageManager.PERMISSION_GRANTED) {
            launchGallery()
        } else {
            // For newer APIs (API 33+), READ_MEDIA_IMAGES is used
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                requestPermissionLauncher.launch(Manifest.permission.READ_MEDIA_IMAGES)
            } else {
                requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
    }

    // Handle permission request result (for READ_EXTERNAL_STORAGE or READ_MEDIA_IMAGES)
    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
            if (isGranted) {
                launchGallery()
            } else {
                Toast.makeText(this, "Storage permission is required to select an image.", Toast.LENGTH_LONG).show()
            }
        }

    // Handle gallery selection result
    private val galleryLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val uri: Uri? = result.data?.data
                uri?.let {
                    loadImageAndRunDetection(it)
                }
            }
        }

    private fun launchGallery() {
        val intent = Intent(Intent.ACTION_PICK)
        intent.type = "image/*"
        galleryLauncher.launch(intent)
    }

    private fun loadImageAndRunDetection(imageUri: Uri) {
        if (!detectorInitialized) return

        // Clear previous results and UI elements
        overlayView.clear()
        inferenceTimeTextView.text = "Inference Time: --ms"
        placeholderText.visibility = View.GONE

        // Use fitCenter to match the ImageView's scale type in XML
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
        imageView.setImageURI(imageUri)

        // Load bitmap on a background thread to prevent blocking the UI
        lifecycleScope.launch {
            imageBitmap = loadBitmapFromUri(imageUri)
            imageBitmap?.let {
                // Once bitmap is loaded, run detection
                runDetection(it)
            } ?: run {
                Toast.makeText(this@GalleryAnalysisActivity, "Failed to load image.", Toast.LENGTH_SHORT).show()
                placeholderText.visibility = View.VISIBLE
            }
        }
    }

    private suspend fun loadBitmapFromUri(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        return@withContext try {
            val inputStream: InputStream? = contentResolver.openInputStream(uri)
            BitmapFactory.decodeStream(inputStream)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun runDetection(bitmap: Bitmap) {
        detector.detectAsync(bitmap)
    }

    // --- DetectorListener Interface Methods ---

    override fun onEmptyDetect() {
        overlayView.clear()
        inferenceTimeTextView.text = "Inference Time: --ms"
        Toast.makeText(this, "No potholes detected in the image.", Toast.LENGTH_SHORT).show()
    }

    override fun onDetect(boundingBoxes: List<BoundingBox>, inferenceTime: Long) {
        // 1. Calculate the transformation matrix to map model output (normalized) to screen pixels
        val matrix = getTransformationMatrix(
            originalWidth = imageBitmap?.width ?: 0,
            originalHeight = imageBitmap?.height ?: 0,
            targetWidth = imageView.width,
            targetHeight = imageView.height
        )

        // 2. Scale the bounding boxes
        val scaledBoxes = boundingBoxes.map { it.scaleAndMove(matrix) }

        // 3. Display the results
        overlayView.setResults(scaledBoxes)
        inferenceTimeTextView.text = "Inference Time: $inferenceTime ms"
    }

    /**
     * Calculates the matrix needed to transform model coordinates
     * onto the scaled and centered image content displayed in the ImageView (ScaleType.FIT_CENTER).
     */
    private fun getTransformationMatrix(
        originalWidth: Int,
        originalHeight: Int,
        targetWidth: Int,
        targetHeight: Int
    ): Matrix {
        val matrix = Matrix()

        if (originalWidth <= 0 || originalHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return matrix // Return identity matrix on invalid dimensions
        }

        // 1. Scale factor calculation (FIT_CENTER logic)
        val scaleX = targetWidth.toFloat() / originalWidth
        val scaleY = targetHeight.toFloat() / originalHeight
        val minScale = min(scaleX, scaleY)

        // 2. Translation calculation (center the image)
        val scaledWidth = originalWidth * minScale
        val scaledHeight = originalHeight * minScale

        val dx = (targetWidth - scaledWidth) / 2f
        val dy = (targetHeight - scaledHeight) / 2f

        // 3. Matrix construction: Maps normalized [0,0] to [1,1] to the image content area
        // Scale by the physical pixel size of the scaled image content
        matrix.postScale(scaledWidth, scaledHeight)
        // Translate to move the scaled content into the center of the ImageView
        matrix.postTranslate(dx, dy)

        return matrix
    }

    override fun onDestroy() {
        super.onDestroy()
        // Ensure the detector is cleared only if it was successfully initialized
        if (detectorInitialized) {
            detector.clear()
        }
    }
}
