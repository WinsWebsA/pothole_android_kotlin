// StartActivity.kt

package com.example.yoporth

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.yoporth.databinding.ActivityStartBinding

class StartActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStartBinding

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        // Check for Camera permission for 'Real-Time Camera' feature
        if (permissions[Manifest.permission.CAMERA] == true) {
            startMainActivity()
        } else {
            Toast.makeText(this, "Camera permission is required to use this feature.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStartBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Handler for the "Real-Time Camera" button (existing logic)
        binding.buttonOpenCamera.setOnClickListener {
            if (allPermissionsGranted()) {
                startMainActivity()
            } else {
                requestPermissionLauncher.launch(REQUIRED_PERMISSIONS)
            }
        }

        // -----------------------------------------------------------------
        // NEW: Handler for the "Analyze Gallery Image" button
        binding.buttonOpenGallery.setOnClickListener {
            // Note: GalleryAnalysisActivity handles its own permissions 
            // (READ_EXTERNAL_STORAGE/READ_MEDIA_IMAGES) internally.
            startGalleryAnalysisActivity()
        }
        // -----------------------------------------------------------------
    }

    private fun startMainActivity() {
        val intent = Intent(this, MainActivity::class.java)
        startActivity(intent)
    }

    // NEW: Function to start the Gallery Analysis Activity
    private fun startGalleryAnalysisActivity() {
        val intent = Intent(this, GalleryAnalysisActivity::class.java)
        startActivity(intent)
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private val REQUIRED_PERMISSIONS = mutableListOf (
            Manifest.permission.CAMERA
        ).toTypedArray()
    }
}
