package com.eyecontrol.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 120, 64, 64)
        }

        val title = TextView(this).apply {
            text = "EyeControl"
            textSize = 28f
            setPadding(0, 0, 0, 24)
        }

        val desc = TextView(this).apply {
            text = "1. Grant Camera permission.\n2. Open Accessibility Settings and enable EyeControl."
            textSize = 16f
            setPadding(0, 0, 0, 48)
        }

        val camBtn = Button(this).apply {
            text = "Grant Camera Permission"
            setOnClickListener {
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.CAMERA
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                }
            }
        }

        val accBtn = Button(this).apply {
            text = "Open Accessibility Settings"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        layout.addView(title)
        layout.addView(desc)
        layout.addView(camBtn)
        layout.addView(accBtn)
        setContentView(layout)
    }
}
