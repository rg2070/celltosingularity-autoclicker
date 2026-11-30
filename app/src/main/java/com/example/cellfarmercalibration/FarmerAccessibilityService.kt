package com.example.cellfarmercalibration

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.HardwareBuffer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

class FarmerAccessibilityService : AccessibilityService() {
    companion object { var instance: FarmerAccessibilityService? = null }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var panel: View? = null
    private var status: TextView? = null
    private var overlayX = 12
    private var overlayY = 110

    private fun attachDrag(handle: View, target: View, clickOnRelease: Boolean = false) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        handle.setOnTouchListener { v, event ->
            val lp = target.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    downX = event.rawX; downY = event.rawY
                    startX = lp.x; startY = lp.y; moved = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > android.view.ViewConfiguration.get(this).scaledTouchSlop) moved = true
                    if (moved) {
                        val dm = resources.displayMetrics
                        lp.x = (startX + dx.toInt()).coerceIn(0, max(0, dm.widthPixels - target.width))
                        lp.y = (startY + dy.toInt()).coerceIn(0, max(0, dm.heightPixels - target.height))
                        overlayX = lp.x; overlayY = lp.y
                        windowManager?.updateViewLayout(target, lp)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    dragging = false
                    if (!moved && clickOnRelease) v.performClick()
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> { dragging=false; true }
                else -> false
            }
        }
    }

    private val resourceReader by lazy { ResourceReader() }
    private val ledger = ResourceLedger()
    private var resourceEpoch = 0
    private var resourceBoost = false
    private var dragging = false
    private var totalFingers = 0L
    private var boostRequested = false
    private var missedBoosts = 0
    private var farm = false
    private var farmBusy = false
    private var farmStep = 0
    private var farmTime = 0L
    private var farmDone = 0
    private var farmFailed = 0
    private var farmStart = 0L
    private var boostUntil = 0L
    private var nanoPhase = 0
    private var nanoTest = false
    private var nanoPending = false
    private var nanoAt = 0L
    private var claiming = false
    private var claimStage = 0
    private var claimAt = 0L
    private var popupFrames = 0
    private var claimRetries = 0
    private var lastTrialTick = 0L
    private var claims = 0
    private var gamePackage: String? = null
    private var foregroundPackage: String? = null
    private var learning = false
    private var confirmed = false
    private var previousMask = BooleanArray(0)
    private var background = IntArray(0)
    private var frames = 0
    private var trackX = -1f
    private var trackY = -1f
    private var misses = 0
    private var autoCount = 0
    private var acquiredAt = 0L
    private var previousSpawn = -1L
    private var streak = 0
    private var vx = 0f
    private var vy = 0f
    private var running = false
    private var minimized = false
    private var mode = "E"
    private var modeButton: Button? = null
    private var lastDetection = 0L
    private var lastX = -1f
    private var lastY = -1f
    private var observationStart = 0L
    private var spawnCount = 0
    private var clickIntervalMs = 50L
    private var captureGeneration = 0
    private var detectorLoop: Runnable? = null
    private var tapLoop: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Diagnostics.install(this)
        Diagnostics.log(this, "Accessibility service connected")
        instance = this
        showOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (pkg != null && pkg != packageName) foregroundPackage = pkg
        }
    }
    override fun onInterrupt() { pauseAutomation() }

    private fun beginLearning(collect: Boolean, nano: Boolean = false, farming: Boolean = false) {
            if (running) pauseAutomation()
            recoveryAt=0L; recoveryReason=""; otherHudAt=0L; calibrationIndex=0; calibrationRetries=0; referenceUnit=null; bestPattern=0; bestRate=0.0; bestError=0.0; resetCalibrationTrial(); if(objective=="O") mode="O"; switchEnabled=farming && objective!="O"; initialScreenPending=farming && objective!="O"; gardenEnteredAt=0L; switchTarget=""; switchAt=0L; nextGarden=0L; nextIdeas=0L; lastStarAt=0L; starPeriod=162000L; goldPending=false; goldFrameAt=0L; goldStreak=0; goldLast=0L; goldHoldUntil=0L; quantumAt=0L; quantumAttempts=0; quantumFrames=0
            ledger.reset(); resourceEpoch++; resourceBoost=false
            farm=farming; totalFingers=0; boostRequested=false; missedBoosts=0; farmBusy=false; farmStep=0; farmTime=0; farmDone=0; farmFailed=0; boostUntil=0; nanoPhase=0
            nanoTest = nano && mode=="E"; nanoPending = false
            claiming = collect && mode=="E"
            claimStage = 0; popupFrames = 0; claims = 0; claimRetries=0; lastTrialTick=0
            gamePackage = activeAppPackage()?.takeIf { it == "com.computerlunch.evolution" }
            Diagnostics.log(this, "v12-switch11c start goal=$objective screen=$mode farm=$farm initialCollect=$claiming active=${activeAppPackage()} event=$foregroundPackage")
            if (collect && gamePackage == null) {
                status?.text = "Open Cells first (game package not verified)"
                Diagnostics.log(this, "Package check: active=${rootInActiveWindow?.packageName} foreground=$foregroundPackage")
                return
            }
            learning = true; confirmed = false; frames = 0; misses = 0; autoCount = 0; previousSpawn = -1L; acquiredAt = 0L; streak = 0; vx = 0f; vy = 0f
            previousMask = BooleanArray(0); background = IntArray(0)
            trackX = -1f; trackY = -1f
            val oldLog=File(filesDir,"star-learning.csv")
            if(oldLog.exists()) File(filesDir,"star-history.csv").appendText("\nSESSION "+System.currentTimeMillis()+"\n"+oldLog.readText())
            File(filesDir, "star-learning.csv").writeText("event,elapsed_ms,x_norm,y_norm,detail\n")
            startCalibration(false, true)
            startMetrics()
            if(farm) scheduleFarm()
        }

    private var playButton: Button?=null
    private fun dp(n:Int)= (n*resources.displayMetrics.density+.5f).toInt()
    private fun compactButton(label:String, action:()->Unit)=Button(this).apply {
        text=label; textSize=14f; minWidth=0; minimumWidth=0; minHeight=0; minimumHeight=0
        setPadding(dp(4),0,dp(4),0); setOnClickListener { action() }
    }
    private fun toggleFarm() { if(running) pauseAutomation() else beginLearning(true,true,true); refreshStatus() }
    private fun attachPanel(root:LinearLayout) {
        windowManager=getSystemService(WINDOW_SERVICE) as WindowManager
        val lp=WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT).apply { gravity=Gravity.TOP or Gravity.START; x=overlayX; y=overlayY }
        windowManager?.addView(root,lp); panel=root; refreshStatus()
    }
    fun showOverlay() {
        if(panel!=null && !minimized) return
        panel?.let { windowManager?.removeView(it) }; panel=null; minimized=false
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(3),dp(2),dp(3),dp(2)); setBackgroundColor(0xE91A1D24.toInt()) }
        val row=LinearLayout(this)
        val drag=compactButton("⠿") {}
        row.addView(drag,LinearLayout.LayoutParams(dp(40),dp(44))); attachDrag(drag,root)
        modeButton=compactButton(objective) {
            if(running) pauseAutomation()
            objective=when(objective) { "E" -> "I"; "I" -> "O"; else -> "E" }; mode=objective
            resourceEpoch++; ledger.invalidate(); refreshStatus()
        }
        row.addView(modeButton,LinearLayout.LayoutParams(dp(34),dp(44)))
        playButton=compactButton("▶") { toggleFarm() }
        row.addView(playButton,LinearLayout.LayoutParams(dp(40),dp(44)))
        row.addView(compactButton("−") { minimizeOverlay() },LinearLayout.LayoutParams(dp(36),dp(44)))
        row.addView(compactButton("×") { pauseAutomation(); panel?.let { windowManager?.removeView(it) }; panel=null; status=null; playButton=null; modeButton=null; minimized=false },LinearLayout.LayoutParams(dp(36),dp(44)))
        root.addView(row)
        status=TextView(this).apply { setTextColor(Color.WHITE); textSize=12f; maxLines=5 }
        root.addView(status,LinearLayout.LayoutParams(dp(200),-2))
        attachPanel(root)
    }
    private fun minimizeOverlay() {
        panel?.let { windowManager?.removeView(it) }; panel=null; minimized=true; status=null
        val root=LinearLayout(this).apply { setBackgroundColor(0xE91A1D24.toInt()) }
        val restore=compactButton("⠿ $objective") { showOverlay() }
        modeButton=restore
        root.addView(restore,LinearLayout.LayoutParams(dp(56),dp(44)))
        attachDrag(restore,root,true)
        playButton=compactButton("▶") { toggleFarm() }
        root.addView(playButton,LinearLayout.LayoutParams(dp(44),dp(44)))
        attachPanel(root)
    }

    private fun startCalibration(taps: Boolean, scan: Boolean) {
        Diagnostics.log(this, "Start: legacyTaps=$taps farm=$farm scan=$scan mode=$mode")
        running = true
        observationStart = System.currentTimeMillis()
        appendCsv("event,time_ms,x_norm,y_norm,detail")
        refreshStatus()
        if (scan) scheduleObserver()
        // Entropy-only tap calibration. Deliberately no star popup, Boost, Skip, or OK taps.
        if (taps && mode == "E") scheduleTaps()
    }

    private fun pauseAutomation() {
        if (running) {
            if(learning && sessionMono>0L) starLog("session_end",-1f,-1f,metrics())
            Diagnostics.log(this, "Paused")
        }
        heartbeat?.let { handler.removeCallbacks(it) }; heartbeat=null; sessionMono=0L
        running = false
        captureGeneration++
        learning = false
        farm = false
        claiming = false
        nanoPending = false
        detectorLoop?.let { handler.removeCallbacks(it) }
        tapLoop?.let { handler.removeCallbacks(it) }
        refreshStatus()
    }

    private fun scheduleObserver() {
        val generation = ++captureGeneration
        detectorLoop = object : Runnable {
            override fun run() {
                if (!running || generation != captureGeneration) return
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    try {
                    takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(result: ScreenshotResult) {
                                val hw: HardwareBuffer = result.hardwareBuffer
                                try {
                                    if (running && generation == captureGeneration) {
                                        frameCapturedAt=result.timestamp
                                        val hardwareBitmap = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                                        try {
                                            val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                                            try {
                                                if (bitmap != null) { if (learning) { learnFrame(bitmap); if(running && recoveryAt==0L && claimStage==0 && !nanoPending && streak==0 && gameIsActive()) readResources(bitmap) } else detectCandidate(bitmap) }
                                            } finally { bitmap?.recycle() }
                                        } finally { hardwareBitmap?.recycle() }
                                    }
                                } catch (e: Exception) {
                                    Diagnostics.log(this@FarmerAccessibilityService, android.util.Log.getStackTraceString(e))
                                    appendCsv("capture_error,${System.currentTimeMillis()},,,${e.javaClass.simpleName}")
                                    pauseAutomation()
                                    status?.text = "Capture failed: ${e.javaClass.simpleName}"
                                } finally { hw.close() }
                            }
                            override fun onFailure(errorCode: Int) {
                                if (generation != captureGeneration || !running) return
                                if (errorCode == 3) { Diagnostics.log(this@FarmerAccessibilityService, "Screenshot throttled; retry next frame"); return }
                                Diagnostics.log(this@FarmerAccessibilityService, "Screenshot failure code=$errorCode")
                                pauseAutomation()
                                appendCsv("capture_error,${System.currentTimeMillis()},,,code=$errorCode")
                            }
                        })
                    } catch (e: Exception) {
                        Diagnostics.log(this@FarmerAccessibilityService, android.util.Log.getStackTraceString(e))
                        pauseAutomation()
                        status?.text = "Screenshot request failed: ${e.javaClass.simpleName}"
                        return
                    }
                }
                if (running) handler.postDelayed(this, 350L)
            }
        }
        handler.postDelayed(detectorLoop!!, 500L)
    }

    private var calibrationIndex=0
    private var calibrationRetries=0
    private val tapVotes=mutableMapOf<java.math.BigDecimal,Int>()
    private var referenceUnit:java.math.BigDecimal?=null
    private var calibrationPhase=0
    private var calibrationAt=0L
    private var calibrationBalance:java.math.BigDecimal?=null
    private var calibrationIdle:java.math.BigDecimal?=null
    private var calibrationTap:java.math.BigDecimal?=null
    private var calibrationStrokes=0L
    private var calibrationEnd:java.math.BigDecimal?=null
    private var calibrationEndAt=0L
    private var calibrationEndStrokes=0L
    private var bestPattern=0
    private var bestRate=0.0
    private var bestError=0.0
    private val patterns=listOf(5 to 40L,1 to 40L,1 to 20L,1 to 10L,5 to 20L,5 to 10L,10 to 40L,10 to 20L,10 to 10L)
    private fun resetCalibrationTrial() { calibrationPhase=0; calibrationAt=0L; tapVotes.clear(); calibrationBalance=null; calibrationIdle=null; calibrationTap=null }
    private fun calibrateOther(readings:List<ResourceReader.Reading>, now:Long) {
        if(mode!="O" || calibrationIndex>=patterns.size) return
        if(goldPending || quantumFrames>0 || dragging || now-otherHudAt>5000L || System.currentTimeMillis()<goldHoldUntil) { resetCalibrationTrial(); return }
        val balance=readings.filter { it.kind=="O:balance" }.singleOrNull()?.value ?: return
        val observedRate=readings.filter { it.kind=="O:passive" }.singleOrNull()?.value
        val rate=observedRate ?: if(calibrationPhase==0 && calibrationBalance!=null && calibrationAt>0L && now-calibrationAt>=5000L && balance>=calibrationBalance!!) balance.subtract(calibrationBalance!!).divide(java.math.BigDecimal.valueOf((now-calibrationAt)/1000.0),java.math.MathContext.DECIMAL128) else if(calibrationPhase==2 && calibrationEnd!=null && now-calibrationEndAt>=5000L && balance>=calibrationEnd!!) balance.subtract(calibrationEnd!!).divide(java.math.BigDecimal.valueOf((now-calibrationEndAt)/1000.0),java.math.MathContext.DECIMAL128) else if(calibrationPhase==0 && calibrationBalance?.compareTo(balance)==0 && calibrationAt>0L && now-calibrationAt>=5000L) java.math.BigDecimal.ZERO else if(calibrationPhase==1 || calibrationPhase==3) calibrationIdle ?: return else if(calibrationPhase==2 && calibrationEnd?.compareTo(balance)==0 && now-calibrationEndAt>=5000L) java.math.BigDecimal.ZERO else { if(calibrationPhase==0 && (calibrationBalance==null || calibrationAt==0L || balance<calibrationBalance!!)) { calibrationBalance=balance; calibrationAt=now }; return }
        val tap=readings.filter { it.kind=="tap" }.map { it.value }.minOrNull()
        if(calibrationPhase==0) {
            if(farmBusy) return
            if(calibrationAt==0L) { calibrationAt=now; calibrationBalance=balance; return }
            if(now-calibrationAt<5000L) return
            calibrationBalance=balance; calibrationIdle=rate; calibrationStrokes=totalFingers; calibrationAt=now; calibrationPhase=1
            starLog("efficiency_start",-1f,-1f,"pattern=${patterns[calibrationIndex]} balance=$balance idle=$rate")
        } else if(calibrationPhase==1) {
            if(tap!=null) { val key=tap.stripTrailingZeros(); tapVotes[key]=(tapVotes[key]?:0)+1 }
            if(now-calibrationAt<30000L) return
            if(farmBusy) { calibrationPhase=3; return }
            calibrationEnd=balance; calibrationEndAt=now; calibrationEndStrokes=totalFingers; calibrationPhase=2
        } else if(calibrationPhase==3) {
            if(farmBusy) return
            calibrationEnd=balance; calibrationEndAt=now; calibrationEndStrokes=totalFingers; calibrationPhase=2
        } else {
            if(now-calibrationEndAt<5000L || farmBusy) return
            val start=calibrationBalance ?: return
            val end=calibrationEnd ?: return
            val idle=calibrationIdle ?: return
            val voted=tapVotes.maxByOrNull { it.value }?.takeIf { it.value>=3 }?.key
            val unit=referenceUnit ?: voted
            val seconds=(calibrationEndAt-calibrationAt)/1000.0
            val strokes=calibrationEndStrokes-calibrationStrokes
            val passive=(idle.toDouble()+rate.toDouble())/2.0*seconds
            val gain=end.subtract(start).toDouble()-passive
            val error=(start.ulp().toDouble()+end.ulp().toDouble())/2.0 + kotlin.math.abs(idle.toDouble()-rate.toDouble())*seconds/2.0
            val score=if(unit!=null && unit.toDouble()>0 && strokes>0 && seconds>0) gain/unit.toDouble()/seconds else Double.NaN
            val uncertainty=if(unit!=null && unit.toDouble()>0 && seconds>0) error/unit.toDouble()/seconds else Double.POSITIVE_INFINITY
            val valid=score.isFinite() && uncertainty.isFinite() && score>uncertainty && score*seconds<=strokes*2.0 && kotlin.math.abs(idle.toDouble()-rate.toDouble())<=idle.toDouble()*.15
            starLog("efficiency_result",-1f,-1f,"pattern=${patterns[calibrationIndex]} strokes=$strokes seconds=$seconds gain=$gain tap=$unit equivalent_taps_s=$score uncertainty=$uncertainty valid=$valid")
            if(valid && ((calibrationIndex==0) || (bestRate>0 && score-uncertainty>bestRate+bestError))) { bestPattern=calibrationIndex; bestRate=score; bestError=uncertainty }
            if(!valid && calibrationRetries<1) { calibrationRetries++; starLog("efficiency_retry",-1f,-1f,"pattern=${patterns[calibrationIndex]}"); resetCalibrationTrial(); return }
            calibrationRetries=0; calibrationIndex++; resetCalibrationTrial()
            if(calibrationIndex>=patterns.size) starLog("efficiency_selected",-1f,-1f,"pattern=${patterns[bestPattern]} equivalent_taps_s=$bestRate")
        }
    }

    private fun readResources(bitmap: Bitmap) {
        val boosted=System.currentTimeMillis()<boostUntil
        if(boosted!=resourceBoost) { resourceBoost=boosted; resourceEpoch++; ledger.invalidate() }
        val epoch=resourceEpoch; val generation=captureGeneration; val capturedMode=mode
        val pos=IntArray(2); panel?.getLocationOnScreen(pos)
        val rect=panel?.let { android.graphics.Rect(pos[0],pos[1],pos[0]+it.width,pos[1]+it.height) }
        resourceReader.scan(bitmap,rect,capturedMode) { readings ->
            if(running && generation==captureGeneration && epoch==resourceEpoch && claimStage==0 && !nanoPending && capturedMode==mode) {
                if(mode=="O" && readings.any { it.kind=="O:balance" }) otherHudAt=android.os.SystemClock.elapsedRealtime()
                calibrateOther(readings,android.os.SystemClock.elapsedRealtime())
                val accepted=ledger.accept(mode,readings,android.os.SystemClock.elapsedRealtime())
                if(accepted.isNotEmpty() && (accepted.any { it.contains(":tap=") } || (System.currentTimeMillis()-observationStart)%10000L<1800L)) starLog("resource_sample",-1f,-1f,accepted.joinToString(" ")+" boosted=$boosted step=$farmStep")
                refreshStatus()
            }
        }
    }

    private var sessionMono=0L
    private var sessionUp=0L
    private var generated=0L
    private var retained=0L
    private var dropped=0L
    private var gestureRequests=0L
    private var gestureCallbacks=0L
    private var gestureLatencySum=0L
    private var gestureLatencyMax=0L
    private var schedulerDelayMax=0L
    private var farmDue=0L
    private var nanoVerifyUntil=0L
    private var heartbeat: Runnable?=null
    private fun metrics(): String {
        val mono=android.os.SystemClock.elapsedRealtime()
        val up=android.os.SystemClock.uptimeMillis()
        return "wall_ms=${System.currentTimeMillis()} elapsedRealtime=$mono uptimeMillis=$up runtime_ms=${mono-sessionMono} awake_ms=${up-sessionUp} generated=$generated retained=$retained dropped=$dropped farm_requests=$gestureRequests farm_callbacks=$gestureCallbacks pending=${gestureRequests-gestureCallbacks} callback_avg_ms=${gestureLatencySum/maxOf(1L,gestureCallbacks)} callback_max_ms=$gestureLatencyMax scheduler_max_delay_ms=$schedulerDelayMax completed_strokes=$totalFingers farmBusy=$farmBusy mode=$mode goal=$objective claiming=$claiming stage=$claimStage"
    }
    private fun startMetrics() {
        sessionMono=android.os.SystemClock.elapsedRealtime(); sessionUp=android.os.SystemClock.uptimeMillis()
        generated=0; retained=0; dropped=0; gestureRequests=0; gestureCallbacks=0; gestureLatencySum=0; gestureLatencyMax=0; schedulerDelayMax=0; farmDue=0; nanoVerifyUntil=0
        starLog("session_start",-1f,-1f,metrics()+" baseline=5x40 fixed_step=true registered_taps=unknown")
        heartbeat=object:Runnable {
            override fun run() {
                if(!running) return
                starLog("heartbeat",-1f,-1f,metrics())
                handler.postDelayed(this,60000L)
            }
        }
        handler.postDelayed(heartbeat!!,60000L)
    }
    private fun starLog(event: String, x: Float, y: Float, detail: String) {
        generated++
        try {
            File(filesDir, "star-learning.csv").appendText("$event,${System.currentTimeMillis()-observationStart},$x,$y,${detail.replace(',', ';').replace('\n',' ')}\n")
            retained++
        } catch(e:Exception) { dropped++; android.util.Log.e("CellFarmer","CSV write failed",e) }
    }

    private var quantumAt=0L
    private var quantumAttempts=0
    private var quantumFrames=0
    private fun quantumFrame(b: Bitmap): Boolean {
        fun pixel(x:Float,y:Float)=b.getPixel((x*b.width).toInt(),(y*b.height).toInt())
        val purple=(0..10).count { val v=pixel(.18f+it*.064f,.58f); Color.red(v) in 85..155 && Color.green(v) in 50..125 && Color.blue(v)>Color.red(v)+15 }
        val gold=(0..12).sumOf { y -> (0..12).count { x -> val v=pixel(.38f+x*.02f,.38f+y*.006f); Color.red(v)>175 && Color.green(v)>100 && Color.blue(v)<100 } }
        val match=purple>=8 && gold>=8
        if(mode=="O" && match) { starLog("other_reward_dialog",.50f,.58f,"manual confirmation required"); pauseAutomation(); return true }
        if(!match) {
            quantumFrames=0
            if(quantumAt!=0L) { starLog("quantum_dialog_gone",-1f,-1f,"attempts=$quantumAttempts"); quantumAt=0L; quantumAttempts=0 }
            return false
        }
        quantumFrames++
        if(!gameIsActive() || dragging || farmBusy || quantumFrames<2) return true
        val now=System.currentTimeMillis()
        if(quantumAt!=0L && now-quantumAt<3500L) return true
        if(quantumAttempts>=2) { starLog("quantum_timeout",-1f,-1f,"dialog persists"); pauseAutomation(); return true }
        val px=.50f*b.width; val py=.58f*b.height
        val pos=IntArray(2); panel?.getLocationOnScreen(pos)
        if(panel?.let { px>=pos[0] && px<pos[0]+it.width && py>=pos[1] && py<pos[1]+it.height }==true) { pauseAutomation(); return true }
        quantumAt=now; quantumAttempts++
        val path=android.graphics.Path().apply { moveTo(px,py) }
        val gesture=android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path,0L,65L)).build()
        farmBusy=true
        val generation=captureGeneration
        val accepted=dispatchGesture(gesture,object: GestureResultCallback() {
            override fun onCompleted(g: android.accessibilityservice.GestureDescription?) { if(generation==captureGeneration) farmBusy=false }
            override fun onCancelled(g: android.accessibilityservice.GestureDescription?) { if(generation==captureGeneration) farmBusy=false }
        },handler)
        if(!accepted) farmBusy=false
        starLog("quantum_trigger",.50f,.58f,"attempt=$quantumAttempts accepted=$accepted")
        return true
    }
    private var goldX=-1f
    private var goldY=-1f
    private var goldStreak=0
    private var goldLast=0L
    private var goldHoldUntil=0L
    private var goldDx=0f
    private var goldDy=0f
    private var goldFrameAt=0L
    private var frameCapturedAt=0L
    private var goldPending=false
    private fun observeGold(b: Bitmap) {
        val pos=IntArray(2); panel?.getLocationOnScreen(pos)
        val cols=120; val rows=220
        val mask=BooleanArray(cols*rows)
        val yellow=BooleanArray(cols*rows)
        for(y in 38..198) for(x in 1..112) {
            if(x>110 && y>80) continue
            if(x<15 && y>145) continue
            val px=x*b.width/cols; val py=y*b.height/rows
            if(panel?.let { px>=pos[0] && px<pos[0]+it.width && py>=pos[1] && py<pos[1]+it.height }==true) continue
            val v=b.getPixel(px,py)
            val r=Color.red(v); val g=Color.green(v); val blue=Color.blue(v)
            yellow[y*cols+x]=r>165 && g>145 && blue<110 && g>blue+65
            mask[y*cols+x]=if(mode=="O") r>145 && g in 65..225 && r>blue+45 && g>blue+20 else r>155 && g in 55..205 && r>g+30 && blue<85
        }
        val q=IntArray(mask.size)
        val candidates=mutableListOf<Triple<Float,Float,Int>>()
        for(i in mask.indices) {
            if(!mask[i]) continue
            mask[i]=false; q[0]=i
            var head=0; var tail=1; var sx=0; var sy=0
            while(head<tail) {
                val k=q[head++]; val x=k%cols; val y=k/cols
                sx+=x; sy+=y
                for(dy in -1..1) for(dx in -1..1) {
                    val nx=x+dx; val ny=y+dy
                    if(nx !in 0 until cols || ny !in 0 until rows) continue
                    val j=ny*cols+nx
                    if(mask[j]) { mask[j]=false; q[tail++]=j }
                }
            }
            if(tail in 8..220) {
                val cx=sx.toFloat()/tail; val cy=sy.toFloat()/tail
                val plume=cx in 28f..65f && cy in 65f..139f
                var halo=0; var sectors=0
                for(yy in maxOf(0,cy.toInt()-15)..minOf(rows-1,cy.toInt()+15))
                    for(xx in maxOf(0,cx.toInt()-15)..minOf(cols-1,cx.toInt()+15)) {
                        val dx=xx-cx; val dy=yy-cy
                        val d=dx*dx+dy*dy
                        if(d in 36f..225f && yellow[yy*cols+xx]) {
                            halo++
                            val sector=(if(dx>=0) 1 else 0)+(if(dy>=0) 2 else 0)
                            sectors=sectors or (1 shl sector)
                        }
                    }
                val edge=cx<15f || cx>100f || cy<60f || cy>175f
                if((halo>=8 && Integer.bitCount(sectors)>=2 && (!plume || tail>=16)) || (edge && !plume && halo>=3 && tail>=8))
                    candidates.add(Triple(cx/cols,cy/rows,tail))
            }
        }
        val now=System.currentTimeMillis()
        val best=if(goldStreak>0) candidates.filter {
            val d=kotlin.math.abs(it.first-goldX)+kotlin.math.abs(it.second-goldY)
            val dx=it.first-goldX; val dy=it.second-goldY
            val dot=dx*goldDx+dy*goldDy
            val norm=kotlin.math.sqrt((dx*dx+dy*dy)*(goldDx*goldDx+goldDy*goldDy))
            d in .009f.. .15f && (goldStreak<2 || (norm>0f && dot>norm*.88f && kotlin.math.abs(dx-goldDx)+kotlin.math.abs(dy-goldDy)<.035f))
        }.minByOrNull { kotlin.math.abs(it.first-goldX)+kotlin.math.abs(it.second-goldY) }
        else null
        val chosen=best ?: candidates.maxByOrNull { it.third }
        if(chosen==null) { goldStreak=0; goldFrameAt=0L; return }
        val dt=(frameCapturedAt-goldFrameAt).coerceIn(100L,1000L)
        goldFrameAt=frameCapturedAt
        val dx=chosen.first-goldX; val dy=chosen.second-goldY
        goldX=chosen.first; goldY=chosen.second
        goldDx=dx; goldDy=dy
        goldStreak=if(best!=null) goldStreak+1 else 1
        val edgeTrack=goldX<.125f || goldX>.833f || goldY<.273f || goldY>.795f
        val required=if(edgeTrack) 3 else 4
        if(goldStreak>=required-1 && now-goldLast>1800L) goldHoldUntil=now+450L
        if(goldStreak<required || now-goldLast<1800L) return
        if(goldPending) return
        val seenAt=frameCapturedAt
        val sx=goldX; val sy=goldY
        val width=b.width; val height=b.height
        val generation=captureGeneration
        val deadline=android.os.SystemClock.uptimeMillis()+180L
        goldPending=true; goldHoldUntil=now+1400L
        starLog("gold_candidate",sx,sy,"cells=${chosen.third} streak=$goldStreak busy=$farmBusy frame_dt=$dt dx=$dx dy=$dy")
        val attempt=object:Runnable {
            override fun run() {
                if(generation!=captureGeneration || !running) return
                fun abandon(reason:String) {
                    goldPending=false; goldStreak=0; goldLast=System.currentTimeMillis(); goldHoldUntil=goldLast+150L
                    starLog("gold_blocked",sx,sy,reason)
                }
                if((mode!="I" && mode!="O") || recoveryAt>0L || dragging || !gameIsActive() || switchTarget.isNotEmpty() || claimStage!=0 || quantumFrames>0) { abandon("screen or interaction changed"); return }
                if(farmBusy) {
                    if(android.os.SystemClock.uptimeMillis()<deadline) handler.postDelayed(this,8L) else abandon("gesture drain timeout")
                    return
                }
                val age=(android.os.SystemClock.uptimeMillis()-seenAt).coerceAtLeast(0L)
                if(age>450L) { abandon("stale frame age=$age"); return }
                val lead=((age+35L).toFloat()/dt).coerceIn(0f,1.25f)
                val tx=sx+dx*lead; val ty=sy+dy*lead
                if(tx !in .015f.. .875f || ty !in .20f.. .845f || (tx<.13f && ty>.66f)) { abandon("outside safe target region x=$tx y=$ty"); return }
                val px=tx*width; val py=ty*height
                val p=IntArray(2); panel?.getLocationOnScreen(p)
                if(panel?.let { px>=p[0] && px<p[0]+it.width && py>=p[1] && py<p[1]+it.height }==true) { abandon("overlay blocks target"); return }
                val path=android.graphics.Path().apply { moveTo(px,py) }
                val gesture=android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path,0L,45L)).build()
                farmBusy=true
                val accepted=dispatchGesture(gesture,object: GestureResultCallback() {
                    override fun onCompleted(g: android.accessibilityservice.GestureDescription?) { if(generation==captureGeneration) { farmBusy=false; starLog("gold_tap_completed",tx,ty,"reward not yet verified") } }
                    override fun onCancelled(g: android.accessibilityservice.GestureDescription?) { if(generation==captureGeneration) { farmBusy=false; starLog("gold_tap_cancelled",tx,ty,"") } }
                },handler)
                goldPending=false; goldLast=System.currentTimeMillis(); goldHoldUntil=goldLast+1100L; goldStreak=0
                if(!accepted) farmBusy=false
                starLog("gold_tap",tx,ty,"accepted=$accepted age_ms=$age lead=$lead frame_dt=$dt")
            }
        }
        handler.post(attempt)
    }


    private var objective="E"
    private var initialScreenPending=false
    private var gardenEnteredAt=0L
    private var switchEnabled=false
    private var switchTarget=""
    private var switchAt=0L
    private var nextGarden=0L
    private var nextIdeas=0L
    private var lastStarAt=0L
    private var starPeriod=162000L

    private fun selectedScreen(b: Bitmap, target: String): Boolean {
        var count=0
        val y0=if(target=="I") .80f else .725f
        val pos=IntArray(2); panel?.getLocationOnScreen(pos)
        if(panel?.let { pos[0]<b.width*.975f && pos[0]+it.width>b.width*.895f && pos[1]<b.height*(y0+.06f) && pos[1]+it.height>b.height*y0 }==true) return false
        for(y in 0..12) for(x in 0..16) {
            val c=b.getPixel(((.895f+x*.005f)*b.width).toInt(),((y0+y*.005f)*b.height).toInt())
            if(Color.blue(c)>150 && Color.green(c)>140 && Color.blue(c)>Color.red(c)+25) count++
        }
        return count>=8
    }

    private fun switchFrame(b: Bitmap): Boolean {
        if(!switchEnabled) return false
        val now=System.currentTimeMillis()
        if(switchTarget.isNotEmpty()) {
            if(now-switchAt>=700L && selectedScreen(b,switchTarget) && !selectedScreen(b,if(switchTarget=="I") "E" else "I")) {
                mode=switchTarget; switchTarget=""; modeButton?.text="E / I: $objective"
                claiming=mode=="E"; nanoTest=claiming; if(claiming) gardenEnteredAt=now
                resourceEpoch++; ledger.invalidate(); streak=0; misses=0; trackX=-1f; trackY=-1f; vx=0f; vy=0f
                background=IntArray(0); previousMask=BooleanArray(0); frames=1
                goldStreak=0; goldHoldUntil=0L; farmTime=0; farmDone=0; farmFailed=0; lastTrialTick=0
                starLog("screen_switch_verified",-1f,-1f,"mode=$mode")
                return true
            }
            if(now-switchAt>5000L) { starLog("screen_switch_timeout",-1f,-1f,"target=$switchTarget"); pauseAutomation() }
            return true
        }
        val target=if(mode=="E" && nextIdeas>0L && now>=nextIdeas) "I" else if(mode=="I" && nextGarden>0L && now>=nextGarden) "E" else return false
        if(claimStage!=0 || nanoPending || quantumFrames>0 || streak>0 || dragging || goldPending || now<goldHoldUntil) return false
        if(farmBusy) return false
        if(!gameIsActive() || !selectedScreen(b,mode)) { suspendForRecovery("switch source not verified"); return true }
        val x=.94f; val y=if(target=="I") .827f else .758f
        val px=x*b.width; val py=y*b.height
        val pos=IntArray(2); panel?.getLocationOnScreen(pos)
        if(panel?.let { px>=pos[0] && px<pos[0]+it.width && py>=pos[1] && py<pos[1]+it.height }==true) { starLog("screen_switch_blocked",x,y,"overlay"); pauseAutomation(); return true }
        switchTarget=target; switchAt=now
        if(target=="I") nextIdeas=0L else nextGarden=0L
        val path=android.graphics.Path().apply { moveTo(px,py) }
        val gesture=android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path,0L,65L)).build()
        starLog("screen_switch_requested",x,y,"target=$target")
        if(!dispatchGesture(gesture,null,null)) { starLog("screen_switch_rejected",x,y,"target=$target"); pauseAutomation() }
        return true
    }

    private var otherHudAt=0L
    private var recoveryAt=0L
    private var recoveryReason=""
    private fun suspendForRecovery(reason:String) {
        if(recoveryAt==0L) {
            recoveryAt=android.os.SystemClock.elapsedRealtime(); recoveryReason=reason
            lastTrialTick=0; resourceEpoch++; ledger.invalidate()
            starLog("recovery_wait",-1f,-1f,reason)
        }
        if(android.os.SystemClock.elapsedRealtime()-recoveryAt>=15000L) {
            starLog("recovery_timeout",-1f,-1f,recoveryReason); pauseAutomation()
        }
    }
    private fun learnFrame(bitmap: Bitmap) {
        if(farm && !gameIsActive()) {
            if(mode=="O") { starLog("other_pause",-1f,-1f,"game left; manual restart required"); pauseAutomation(); return }
            if(claimStage!=0 || nanoPending || switchTarget.isNotEmpty() || quantumFrames>0) {
                starLog("recovery_unsafe",-1f,-1f,"interrupted reward or switch"); pauseAutomation()
            } else suspendForRecovery("game not active")
            return
        }
        if(farm && mode=="O") {
            frames++
            if(quantumFrame(bitmap)) { resetCalibrationTrial(); return }
            val age=android.os.SystemClock.elapsedRealtime()-otherHudAt
            if(otherHudAt==0L || age>8000L) {
                if(System.currentTimeMillis()-observationStart>30000L && (otherHudAt==0L || age>30000L)) { starLog("other_pause",-1f,-1f,"currency HUD not verified"); pauseAutomation() }
                return
            }
            observeGold(bitmap)
            if(goldPending || System.currentTimeMillis()<goldHoldUntil) resetCalibrationTrial()
            return
        }
        if(farm && recoveryAt>0L) {
            if(!selectedScreen(bitmap,mode) || selectedScreen(bitmap,if(mode=="I") "E" else "I")) {
                suspendForRecovery(recoveryReason); return
            }
            starLog("recovery_resumed",-1f,-1f,"reason=$recoveryReason duration_ms=${android.os.SystemClock.elapsedRealtime()-recoveryAt}")
            recoveryAt=0L; recoveryReason=""; streak=0; misses=0; trackX=-1f; trackY=-1f; goldStreak=0
        }
        if(nanoVerifyUntil>0L) {
            val now=android.os.SystemClock.elapsedRealtime()
            if(nanoActive(bitmap) && claimStage==0 && !nanoPending) { starLog("nano_activation_verified",.067f,.754f,"active toggle visible"); nanoVerifyUntil=0L }
            else if(now>=nanoVerifyUntil) { starLog("nano_activation_unverified",.067f,.754f,"toggle not confirmed in existing frames"); nanoVerifyUntil=0L }
        }
        if(farm && claimStage==0 && !nanoPending && quantumFrame(bitmap)) return
        if(farm && initialScreenPending) {
            if(gameIsActive() && !dragging && handleClaimFrame(bitmap)) return
            val garden=selectedScreen(bitmap,"E"); val ideas=selectedScreen(bitmap,"I")
            if(garden==ideas) { if(System.currentTimeMillis()-maxOf(observationStart,claimAt,quantumAt)>5000L) { starLog("initial_screen_unverified",-1f,-1f,"garden=$garden ideas=$ideas"); pauseAutomation() }; return }
            mode=if(garden) "E" else "I"; claiming=garden; nanoTest=garden
            initialScreenPending=false
            if(garden) gardenEnteredAt=System.currentTimeMillis()
            if(ideas && !(objective=="I" && lastStarAt>0L)) nextGarden=System.currentTimeMillis()
            if(garden && objective=="I" && lastStarAt>0L) nextIdeas=System.currentTimeMillis()
            starLog("initial_screen",-1f,-1f,"goal=$objective screen=$mode")
        }
        if(farm && switchFrame(bitmap)) return
        if(farm && mode=="I") {
            if(!selectedScreen(bitmap,"I") || selectedScreen(bitmap,"E")) {
                suspendForRecovery("Ideas selection not verified"); return
            }
            observeGold(bitmap); frames++; return
        }
        if (claiming) {
            if (!gameIsActive()) {
                starLog("claim_abort",-1f,-1f,"game not active")
                pauseAutomation(); return
            }
            if (claimStage != 0) { handleClaimFrame(bitmap); return }
            if (!nanoPending && handleClaimFrame(bitmap)) return
        }
        if (nanoPending && System.currentTimeMillis()-nanoAt>6500L) { starLog("nano_timeout",trackX,trackY,"reacquisition failed"); pauseAutomation(); return }
        if (nanoPending && handleNano(bitmap)) return
        val cols = 90
        val rows = 160
        val n = cols * rows
        val elapsed = System.currentTimeMillis() - observationStart
        if (background.size != n) { background = IntArray(n); previousMask = BooleanArray(n) }
        val mask = BooleanArray(n)
        val pos = IntArray(2)
        panel?.getLocationOnScreen(pos)
        for (y in 0 until rows) for (x in 0 until cols) {
            val px = (x + 0.5f) * bitmap.width / cols
            val py = (y + 0.5f) * bitmap.height / rows
            if (py > bitmap.height * .97f) continue
            if (panel != null && px >= pos[0] && px < pos[0]+panel!!.width && py >= pos[1] && py < pos[1]+panel!!.height) continue
            val c = bitmap.getPixel(px.toInt(), py.toInt())
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            val i = y * cols + x
            mask[i] = b > 145 && g > 125 && r > 100 && b > r * 1.03f
            if (System.currentTimeMillis()-gardenEnteredAt < 18000L && mask[i]) background[i]++
        }
        if (System.currentTimeMillis()-gardenEnteredAt < 18000L || frames==0) frames++
        val seen = BooleanArray(n)
        val queue = IntArray(n)
        val candidates = mutableListOf<Triple<Float,Float,Int>>()
        for (i in 0 until n) {
            if (seen[i] || !mask[i] || background[i] > max(1, frames/8)) continue
            var head = 0; var tail = 1; queue[0] = i; seen[i] = true
            var sx = 0; var sy = 0; var changed = 0
            while (head < tail) {
                val k = queue[head++]; val x = k % cols; val y = k / cols
                sx += x; sy += y
                if (!previousMask[k]) changed++
                for (dy in -1..1) for (dx in -1..1) {
                    val nx=x+dx; val ny=y+dy
                    if (nx !in 0 until cols || ny !in 0 until rows) continue
                    val j=ny*cols+nx
                    if (!seen[j] && mask[j] && background[j] <= max(1,frames/8)) { seen[j]=true; queue[tail++]=j }
                }
            }
            if (tail in 2..500 && changed > 0) candidates.add(Triple((sx.toFloat()/tail+.5f)/cols,(sy.toFloat()/tail+.5f)/rows,tail))
        }
        previousMask = mask
        run {
            val best = if (trackX < 0) {
                candidates.filter { (it.first in .70f.. .84f && it.second in .69f.. .85f) || (farm && System.currentTimeMillis()-gardenEnteredAt<12000L && it.first in .70f.. .89f && it.second in .43f.. .69f) }
                    .minByOrNull { kotlin.math.abs(it.first-.78f)+kotlin.math.abs(it.second-.74f) }
            } else {
                val px = trackX + vx * (misses+1)
                val py = trackY + vy * (misses+1)
                candidates.filter { kotlin.math.abs(it.first-px)<.035f+misses*.008f && kotlin.math.abs(it.second-py)<.025f+misses*.006f }
                    .minByOrNull { (it.first-px)*(it.first-px)+(it.second-py)*(it.second-py)*3f }
            }
            if (best != null) {
                if (trackX >= 0) {
                    vx = .5f*vx + .5f*(best.first-trackX)/(misses+1)
                    vy = .5f*vy + .5f*(best.second-trackY)/(misses+1)
                }
                if (streak == 0) acquiredAt = elapsed
                trackX=best.first; trackY=best.second; misses=0; streak++
                if (streak == 6) {
                    if (vy < -.002f && vx > -.003f) {
                        autoCount++
                        starLog("auto_visible",trackX,trackY,"first_ms=$acquiredAt interval_ms=${if(previousSpawn<0) -1 else acquiredAt-previousSpawn}")
                        previousSpawn = acquiredAt
                        if(switchEnabled) { val at=observationStart+acquiredAt; val delta=at-lastStarAt; if(lastStarAt>0L && delta in 145000L..180000L) starPeriod=(starPeriod*3+delta)/4; lastStarAt=at }
                        if (claiming) {
                            if (nanoTest && nanoOrange(bitmap) && !nanoActive(bitmap)) {
                                nanoPending=true; nanoPhase=1; nanoAt=System.currentTimeMillis()
                                claimTap(bitmap,.067f,.754f,"nanobot_tap")
                            } else {
                                if(nanoTest) starLog("nano_skip",.067f,.754f,if(nanoActive(bitmap)) "already active" else "cooldown or uncertain; no reset probe")
                                boostRequested=false; claimRetries=0; claimStage=1; claimAt=System.currentTimeMillis(); popupFrames=0
                                claimTap(bitmap,trackX+vx*.5f,trackY+vy*.5f,"star_tap")
                            }
                            return
                        }
                    } else {
                        trackX=-1f; trackY=-1f; streak=0; vx=0f; vy=0f
                    }
                }
                if (nanoPending && nanoPhase!=2 && streak>=6 && System.currentTimeMillis()-nanoAt>=650L) {
                    nanoPending=false
                    boostRequested=false; claimRetries=0; claimStage=1; claimAt=System.currentTimeMillis(); popupFrames=0
                    claimTap(bitmap,trackX+vx*.5f,trackY+vy*.5f,"star_tap")
                    return
                }
                if (streak >= 6) starLog("consistent_track",trackX,trackY,"cells=${best.third}")
            } else {
                misses++
                if (streak >= 6 && (misses == 1 || misses == 4)) starLog("track_missing",trackX,trackY,"frames=$misses")
                if (misses >= (if(nanoPending) 20 else if(streak>=6) 10 else 2)) {
                    if (streak>=6) starLog("auto_lost",trackX,trackY,"last_seen_ms=${elapsed-misses*350L}")
                    trackX=-1f; trackY=-1f; streak=0; vx=0f; vy=0f; misses=0
                }
            }
        }
        refreshStatus()
    }

    private fun nanoActive(b: Bitmap): Boolean {
        var white=0; var orange=0
        for(i in 0..12) for(j in 0..8) {
            val c=b.getPixel(((.083f+i*.0065f)*b.width).toInt(),((.728f+j*.0024f)*b.height).toInt())
            val r=Color.red(c); val g=Color.green(c); val bl=Color.blue(c)
            if(r>225 && g>225 && bl>225) white++
            if(r>200 && g in 95..210 && bl<110) orange++
        }
        return white>=4 && orange>=12
    }

    private fun nanoOrange(b: Bitmap): Boolean {
        var orange=0; var total=0
        for(i in 0..12) for(j in 0..12) {
            val c=b.getPixel(((.045f+i*.0035f)*b.width).toInt(),((.738f+j*.0025f)*b.height).toInt())
            if(Color.red(c)>95 && Color.red(c)>Color.green(c)*1.12 && Color.green(c)>Color.blue(c)*1.12) orange++
            total++
        }
        starLog("nano_icon",.067f,.754f,"orange=$orange samples=$total active=${nanoActive(b)} ready=${nanoReady(b)}")
        return orange>=20
    }

    private fun nanoReady(b: Bitmap): Boolean {
        // Bright orange ring; active toggle always takes precedence.
        var bright=0
        for(i in 0 until 36) {
            val a=i*Math.PI/18
            val x=.067+ .045*kotlin.math.cos(a)
            val y=.754+ .020*kotlin.math.sin(a)
            val c=b.getPixel((x*b.width).toInt(),(y*b.height).toInt())
            if(Color.red(c)>185 && Color.green(c) in 85..205 && Color.blue(c)<145) bright++
        }
        return bright>=12 && !nanoActive(b)
    }

    private fun handleNano(b: Bitmap): Boolean {
        // A cooldown popup may appear if the icon was misclassified. Only recognize
        // the supplied purple Infinity recharge layout; otherwise never blindly tap.
        var purple=0
        for(i in 0..10) {
            val c=b.getPixel(((.18f+i*.064f)*b.width).toInt(),(.61f*b.height).toInt())
            val r=Color.red(c); val g=Color.green(c); val bl=Color.blue(c)
            if(r in 85..155 && g in 50..125 && bl in 115..200 && bl>r+15 && r>g+12) purple++
        }
        if(purple>=8 && nanoPhase==1) {
            nanoPhase=2
            claimTap(b,.50f,.60f,"nano_free_recharge")
            return true
        }
        if(nanoPhase==2) {
            if(purple>=8) return true
            if(nanoActive(b)) { nanoPhase=3; return false }
            if(nanoOrange(b)) { nanoPhase=3; claimTap(b,.067f,.754f,"nano_activate_after_recharge"); return true }
            return true
        }
        return false
    }

    private fun scheduleFarm() {
        val generation=captureGeneration
        val points=listOf(.38f to .48f,.44f to .53f,.33f to .52f,.42f to .44f,.48f to .49f,.31f to .46f,.36f to .56f,.46f to .57f,.49f to .43f,.40f to .59f)
        val intervals=listOf(40L)
        val fingers=listOf(5).filter { it<=android.accessibilityservice.GestureDescription.getMaxStrokeCount() }
        val half=fingers.size*intervals.size
        tapLoop=object: Runnable {
            override fun run() {
                if(!running || !farm || generation!=captureGeneration) return
                if(!gameIsActive()) { if(mode=="O") { starLog("other_pause",-1f,-1f,"game left; manual restart required"); pauseAutomation(); return }; if(claimStage!=0 || nanoPending || switchTarget.isNotEmpty() || quantumFrames>0) { starLog("recovery_unsafe",-1f,-1f,"interrupted reward or switch"); pauseAutomation(); return }; suspendForRecovery("game not active"); if(running) { farmDue=android.os.SystemClock.uptimeMillis()+100L; handler.postDelayed(this,100L) }; return }
                val now=android.os.SystemClock.uptimeMillis()
                if(farmDue>0L) schedulerDelayMax=maxOf(schedulerDelayMax,now-farmDue)
                val boosted=System.currentTimeMillis()<boostUntil
                if(boosted!=resourceBoost) { resourceBoost=boosted; resourceEpoch++; ledger.invalidate() }
                val allowed=(mode!="O" || (otherHudAt>0L && android.os.SystemClock.elapsedRealtime()-otherHudAt<=8000L && (calibrationIndex>=patterns.size || calibrationPhase==1))) && !goldPending && recoveryAt==0L && frames>0 && !initialScreenPending && switchTarget.isEmpty() && !(switchEnabled && ((mode=="E" && nextIdeas>0L && System.currentTimeMillis()>=nextIdeas && streak==0) || (mode=="I" && nextGarden>0L && System.currentTimeMillis()>=nextGarden))) && System.currentTimeMillis()>=goldHoldUntil && quantumFrames==0 && claimStage==0 && !nanoPending && streak==0
                if(!allowed || dragging || boosted) lastTrialTick=0
                if(!allowed || farmBusy || dragging) { farmDue=android.os.SystemClock.uptimeMillis()+10L; handler.postDelayed(this,10L); return }
                val step=farmStep.coerceAtMost(half*2-1)
                val probe=false
                val isolated=false
                val pattern=patterns[if(calibrationIndex<patterns.size) calibrationIndex else bestPattern]
                val count=if(mode=="O") minOf(pattern.first,android.accessibilityservice.GestureDescription.getMaxStrokeCount()) else if(probe) 1 else fingers[(step/intervals.size)%fingers.size]
                val interval=if(mode=="O") pattern.second else if(probe) 700L else intervals[step%intervals.size]
                val stagger=false
                if(probe) lastTrialTick=0
                val duration=if(stagger) count*3L else 12L
                val dm=resources.displayMetrics
                val pos=IntArray(2); panel?.getLocationOnScreen(pos)
                val builder=android.accessibilityservice.GestureDescription.Builder()
                for(i in 0 until count) {
                    val point=if(isolated && i==count-1) (.72f to .40f) else points[i]
                    val x=point.first*dm.widthPixels; val y=point.second*dm.heightPixels
                    if(panel!=null && x>=pos[0] && x<pos[0]+panel!!.width && y>=pos[1] && y<pos[1]+panel!!.height) continue
                    val path=android.graphics.Path().apply { moveTo(x,y) }
                    builder.addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path,if(stagger) i*3L else 0L,duration))
                }
                val gesture=try { builder.build() } catch (_: IllegalStateException) { farmDue=android.os.SystemClock.uptimeMillis()+100L; handler.postDelayed(this,100L); return }
                val actual=gesture.strokeCount
                gestureRequests++
                farmBusy=true
                val accepted=dispatchGesture(gesture,object: GestureResultCallback() {
                    private fun finish(ok:Boolean) {
                        if(generation!=captureGeneration) return
                        farmBusy=false
                        val latency=android.os.SystemClock.uptimeMillis()-now
                        gestureCallbacks++; gestureLatencySum+=latency; gestureLatencyMax=maxOf(gestureLatencyMax,latency)
                        if(ok) { totalFingers+=actual; ledger.taps(mode,actual,android.os.SystemClock.elapsedRealtime()) }
                        if(!probe && !boosted && claimStage==0 && !nanoPending) {
                            if(ok) farmDone+=actual else farmFailed++
                            val end=android.os.SystemClock.uptimeMillis()
                            farmTime+=if(lastTrialTick==0L) end-now else (end-lastTrialTick).coerceAtMost(150L)
                            lastTrialTick=end
                            if(farmStart==0L) farmStart=now
                            if(farmTime>=20000L) {
                                starLog("tap_trial",-1f,-1f,"mode=$mode step=$step fingers=$count interval=$interval stagger=$stagger completed=$farmDone cancelled=$farmFailed active_ms=$farmTime")
                                farmStep=(farmStep+1)%half; farmTime=0; farmDone=0; farmFailed=0; farmStart=0; lastTrialTick=0
                            }
                        }
                    }
                    override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) { finish(true) }
                    override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) { finish(false) }
                },handler)
                if(!accepted) { gestureRequests--; farmBusy=false; farmFailed++; starLog("tap_rejected",-1f,-1f,"step=$step"); pauseAutomation(); return }
                farmDue=android.os.SystemClock.uptimeMillis()+maxOf(interval,duration)
                handler.postDelayed(this,maxOf(interval,duration))
            }
        }
        handler.post(tapLoop!!)
    }

    private fun activeAppPackage(): String? {
        val active = rootInActiveWindow?.packageName?.toString()
        if (active != null && active != packageName) return active
        return windows.firstOrNull {
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
        }?.root?.packageName?.toString()
    }

    private fun gameIsActive(): Boolean = gamePackage != null && activeAppPackage() == gamePackage

    private fun claimTap(bitmap: Bitmap, x: Float, y: Float, event: String) {
        val px=x*bitmap.width; val py=y*bitmap.height
        val pos=IntArray(2); panel?.getLocationOnScreen(pos)
        if (panel != null && px>=pos[0] && px<pos[0]+panel!!.width && py>=pos[1] && py<pos[1]+panel!!.height) {
            starLog("claim_abort",x,y,"overlay blocks target"); pauseAutomation(); return
        }
        if (!running || (!claiming && !(initialScreenPending && claimStage!=0)) || !gameIsActive()) { starLog("claim_abort",x,y,"running=$running claiming=$claiming startup=$initialScreenPending active=${gameIsActive()}"); pauseAutomation(); return }
        val path=android.graphics.Path().apply { moveTo(px,py) }
        val gesture=android.accessibilityservice.GestureDescription.Builder().addStroke(
            android.accessibilityservice.GestureDescription.StrokeDescription(path,0,45)).build()
        if(event=="nanobot_tap" || event=="nano_activate_after_recharge") nanoVerifyUntil=android.os.SystemClock.elapsedRealtime()+12000L
        starLog(event,x,y,"requested")
        if (!dispatchGesture(gesture,object: GestureResultCallback() {
            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) { starLog("gesture_completed",x,y,event) }
            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) { starLog("gesture_cancelled",x,y,event); pauseAutomation() }
        },handler)) { starLog("claim_abort",x,y,"gesture rejected"); pauseAutomation() }
    }

    private fun handleClaimFrame(bitmap: Bitmap): Boolean {
        // Match wide button color and dark modal header at positions from supplied screenshots.
        fun sample(x: Float,y: Float): Int = bitmap.getPixel((x*bitmap.width).toInt(),(y*bitmap.height).toInt())
        fun buttonMatch(y: Float, purple: Boolean): Boolean {
            var matches=0
            for (i in 0..10) {
                val c=sample(.18f+i*.064f,y)
                val r=Color.red(c); val g=Color.green(c); val b=Color.blue(c)
                if (if(purple) r in 85..155 && g in 50..125 && b in 115..200 && b>r+15 && r>g+12
                    else r in 25..100 && g in 80..165 && b in 110..195 && b>g+10 && g>r+25) matches++
            }
            return matches>=8
        }
        fun darkHeader(y: Float): Boolean = listOf(.16f,.24f,.76f,.84f).all {
            val c=sample(it,y); Color.red(c)<55 && Color.green(c)<55 && Color.blue(c)<55
        }
        val purpleRows=listOf(.55f,.573f,.61f).count { buttonMatch(it,true) }
        val gameplay=selectedScreen(bitmap,"E") != selectedScreen(bitmap,"I")
        val boost=purpleRows>=2 && ((darkHeader(.33f) || darkHeader(.34f)) || !gameplay)
        val blueRows=listOf(.52f,.535f,.55f).count { buttonMatch(it,false) }
        val ok=blueRows>=2 && ((darkHeader(.44f) || darkHeader(.45f) || darkHeader(.46f)) || !gameplay)
        val now=System.currentTimeMillis()
        if(claimStage==0) {
            if(!boost && !ok) return false
            claimStage=1; claimAt=now; claimRetries=0; boostRequested=false; popupFrames=0
            if(switchEnabled && lastStarAt==0L) { lastStarAt=now; starLog("star_timing_estimated",-1f,-1f,"existing reward dialog; spawn time unknown") }
            starLog("existing_reward_dialog",-1f,-1f,"boost=$boost ok=$ok")
        }
        if(claimStage in 1..2 && !boost && !ok && !gameplay && now-claimAt>2200L && claimRetries==0 && !dragging) {
            claimRetries++; claimAt=now; popupFrames=0
            if(claimStage==1) { claimStage=2; boostRequested=true; starLog("coordinate_fallback",.50f,.573f,"expected boost; modal obscures selectors"); claimTap(bitmap,.50f,.573f,"boost_coordinate") }
            else { claimStage=3; boostUntil=0L; starLog("coordinate_fallback",.50f,.535f,"expected confirmation; modal obscures selectors"); claimTap(bitmap,.50f,.535f,"ok_coordinate") }
            return true
        }
        if(now-claimAt>8000L) {
            val retryBoost=boost && (claimStage==1 || claimStage==2)
            val retryOk=ok && !boost && (claimStage in 1..3)
            if(claimRetries==0 && (retryBoost || retryOk)) {
                claimRetries++; claimAt=now; popupFrames=0
                starLog("claim_retry",-1f,-1f,"stage=$claimStage step=$farmStep")
                if(retryBoost) { boostRequested=true; claimStage=2; claimTap(bitmap,.50f,.573f,"boost_retry") }
                else { if(!boostRequested && claimStage!=3) missedBoosts++; claimStage=3; boostUntil=if(boostRequested) now+15000L else 0L; claimTap(bitmap,.50f,.535f,"reward_retry") }
                return true
            }
            val detail="stage=$claimStage step=$farmStep boost=$boost ok=$ok retries=$claimRetries completed=$totalFingers"
            starLog("claim_timeout",-1f,-1f,detail)
            Diagnostics.log(this,"Suspected reward freeze: $detail")
            pauseAutomation(); return true
        }
        if(claimStage==2 && !boost && !ok && now-claimAt>1800L && (selectedScreen(bitmap,"E") != selectedScreen(bitmap,"I"))) {
            starLog("reward_closed_unverified",-1f,-1f,"confirmation absent; gameplay visible")
            boostUntil=0L; claimStage=3; popupFrames=0
        }
        val matched=when(claimStage) { 1 -> boost || ok; 2 -> ok && !boost; 3 -> !ok && !boost && gameplay; else -> false }
        popupFrames=if(matched) popupFrames+1 else 0
        if(popupFrames<2) return true
        popupFrames=0; claimAt=now
        when(claimStage) {
            1 -> { if(boost) { boostRequested=true; claimStage=2; claimTap(bitmap,.50f,.573f,"boost_tap") } else { missedBoosts++; starLog("boost_missed",-1f,-1f,"direct reward confirmation"); claimStage=3; claimTap(bitmap,.50f,.535f,"reward_direct_ok") } }
            2 -> { boostUntil=now+15000L; claimStage=3; claimTap(bitmap,.50f,.535f,"reward_ok_tap") }
            3 -> {
                if(switchEnabled && objective=="I" && lastStarAt>0L) { nextIdeas=now; nextGarden=lastStarAt+starPeriod-(if(autoCount>=2) 5000L else 10000L); starLog("switch_schedule",-1f,-1f,"period_ms=$starPeriod ideas_in_ms=${nextIdeas-now} garden_in_ms=${nextGarden-now}") }
                claims++; starLog("claim_sequence_finished",-1f,-1f,"dialogs no longer matched count=$claims")
                resourceEpoch++; ledger.invalidate(); claimStage=0; trackX=-1f; trackY=-1f; streak=0; misses=0; vx=0f; vy=0f
            }
        }
        refreshStatus()
        return true
    }

    // Heuristic seed detector: bright blue-white pixels in the lower-right orbit corridor.
    // It is intentionally observation-only and requires real-device validation.
    private fun detectCandidate(bitmap: Bitmap) {
        val w = bitmap.width; val h = bitmap.height
        val x0 = (w * 0.55f).toInt(); val x1 = (w * 0.94f).toInt()
        val y0 = (h * 0.62f).toInt(); val y1 = (h * 0.88f).toInt()
        var count = 0; var sx = 0L; var sy = 0L
        val step = max(2, minOf(w, h) / 360)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = bitmap.getPixel(x, y)
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                if (b > 145 && g > 125 && r > 105 && b >= r * 1.05 && g >= r * 0.92) {
                    count++; sx += x; sy += y
                }
                x += step
            }
            y += step
        }
        val now = System.currentTimeMillis()
        if (count >= 5) {
            val cx = sx.toFloat() / count / w
            val cy = sy.toFloat() / count / h
            if (now - lastDetection > 1200L) {
                spawnCount++
                appendCsv("candidate_start,$now,$cx,$cy,pixels=$count")
            } else {
                appendCsv("track,$now,$cx,$cy,pixels=$count")
            }
            lastDetection = now; lastX = cx; lastY = cy
        } else if (lastDetection > 0 && now - lastDetection > 1000L) {
            appendCsv("candidate_lost,$now,$lastX,$lastY,possible_offscreen")
            lastDetection = 0L
        }
        refreshStatus()
    }

    private fun scheduleTaps() {
        tapLoop = object : Runnable {
            override fun run() {
                if (!running || mode != "E") return
                val path = android.graphics.Path().apply { moveTo(resources.displayMetrics.widthPixels * 0.50f, resources.displayMetrics.heightPixels * 0.56f) }
                val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 1)
                val gesture = android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build()
                val accepted = dispatchGesture(gesture, null, null)
                if (!accepted) {
                    Diagnostics.log(this@FarmerAccessibilityService, "Gesture rejected")
                    pauseAutomation()
                    return
                }
                handler.postDelayed(this, clickIntervalMs)
            }
        }
        handler.post(tapLoop!!)
    }

    private fun refreshStatus() {
        playButton?.text=if(running) "Ⅱ" else "▶"
        modeButton?.text=if(minimized) "⠿ $objective" else objective
        val now=System.currentTimeMillis()
        val rate=if(now>observationStart && running) totalFingers*1000/maxOf(1L,now-observationStart) else 0
        val star=if(nextGarden>0L) "${maxOf(0L,nextGarden-now)/1000}s" else "?"
        status?.text=if(running && recoveryAt>0L) "Waiting for game screen…" else if(running && mode=="O") "Other • $rate strokes/s\n"+ledger.summary(mode,android.os.SystemClock.elapsedRealtime()) else if(running) "$mode • $rate strokes/s • ★$claims\nGarden in $star\n"+ledger.summary(mode,android.os.SystemClock.elapsedRealtime()).substringBefore("\nExpected") else "Paused • $objective"
    }

    private fun appendCsv(line: String) {
        try {
            val f = File(filesDir, "cellfarmer-calibration.csv")
            FileWriter(f, true).use { it.append(line).append('\n') }
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        Diagnostics.log(this, "Service destroyed")
        pauseAutomation()
        panel?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        panel = null
        instance = null
        super.onDestroy()
    }
}
