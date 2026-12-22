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
            // Keep full diagnostics; export directly to a document.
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
    private var exportName="star-learning.csv"
    private fun exportFile(name:String) {
        exportName=name
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type=if(name.endsWith(".csv")) "text/csv" else "text/plain"
            putExtra(Intent.EXTRA_TITLE,"CellFarmer-"+name)
        },81)
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=81 || resultCode!=RESULT_OK) return
        val uri=data?.data ?: return
        val name=exportName
        Thread {
            try {
                val source=java.io.File(filesDir,name)
                val size=source.length()
                var rows=0L
                var bytes=0L
                contentResolver.openOutputStream(uri,"wt")!!.use { out ->
                    source.inputStream().use { input ->
                        val buffer=ByteArray(32768)
                        while(bytes<size) {
                            val n=input.read(buffer,0,minOf(buffer.size.toLong(),size-bytes).toInt())
                            if(n<0) break
                            for(i in 0 until n) if(buffer[i]==10.toByte()) rows++
                            out.write(buffer,0,n); bytes+=n
                        }
                    }
                }
                check(bytes==size)
                Diagnostics.log(this,"Export $name bytes=$bytes lines=$rows")
                runOnUiThread { android.widget.Toast.makeText(this,"Exported $bytes bytes / $rows lines",android.widget.Toast.LENGTH_LONG).show() }
            } catch(e:Exception) {
                Diagnostics.log(this,"Export failed: "+e)
                runOnUiThread { android.widget.Toast.makeText(this,"Export failed: "+e.message,android.widget.Toast.LENGTH_LONG).show() }
            }
        }.start()
    }
    private fun copyLimited(label:String,data:String) {
        if(data.length>80000) {
            android.widget.Toast.makeText(this,"Too large for safe clipboard copy. Use file export.",android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText(label,data))
            android.widget.Toast.makeText(this,"Copied",android.widget.Toast.LENGTH_SHORT).show()
        } catch(e:Exception) { android.widget.Toast.makeText(this,"Copy failed; use file export",android.widget.Toast.LENGTH_LONG).show() }
    }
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
        for((label,name) in listOf("Export current session CSV" to "star-learning.csv","Export historical sessions" to "star-history.csv","Export diagnostics text" to "diagnostics.txt")) {
            layout.addView(Button(this).apply { text=label; setOnClickListener { exportFile(name) } })
        }
        layout.addView(Button(this).apply {
            text = "Copy star calibration"
            setOnClickListener {
                val data = try { java.io.File(filesDir, "star-learning.csv").readText() } catch (_: Exception) { "No star calibration recorded." }
                copyLimited("Star calibration",data)
            }
        })
        layout.addView(TextView(this).apply {
            text = "Cell Farmer — Resource Calibration v13-planetary-garden\n\nEnable accessibility once, then use START to restore the paused overlay. Open Cells and select FARM TEST for multitouch and reward calibration."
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
                copyLimited("CellFarmer diagnostics", Diagnostics.read(this@MainActivity) + "\n--- STAR CALIBRATION ---\n" + (try { java.io.File(filesDir, "star-learning.csv").readText() } catch (_: Exception) { "No star calibration recorded." }))
            }
        })
        layout.addView(Button(this).apply {
            text = "Copy historical sessions"
            setOnClickListener {
                val data = listOf("star-history.csv","star-learning.csv").joinToString("\n") { name -> try { java.io.File(filesDir,name).readText() } catch (_:Exception) { "" } }
                copyLimited("CellFarmer history",data)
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
