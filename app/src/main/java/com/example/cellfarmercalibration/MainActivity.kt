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
            text = "START"
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF237A45.toInt())
            setTextColor(android.graphics.Color.WHITE)
            textSize = 20f
            setOnClickListener {
                val service = FarmerAccessibilityService.instance
                if (service != null) {
                    service.showOverlay()
                    moveTaskToBack(true)
                } else {
                    android.widget.Toast.makeText(this@MainActivity,"Enable Cell Farmer accessibility service first",android.widget.Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }, LinearLayout.LayoutParams(-1,-2))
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
            text = "Cell Farmer — Resource Calibration v10\n\nEnable accessibility once, then use START to restore the paused overlay. Open Cells and select FARM TEST for multitouch and reward calibration."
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
            text = "Copy diagnostics"
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("CellFarmer diagnostics", Diagnostics.read(this@MainActivity) + "\n--- STAR CALIBRATION ---\n" + (try { java.io.File(filesDir, "star-learning.csv").readText() } catch (_: Exception) { "No star calibration recorded." })))
                android.widget.Toast.makeText(this@MainActivity, "Diagnostics copied", android.widget.Toast.LENGTH_SHORT).show()
            }
        })
        layout.addView(Button(this).apply {
            text = "Copy historical sessions"
            setOnClickListener {
                val data = listOf("star-history.csv","star-learning.csv").joinToString("\n") { name -> try { java.io.File(filesDir,name).readText() } catch (_:Exception) { "" } }
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("CellFarmer history",data))
                android.widget.Toast.makeText(this@MainActivity,"History copied",android.widget.Toast.LENGTH_SHORT).show()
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
