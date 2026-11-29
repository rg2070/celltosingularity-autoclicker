package com.example.cellfarmercalibration

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

object Diagnostics {
    private var installed = false
    @Synchronized fun log(context: android.content.Context, message: String) {
        try {
            val f = java.io.File(context.filesDir, "diagnostics.txt")
            if (f.length() > 200000) f.writeText("")
            f.appendText("${java.util.Date()} $message\n")
        } catch (_: Exception) {}
    }
    @Synchronized fun install(context: android.content.Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            log(app, "FATAL on ${thread.name}\n${android.util.Log.getStackTraceString(error)}")
            previous?.uncaughtException(thread, error)
        }
        log(app, "Diagnostics installed; Android API ${android.os.Build.VERSION.SDK_INT}")
    }
    fun read(context: android.content.Context): String =
        try { java.io.File(context.filesDir, "diagnostics.txt").readText() }
        catch (_: Exception) { "No diagnostics recorded yet." }
}

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diagnostics.install(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 36, 28, 36)
        }
        layout.addView(Button(this).apply {
            text = "Copy star calibration"
            setOnClickListener {
                val data = try { java.io.File(filesDir, "star-learning.csv").readText() } catch (_: Exception) { "No star calibration recorded." }
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Star calibration", data))
                android.widget.Toast.makeText(this@MainActivity, "Calibration copied", android.widget.Toast.LENGTH_SHORT).show()
            }
        })
        layout.addView(TextView(this).apply {
            text = "Cell Farmer — Star Learning v5.2\n\n1. Grant overlay permission.\n2. Enable the accessibility service.\n3. Open Cell to Singularity and return here to start the floating panel.\n\nCalibration starts PAUSED. The first-run observer does not claim or dismiss shooting-star rewards."
            textSize = 17f
        })
        layout.addView(Button(this).apply {
            text = "Grant overlay permission"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
            }
        })
        layout.addView(Button(this).apply {
            text = "Open accessibility settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        layout.addView(Button(this).apply {
            text = "Start / show overlay"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    FarmerAccessibilityService.instance?.showOverlay()
                } else {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                }
            }
        })
        layout.addView(Button(this).apply {
            text = "Copy diagnostics"
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("CellFarmer diagnostics", Diagnostics.read(this@MainActivity) + "\n--- STAR CALIBRATION ---\n" + (try { java.io.File(filesDir, "star-learning.csv").readText() } catch (_: Exception) { "No star calibration recorded." })))
                android.widget.Toast.makeText(this@MainActivity, "Diagnostics copied", android.widget.Toast.LENGTH_SHORT).show()
            }
        })
        layout.addView(Button(this).apply {
            text = "View diagnostics"
            setOnClickListener {
                val view = TextView(this@MainActivity).apply { text = Diagnostics.read(this@MainActivity); setTextIsSelectable(true) }
                val scroll = android.widget.ScrollView(this@MainActivity).apply { addView(view) }
                android.app.AlertDialog.Builder(this@MainActivity).setTitle("Diagnostics").setView(scroll).setPositiveButton("Close", null).show()
            }
        })
        val scroll = android.widget.ScrollView(this).apply {
            addView(layout)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top + 16, bars.right, bars.bottom + 16)
                insets
            }
        }
        setContentView(scroll)
        scroll.requestApplyInsets()
    }
}
