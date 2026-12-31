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
    private var advisorLine: TextView? = null
    private var scanButton: Button? = null
    private var overlayX = 12
    private var overlayY = 110

    // Shop Advisor state
    private data class ScanTarget(
        val currency: AdvisorCurrency,
        val kind: ShopItemKind,
        val tabName: String
    )
    private val shopScanner by lazy { ShopScanner() }
    private var shopScanning = false
    private var shopScanBusy = false
    private var shopScanQueue: MutableList<ScanTarget> = mutableListOf()
    private var shopScanCurrent: ScanTarget? = null
    private var shopScanActiveDrawer: ShopItemKind? = null
    private var shopScanHandleY = 0.535f
    private var shopScanAutoNav = false
    private var shopScanResumeFarm = false
    private var shopScanStatus = ""
    private var shopScanGeneration = 0
    private var nextAutoScanAt = 0L
    private var shopScanLastFinishedAt = 0L
    private var calOverlay: View? = null
    private var calDot: View? = null
    private var calStep = 0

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
    private var nanoNextAttempt=0L
    private var priorityWaiting=false
    private var priorityBusy=false
    private var nanoRetried=false
    private var nanoInspected=false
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
            recoveryAt=0L; recoveryReason=""; mode=if(objective=="O") "O" else "E"; switchEnabled=false; initialScreenPending=farming && objective!="O"; gardenEnteredAt=0L; switchTarget=""; switchAt=0L; nextGarden=0L; nextIdeas=0L; goldPending=false; goldFrameAt=0L; goldStreak=0; goldLast=0L; goldHoldUntil=0L; quantumAt=0L; quantumAttempts=0; quantumFrames=0
            priorityWaiting=false; priorityBusy=false; nanoNextAttempt=0L; farm=farming; totalFingers=0; boostRequested=false; missedBoosts=0; farmBusy=false; farmStep=0; farmTime=0; farmDone=0; farmFailed=0; boostUntil=0; nanoPhase=0
            nanoTest = nano && mode=="E"; nanoPending = false
            claiming = collect && mode=="E"
            claimStage = 0; popupFrames = 0; claims = 0; claimRetries=0; lastTrialTick=0
            gamePackage = activeAppPackage()?.takeIf { it == "com.computerlunch.evolution" }
            Diagnostics.log(this, "v12-switch14 start goal=$objective screen=$mode farm=$farm initialCollect=$claiming active=${activeAppPackage()} event=$foregroundPackage")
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
            objective=when(objective) { "E" -> "I"; "I" -> "M"; "M" -> "O"; else -> "E" }; mode=if(objective=="O") "O" else "E"; if(objective=="O") { lastStarAt=0L; starPeriod=162000L }
            refreshStatus()
        }
        row.addView(modeButton,LinearLayout.LayoutParams(dp(34),dp(44)))
        playButton=compactButton("▶") { toggleFarm() }
        row.addView(playButton,LinearLayout.LayoutParams(dp(40),dp(44)))
        scanButton=compactButton("Sc") { if(shopScanning) cancelShopScan("cancelled by user") else startShopScan(manualFromOverlay=true) }
        row.addView(scanButton,LinearLayout.LayoutParams(dp(36),dp(44)))
        row.addView(compactButton("−") { minimizeOverlay() },LinearLayout.LayoutParams(dp(36),dp(44)))
        row.addView(compactButton("×") { cancelShopScan("overlay closed"); pauseAutomation(); panel?.let { windowManager?.removeView(it) }; panel=null; status=null; advisorLine=null; scanButton=null; playButton=null; modeButton=null; minimized=false },LinearLayout.LayoutParams(dp(36),dp(44)))
        root.addView(row)
        status=TextView(this).apply { setTextColor(Color.WHITE); textSize=12f; maxLines=3 }
        root.addView(status,LinearLayout.LayoutParams(dp(236),-2))
        advisorLine=TextView(this).apply { setTextColor(0xFF9BE7A8.toInt()); textSize=11f; maxLines=2; setPadding(0,dp(1),0,0) }
        root.addView(advisorLine,LinearLayout.LayoutParams(dp(236),-2))
        attachPanel(root)
    }
    private fun minimizeOverlay() {
        panel?.let { windowManager?.removeView(it) }; panel=null; minimized=true; status=null; advisorLine=null; scanButton=null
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
        if (shopScanning) cancelShopScan("automation paused")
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
                                                if (bitmap != null) { if (learning) { learnFrame(bitmap);  } else detectCandidate(bitmap) }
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
        for(y in 48..190) for(x in 1..117) {
            if(x>105 && y>80) continue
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
                if((halo>=8 && Integer.bitCount(sectors)>=2 && (!plume || tail>=16)) || (!plume && halo>=3 && tail>=8) || (mode=="O" && !plume && tail>=20))
                    candidates.add(Triple(cx/cols,cy/rows,tail))
            }
        }
        val now=System.currentTimeMillis()
        val best=if(goldStreak>0) candidates.filter {
            val d=kotlin.math.abs(it.first-goldX)+kotlin.math.abs(it.second-goldY)
            val dx=it.first-goldX; val dy=it.second-goldY
            val dot=dx*goldDx+dy*goldDy
            val norm=kotlin.math.sqrt((dx*dx+dy*dy)*(goldDx*goldDx+goldDy*goldDy))
            d in .009f.. .15f && (goldStreak<2 || (norm>0f && dot>norm*.80f && kotlin.math.abs(dx-goldDx)+kotlin.math.abs(dy-goldDy)<.045f))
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
        val required=3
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
                if(tx !in .015f.. .875f || ty !in .22f.. .79f || (tx<.13f && ty>.66f)) { abandon("outside safe target region x=$tx y=$ty"); return }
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
                claiming=mode=="E"; nanoTest=claiming; if(claiming) { gardenEnteredAt=now; nanoInspected=false }
                streak=0; misses=0; trackX=-1f; trackY=-1f; vx=0f; vy=0f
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

    private var recoveryAt=0L
    private var recoveryReason=""
    private fun suspendForRecovery(reason:String) {
        if(recoveryAt==0L) {
            recoveryAt=android.os.SystemClock.elapsedRealtime(); recoveryReason=reason
            lastTrialTick=0; 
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
            if(quantumFrame(bitmap)) return
            observeGold(bitmap)
            return
        }
        if(farm && recoveryAt>0L) {
            if(!selectedScreen(bitmap,mode) || selectedScreen(bitmap,if(mode=="I") "E" else "I")) {
                suspendForRecovery(recoveryReason); return
            }
            starLog("recovery_resumed",-1f,-1f,"reason=$recoveryReason duration_ms=${android.os.SystemClock.elapsedRealtime()-recoveryAt}")
            recoveryAt=0L; recoveryReason=""; streak=0; misses=0; trackX=-1f; trackY=-1f; goldStreak=0
        }
        if(mode=="E" && claiming && !nanoInspected && claimStage==0 && !nanoPending && selectedScreen(bitmap,"E")) {
            nanoInspected=true; nanoOrange(bitmap); starLog("nano_garden_check",.067f,.817f,"active=${nanoActive(bitmap)} ready=${nanoReady(bitmap)}")
        }
        if(nanoVerifyUntil>0L && mode=="E") {
            val now=android.os.SystemClock.elapsedRealtime()
            if(nanoActive(bitmap) && claimStage==0) { starLog("nano_activation_verified",.067f,.817f,"active toggle visible"); nanoVerifyUntil=0L }
            else if(now>=nanoVerifyUntil) { starLog("nano_activation_unverified",.067f,.817f,"toggle not confirmed in existing frames"); nanoVerifyUntil=0L }
        }
        if(farm && claimStage==0 && !nanoPending && quantumFrame(bitmap)) return
        if(farm && initialScreenPending) {
            if(gameIsActive() && !dragging && handleClaimFrame(bitmap)) return
            val garden=selectedScreen(bitmap,"E"); val ideas=selectedScreen(bitmap,"I")
            if(garden==ideas) { if(System.currentTimeMillis()-maxOf(observationStart,claimAt,quantumAt)>5000L) { starLog("initial_screen_unverified",-1f,-1f,"garden=$garden ideas=$ideas"); pauseAutomation() }; return }
            if(!garden) { starLog("garden_required",-1f,-1f,"Open planetary garden before starting"); pauseAutomation(); return }; mode="E"; claiming=true; nanoTest=true
            initialScreenPending=false
            if(garden) { gardenEnteredAt=System.currentTimeMillis(); nanoInspected=false }
            val now=System.currentTimeMillis()
            val predicted=lastStarAt+starPeriod-10000L
            val usable=objective=="I" && lastStarAt>0L && predicted>now && lastStarAt<=now
            if(ideas) nextGarden=if(usable) predicted else now
            if(garden && usable) { nextIdeas=now; nextGarden=predicted }
            starLog("resume_prediction",-1f,-1f,"usable=$usable garden_in_ms=${nextGarden-now}")
            starLog("initial_screen",-1f,-1f,"goal=$objective screen=$mode")
        }
        if(farm && switchFrame(bitmap)) return
        if(farm && maybeTriggerScheduledScan()) return
        if(farm && priorityBusy) return
        if(farm && farmBusy && (priorityWaiting || streak>0 || claimStage!=0 || nanoPending || (System.currentTimeMillis()>=nanoNextAttempt && nanoOrange(bitmap) && !nanoActive(bitmap)))) { priorityWaiting=true; return }
        priorityWaiting=false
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
        if (nanoPending && System.currentTimeMillis()-nanoAt>6500L) { starLog("nano_timeout",trackX,trackY,"activation not verified"); nanoPending=false; nanoPhase=0; nanoNextAttempt=System.currentTimeMillis()+15000L; if(streak>=6) streak=5; return }
        if (nanoPending && handleNano(bitmap)) return
        if(nanoPending && nanoPhase!=2 && System.currentTimeMillis()-nanoAt>=650L) { nanoPending=false; nanoPhase=0; nanoNextAttempt=System.currentTimeMillis()+15000L; if(streak>=6) streak=5 }
        if(farm && nanoTest && !nanoPending && streak==0 && claimStage==0 && !farmBusy && !dragging && System.currentTimeMillis()>=nanoNextAttempt && selectedScreen(bitmap,"E") && nanoOrange(bitmap) && !nanoActive(bitmap)) { nanoPending=true; nanoPhase=1; nanoAt=System.currentTimeMillis(); nanoNextAttempt=nanoAt+15000L; claimTap(bitmap,.067f,.817f,"nanobot_tap"); return }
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
                    if(farmBusy || dragging) { streak=5; priorityWaiting=true; return }
                    if (vy < -.002f && vx > -.003f) {
                        autoCount++
                        starLog("auto_visible",trackX,trackY,"first_ms=$acquiredAt interval_ms=${if(previousSpawn<0) -1 else acquiredAt-previousSpawn}")
                        previousSpawn = acquiredAt
                        if(farm) { val at=observationStart+acquiredAt; val delta=at-lastStarAt; if(lastStarAt>0L && delta in 145000L..180000L) starPeriod=(starPeriod*3+delta)/4; lastStarAt=at }
                        if (claiming) {
                            if (nanoTest && System.currentTimeMillis()>=nanoNextAttempt && nanoOrange(bitmap) && !nanoActive(bitmap)) {
                                nanoPending=true; nanoRetried=false; nanoPhase=1; nanoAt=System.currentTimeMillis(); nanoNextAttempt=nanoAt+15000L
                                claimTap(bitmap,.067f,.817f,"nanobot_tap")
                            } else {
                                if(nanoTest) starLog("nano_skip",.067f,.817f,if(nanoActive(bitmap)) "already active" else "cooldown or uncertain; no reset probe")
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
                    if(!nanoActive(bitmap) && nanoOrange(bitmap) && !nanoActive(bitmap) && !nanoRetried && !farmBusy && !dragging) {
                        nanoRetried=true; nanoAt=System.currentTimeMillis(); starLog("nano_retry",.067f,.817f,"ready ring still visible"); claimTap(bitmap,.067f,.817f,"nanobot_tap"); return
                    }
                    starLog("nano_before_star",.067f,.817f,"active=${nanoActive(bitmap)} ready=${nanoReady(bitmap)} retried=$nanoRetried"); nanoVerifyUntil=0L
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
            val c=b.getPixel(((.083f+i*.0065f)*b.width).toInt(),((.791f+j*.0024f)*b.height).toInt())
            val r=Color.red(c); val g=Color.green(c); val bl=Color.blue(c)
            if(r>225 && g>225 && bl>225) white++
            if(r>200 && g in 95..210 && bl<110) orange++
        }
        return white>=4 && orange>=12
    }

    private fun nanoOrange(b: Bitmap): Boolean {
        var orange=0; var total=0
        for(i in 0..12) for(j in 0..12) {
            val c=b.getPixel(((.045f+i*.0035f)*b.width).toInt(),((.801f+j*.0025f)*b.height).toInt())
            if(Color.red(c)>95 && Color.red(c)>Color.green(c)*1.12 && Color.green(c)>Color.blue(c)*1.12) orange++
            total++
        }
        starLog("nano_icon",.067f,.817f,"orange=$orange samples=$total active=${nanoActive(b)} ready=${nanoReady(b)}")
        return orange>=20
    }

    private fun nanoReady(b: Bitmap): Boolean {
        // Bright orange ring; active toggle always takes precedence.
        var bright=0
        for(i in 0 until 36) {
            val a=i*Math.PI/18
            val x=.067+ .045*kotlin.math.cos(a)
            val y=.817+ .020*kotlin.math.sin(a)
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
            if(nanoOrange(b)) { nanoPhase=3; claimTap(b,.067f,.817f,"nano_activate_after_recharge"); return true }
            return true
        }
        return false
    }

    private fun scheduleFarm() {
        val generation=captureGeneration
        val ideas=listOf(.48f to .40f,.54f to .42f,.43f to .43f,.51f to .45f)
        val entropy=listOf(.62f to .55f,.76f to .58f,.52f to .60f,.42f to .56f)
        val points=when(objective) { "I" -> ideas; "M" -> listOf(ideas[0],entropy[0],ideas[1],entropy[1]); "O" -> listOf(.38f to .48f,.44f to .53f,.33f to .52f,.42f to .44f); else -> entropy }
        val intervals=listOf(24L)
        val fingers=listOf(4).filter { it<=android.accessibilityservice.GestureDescription.getMaxStrokeCount() }
        val half=fingers.size*intervals.size
        tapLoop=object: Runnable {
            override fun run() {
                if(!running || !farm || generation!=captureGeneration) return
                if(!gameIsActive()) { if(mode=="O") { starLog("other_pause",-1f,-1f,"game left; manual restart required"); pauseAutomation(); return }; if(claimStage!=0 || nanoPending || switchTarget.isNotEmpty() || quantumFrames>0) { starLog("recovery_unsafe",-1f,-1f,"interrupted reward or switch"); pauseAutomation(); return }; suspendForRecovery("game not active"); if(running) { farmDue=android.os.SystemClock.uptimeMillis()+100L; handler.postDelayed(this,100L) }; return }
                val now=android.os.SystemClock.uptimeMillis()
                if(farmDue>0L) schedulerDelayMax=maxOf(schedulerDelayMax,now-farmDue)
                val boosted=System.currentTimeMillis()<boostUntil
                val allowed=!goldPending && recoveryAt==0L && frames>0 && !initialScreenPending && switchTarget.isEmpty() && !(switchEnabled && ((mode=="E" && nextIdeas>0L && System.currentTimeMillis()>=nextIdeas && streak==0) || (mode=="I" && nextGarden>0L && System.currentTimeMillis()>=nextGarden))) && System.currentTimeMillis()>=goldHoldUntil && quantumFrames==0 && claimStage==0 && !nanoPending && streak==0 && !(lastStarAt>0L && System.currentTimeMillis() in (lastStarAt+starPeriod-4000L)..(lastStarAt+starPeriod+8000L))
                if(!allowed || dragging || boosted) lastTrialTick=0
                if(!allowed || farmBusy || priorityBusy || priorityWaiting || dragging) { farmDue=android.os.SystemClock.uptimeMillis()+10L; handler.postDelayed(this,10L); return }
                val step=farmStep.coerceAtMost(half*2-1)
                val probe=false
                val isolated=false
                val count=if(probe) 1 else fingers[(step/intervals.size)%fingers.size]
                val interval=if(probe) 700L else if(boosted) 20L else 32L
                val stagger=false
                if(probe) lastTrialTick=0
                val duration=if(stagger) count*3L else 8L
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
                        if(ok) { totalFingers+=actual }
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
        priorityBusy=true
        val generation=captureGeneration
        if (!dispatchGesture(gesture,object: GestureResultCallback() {
            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) { if(generation==captureGeneration) { priorityBusy=false; starLog("gesture_completed",x,y,event) } }
            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) { if(generation==captureGeneration) { priorityBusy=false; starLog("gesture_cancelled",x,y,event); pauseAutomation() } }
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
            if(farmBusy || dragging) { priorityWaiting=true; return true }
            claimStage=1; claimAt=now; claimRetries=0; boostRequested=false; popupFrames=0
            if(farm && lastStarAt==0L) { lastStarAt=now; starLog("star_timing_estimated",-1f,-1f,"existing reward dialog; spawn time unknown") }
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
        if(farmBusy || dragging || priorityBusy) return true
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
                claimStage=0; trackX=-1f; trackY=-1f; streak=0; misses=0; vx=0f; vy=0f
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
        scanButton?.text=if(shopScanning) "■" else "Sc"
        modeButton?.text=if(minimized) "⠿ $objective" else objective
        val now=System.currentTimeMillis()
        val rate=if(now>observationStart && running) totalFingers*1000/maxOf(1L,now-observationStart) else 0
        status?.text=when {
            shopScanning -> shopScanStatus.ifEmpty { "Scanning shop…" }
            running && recoveryAt>0L -> "Waiting for game screen…"
            running && mode=="O" -> "Other • $rate strokes/s"
            running -> "$objective • $rate strokes/s • ★$claims"
            objective=="I" && lastStarAt>0L -> "Paused • I • next Garden in ${maxOf(0L,lastStarAt+starPeriod-10000L-now)/1000}s"
            else -> "Paused • $objective"
        }
        advisorLine?.text=AdvisorStore.overlaySummary(this)
    }

    // ---- Shop Advisor: Zero-app-switching scanner & button calibration ----

    private fun fullScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun maybeTriggerScheduledScan(): Boolean {
        if (!AdvisorPrefs.isAutoScanEnabled(this) || shopScanning || calOverlay != null) return false
        val (sw, sh) = fullScreenSize()
        if (!AdvisorPrefs.hasCalibration(this, sw, sh)) return false
        if (claimStage != 0 || nanoPending || quantumFrames > 0 || streak > 0 || goldPending || switchTarget.isNotEmpty() || dragging || farmBusy || priorityBusy) return false
        if (mode == "O") return false
        val now = System.currentTimeMillis()
        val intervalMs = AdvisorPrefs.getAutoScanIntervalMinutes(this) * 60_000L
        if (nextAutoScanAt == 0L) {
            nextAutoScanAt = now + intervalMs
            return false
        }
        if (now < nextAutoScanAt) return false
        nextAutoScanAt = now + intervalMs
        Diagnostics.log(this, "Scheduled shop scan triggered")
        startShopScan(manualFromOverlay = false, scheduled = true)
        return true
    }

    fun startShopScan(manualFromOverlay: Boolean, scheduled: Boolean = false) {
        if (shopScanning) return
        val (sw, sh) = fullScreenSize()
        val pkg = activeAppPackage()?.takeIf { it == "com.computerlunch.evolution" }
        if (pkg == null) {
            shopScanStatus = "Open Cells first"
            Diagnostics.log(this, "Shop scan aborted: game not active (active=${activeAppPackage()})")
            refreshStatus()
            return
        }
        gamePackage = pkg
        val calibrated = AdvisorPrefs.hasCalibration(this, sw, sh)
        shopScanResumeFarm = scheduled || (manualFromOverlay && running)
        if (running) {
            // Pause active tapping loop without cancelling the scan we are starting.
            heartbeat?.let { handler.removeCallbacks(it) }; heartbeat = null; sessionMono = 0L
            running = false; captureGeneration++; learning = false; farm = false; claiming = false; nanoPending = false
            detectorLoop?.let { handler.removeCallbacks(it) }
            tapLoop?.let { handler.removeCallbacks(it) }
        }
        shopScanGeneration++
        shopScanning = true
        shopScanBusy = false
        shopScanAutoNav = calibrated
        shopScanActiveDrawer = null
        shopScanHandleY = 0.535f
        shopScanQueue = if (calibrated) {
            // Scan Generators first so Research buffs cross-reference exact generator totals!
            mutableListOf(
                ScanTarget(AdvisorCurrency.E, ShopItemKind.GENERATOR, "LIFE"),
                ScanTarget(AdvisorCurrency.I, ShopItemKind.GENERATOR, "CIVILIZATION"),
                ScanTarget(AdvisorCurrency.E, ShopItemKind.RESEARCH, "EVOLUTION"),
                ScanTarget(AdvisorCurrency.I, ShopItemKind.RESEARCH, "TECHNOLOGY")
            )
        } else {
            val cur = if (mode == "I") AdvisorCurrency.I else AdvisorCurrency.E
            mutableListOf(ScanTarget(cur, ShopItemKind.GENERATOR, if (cur == AdvisorCurrency.I) "CIVILIZATION" else "LIFE"))
        }
        shopScanCurrent = null
        AdvisorStore.clearDebugLog(this)
        shopScanStatus = if (calibrated) "Starting 4-tab shop scan…" else "Scanning open shop…"
        Diagnostics.log(this, "Shop scan start calibrated=$calibrated scheduled=$scheduled resumeFarm=$shopScanResumeFarm")
        refreshStatus()
        advanceShopScan(shopScanGeneration)
    }

    fun cancelShopScan(reason: String) {
        if (!shopScanning) return
        shopScanning = false
        shopScanBusy = false
        shopScanGeneration++
        shopScanQueue.clear()
        shopScanCurrent = null
        shopScanActiveDrawer = null
        shopScanStatus = ""
        Diagnostics.log(this, "Shop scan ended: $reason")
        val resume = shopScanResumeFarm
        shopScanResumeFarm = false
        refreshStatus()
        if (resume && reason == "complete" && gameIsActive()) {
            handler.postDelayed({
                if (!running && !shopScanning && gameIsActive()) beginLearning(true, true, true)
            }, 600L)
        }
    }

    private fun advanceShopScan(gen: Int) {
        if (!shopScanning || gen != shopScanGeneration) return
        if (!gameIsActive()) {
            cancelShopScan("game left foreground")
            return
        }
        val next = shopScanQueue.removeFirstOrNull()
        if (next == null) {
            if (shopScanAutoNav && shopScanActiveDrawer != null) {
                closeDrawerByDrag(gen) {
                    shopScanLastFinishedAt = System.currentTimeMillis()
                    nextAutoScanAt = shopScanLastFinishedAt + AdvisorPrefs.getAutoScanIntervalMinutes(this) * 60_000L
                    cancelShopScan("complete")
                }
            } else {
                shopScanLastFinishedAt = System.currentTimeMillis()
                nextAutoScanAt = shopScanLastFinishedAt + AdvisorPrefs.getAutoScanIntervalMinutes(this) * 60_000L
                cancelShopScan("complete")
            }
            return
        }
        shopScanCurrent = next
        if (!shopScanAutoNav) {
            // Zero-calibration mode: inspect which drawer/tab is open first, then scan it.
            detectAndScanOpenTab(gen, next)
            return
        }
        if (shopScanActiveDrawer == next.kind) {
            // Same drawer is already open — just switch sub-tab (LIFE/CIV or EVO/TECH).
            switchSubTabAndStart(gen, next)
            return
        }
        val openDrawerNow = {
            val (sw, sh) = fullScreenSize()
            val btnKey = if (next.kind == ShopItemKind.GENERATOR) AdvisorPrefs.BTN_GENERATOR else AdvisorPrefs.BTN_RESEARCH
            val pt = AdvisorPrefs.getPoint(this, btnKey, sw, sh)
            if (pt == null) {
                cancelShopScan("missing calibration for $btnKey")
            } else {
                shopScanStatus = "Opening ${next.kind.name.lowercase()} drawer…"
                refreshStatus()
                dispatchSingleTap(pt.first * sw, pt.second * sh, 80L) { ok ->
                    if (!shopScanning || gen != shopScanGeneration) return@dispatchSingleTap
                    if (!ok) { cancelShopScan("open tap cancelled"); return@dispatchSingleTap }
                    shopScanActiveDrawer = next.kind
                    handler.postDelayed({ switchSubTabAndStart(gen, next, attempt = 0, retriedOpen = false) }, 950L)
                }
            }
        }
        if (shopScanActiveDrawer != null) {
            closeDrawerByDrag(gen) { handler.postDelayed({ openDrawerNow() }, 550L) }
        } else {
            openDrawerNow()
        }
    }

    private fun detectAndScanOpenTab(gen: Int, fallback: ScanTarget) {
        takeShopBitmap(gen) { bmp ->
            val overlayRect = getOverlayRect()
            shopScanner.inspectFrame(bmp, overlayRect) { info, _ ->
                bmp.recycle()
                shopScanBusy = false
                if (!shopScanning || gen != shopScanGeneration) return@inspectFrame
                val detectedKind = info?.kind ?: fallback.kind
                if (info != null) shopScanHandleY = info.handleY
                val target = ScanTarget(fallback.currency, detectedKind, fallback.tabName)
                shopScanCurrent = target
                shopScanner.begin(target.currency, target.kind)
                shopScanStatus = "Scanning ${target.currency.code}/${target.kind.name.take(3)}…"
                refreshStatus()
                handler.postDelayed({ captureShopFrame(gen) }, 300L)
            }
        }
    }

    private fun switchSubTabAndStart(gen: Int, target: ScanTarget, attempt: Int = 0, retriedOpen: Boolean = false) {
        takeShopBitmap(gen) { bmp ->
            val overlayRect = getOverlayRect()
            shopScanner.inspectFrame(bmp, overlayRect) { info, lines ->
                bmp.recycle()
                shopScanBusy = false
                if (!shopScanning || gen != shopScanGeneration) return@inspectFrame
                val sawDrawer = info != null && (info.kind != null || info.tabPoints.isNotEmpty())
                if (!sawDrawer) {
                    if (attempt < 2) {
                        shopScanStatus = "Waiting for ${target.kind.name.lowercase()} drawer…"
                        refreshStatus()
                        handler.postDelayed({ switchSubTabAndStart(gen, target, attempt + 1, retriedOpen) }, 500L)
                        return@inspectFrame
                    }
                    if (!retriedOpen && shopScanAutoNav) {
                        // Retry tapping the drawer button once before giving up.
                        val (sw, sh) = fullScreenSize()
                        val btnKey = if (target.kind == ShopItemKind.GENERATOR) AdvisorPrefs.BTN_GENERATOR else AdvisorPrefs.BTN_RESEARCH
                        val pt = AdvisorPrefs.getPoint(this, btnKey, sw, sh)
                        if (pt != null) {
                            shopScanStatus = "Retrying ${target.kind.name.lowercase()} open…"
                            refreshStatus()
                            dispatchSingleTap(pt.first * sw, pt.second * sh, 90L) {
                                if (shopScanning && gen == shopScanGeneration) {
                                    handler.postDelayed({ switchSubTabAndStart(gen, target, attempt = 0, retriedOpen = true) }, 950L)
                                }
                            }
                            return@inspectFrame
                        }
                    }
                    // STRICT GATE: never scan or scroll a screen where the drawer isn't visibly open!
                    val sample = lines.take(10).joinToString(" | ") { "(${"%.2f".format(it.centerX)},${"%.2f".format(it.centerY)})${it.text}" }
                    val msg = "ABORT ${target.tabName}: drawer not open (lines=${lines.size}) [$sample]"
                    Diagnostics.log(this, msg)
                    AdvisorStore.saveTabScan(this, target.currency, target.kind, null, emptyList(), msg)
                    shopScanActiveDrawer = null
                    shopScanStatus = "${target.tabName} drawer didn't open"
                    refreshStatus()
                    cancelShopScan("drawer not open")
                    return@inspectFrame
                }
                shopScanHandleY = info!!.handleY
                val (sw, sh) = fullScreenSize()
                val fallbackPt = when (target.tabName) {
                    "LIFE" -> 0.16f to 0.605f
                    "CIVILIZATION" -> 0.45f to 0.605f
                    "EVOLUTION" -> 0.25f to 0.605f
                    else -> 0.75f to 0.605f
                }
                val pt = info.tabPoints[target.tabName] ?: fallbackPt
                shopScanStatus = "Opening ${target.tabName}…"
                refreshStatus()
                dispatchSingleTap(pt.first * sw, pt.second * sh, 70L) { ok ->
                    if (!shopScanning || gen != shopScanGeneration) return@dispatchSingleTap
                    if (!ok) { cancelShopScan("tab tap cancelled"); return@dispatchSingleTap }
                    shopScanner.begin(target.currency, target.kind)
                    val topY = info.listTop.coerceAtLeast(0.62f)
                    val botY = info.listBottom.coerceAtMost(0.90f)
                    handler.postDelayed({
                        scrollToTopBurst(gen, topY, botY, remaining = 3) {
                            handler.postDelayed({ captureShopFrame(gen) }, 650L)
                        }
                    }, 550L)
                }
            }
        }
    }

    private fun scrollToTopBurst(gen: Int, listTop: Float, listBottom: Float, remaining: Int, done: () -> Unit) {
        if (!shopScanning || gen != shopScanGeneration) return
        if (remaining <= 0) { done(); return }
        val (sw, sh) = fullScreenSize()
        val x = sw * 0.42f
        // Slow, non-flinging pull-down strictly inside the list body so it never bounces or closes the drawer.
        val startY = (listTop + 0.06f).coerceIn(0.68f, 0.73f) * sh
        val endY = (listBottom - 0.05f).coerceIn(0.83f, 0.87f) * sh
        val path = android.graphics.Path().apply { moveTo(x, startY); lineTo(x, endY) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 520L))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                handler.postDelayed({ scrollToTopBurst(gen, listTop, listBottom, remaining - 1, done) }, 380L)
            }
            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) { done() }
        }, handler)
        if (!accepted) done()
    }

    private fun getOverlayRect(): android.graphics.Rect? = panel?.let {
        val pos = IntArray(2)
        it.getLocationOnScreen(pos)
        android.graphics.Rect(pos[0], pos[1], pos[0] + it.width, pos[1] + it.height)
    }

    private fun takeShopBitmap(gen: Int, onBitmap: (Bitmap) -> Unit) {
        if (!shopScanning || gen != shopScanGeneration || shopScanBusy) return
        if (!gameIsActive()) { cancelShopScan("game left foreground"); return }
        if (android.os.Build.VERSION.SDK_INT < 30) {
            cancelShopScan("Android 11+ required for screenshots")
            return
        }
        shopScanBusy = true
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hw = result.hardwareBuffer
                        var bmp: Bitmap? = null
                        try {
                            val hwBmp = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                            try { bmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false) } finally { hwBmp?.recycle() }
                        } finally { hw.close() }
                        if (!shopScanning || gen != shopScanGeneration || bmp == null) {
                            bmp?.recycle()
                            shopScanBusy = false
                            return
                        }
                        onBitmap(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        shopScanBusy = false
                        if (!shopScanning || gen != shopScanGeneration) return
                        if (errorCode == 3) {
                            handler.postDelayed({ takeShopBitmap(gen, onBitmap) }, 750L)
                        } else {
                            cancelShopScan("screenshot error=$errorCode")
                        }
                    }
                }
            )
        } catch (e: Exception) {
            shopScanBusy = false
            cancelShopScan("screenshot exception: ${e.javaClass.simpleName}")
        }
    }

    private fun captureShopFrame(gen: Int) {
        val target = shopScanCurrent ?: run { advanceShopScan(gen); return }
        takeShopBitmap(gen) { frame ->
            shopScanner.processFrame(frame, getOverlayRect()) { scan ->
                frame.recycle()
                shopScanBusy = false
                if (!shopScanning || gen != shopScanGeneration) return@processFrame
                if (scan == null) {
                    handler.postDelayed({ captureShopFrame(gen) }, 500L)
                    return@processFrame
                }
                shopScanHandleY = scan.drawer.handleY
                shopScanStatus = "${target.tabName}: f${scan.framesScanned} • ${scan.items.size} items"
                refreshStatus()
                if (scan.reachedEnd) {
                    AdvisorStore.saveTabScan(
                        this@FarmerAccessibilityService,
                        target.currency,
                        target.kind,
                        scan.hud,
                        scan.items,
                        scan.debugLog
                    )
                    Diagnostics.log(this@FarmerAccessibilityService, "ShopScan ${target.tabName} done frames=${scan.framesScanned} items=${scan.items.size}")
                    advanceShopScan(gen)
                } else {
                    performShopSwipe(gen, scan.drawer)
                }
            }
        }
    }

    private fun performShopSwipe(gen: Int, drawer: ShopScanner.DrawerInfo) {
        if (!shopScanning || gen != shopScanGeneration) return
        val (sw, sh) = fullScreenSize()
        val x = sw * 0.42f
        // Slow, controlled drag (no fling!) for ~18% of screen height so items don't overshoot or bounce.
        val startY = (drawer.listBottom - 0.05f).coerceIn(0.80f, 0.87f) * sh
        val dist = 0.17f * sh
        val endY = (startY - dist).coerceAtLeast((drawer.listTop + 0.04f) * sh)
        val path = android.graphics.Path().apply { moveTo(x, startY); lineTo(x, endY) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 650L))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                if (shopScanning && gen == shopScanGeneration) {
                    handler.postDelayed({ captureShopFrame(gen) }, 650L)
                }
            }
            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                if (shopScanning && gen == shopScanGeneration) {
                    cancelShopScan("swipe cancelled")
                }
            }
        }, handler)
        if (!accepted) cancelShopScan("swipe rejected")
    }

    private fun closeDrawerByDrag(gen: Int, onClosed: () -> Unit) {
        val (sw, sh) = fullScreenSize()
        val x = sw * 0.50f
        val startY = shopScanHandleY.coerceIn(0.08f, 0.58f) * sh
        val endY = sh * 0.965f
        shopScanStatus = "Closing drawer…"
        refreshStatus()
        val path = android.graphics.Path().apply { moveTo(x, startY); lineTo(x, endY) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 480L))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                shopScanActiveDrawer = null
                if (shopScanning && gen == shopScanGeneration) {
                    handler.postDelayed({ onClosed() }, 650L)
                }
            }
            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                shopScanActiveDrawer = null
                if (shopScanning && gen == shopScanGeneration) onClosed()
            }
        }, handler)
        if (!accepted) {
            shopScanActiveDrawer = null
            onClosed()
        }
    }

    private fun dispatchSingleTap(px: Float, py: Float, durationMs: Long, done: (Boolean) -> Unit) {
        val path = android.graphics.Path().apply { moveTo(px, py) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) = done(true)
            override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) = done(false)
        }, handler)
        if (!accepted) done(false)
    }

    fun startButtonCalibration() {
        stopButtonCalibration()
        if (running) pauseAutomation()
        if (shopScanning) cancelShopScan("starting calibration")
        calStep = 0
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val (sw, sh) = fullScreenSize()
        val steps = listOf(
            AdvisorPrefs.BTN_GENERATOR to "Generator icon (bottom DNA)",
            AdvisorPrefs.BTN_RESEARCH to "Research icon (bottom Flask)"
        )

        val dotSize = dp(44)
        val dot = TextView(this).apply {
            text = "⊕"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(0xCC237A45.toInt())
        }
        val dotLp = WindowManager.LayoutParams(
            dotSize, dotSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (sw - dotSize) / 2
            y = (sh - dotSize) / 2
        }
        var dX = 0f; var dY = 0f; var sX = 0; var sY = 0
        dot.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dX = event.rawX; dY = event.rawY; sX = dotLp.x; sY = dotLp.y; true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    dotLp.x = (sX + (event.rawX - dX).toInt()).coerceIn(0, max(0, sw - dotSize))
                    dotLp.y = (sY + (event.rawY - dY).toInt()).coerceIn(0, max(0, sh - dotSize))
                    windowManager?.updateViewLayout(dot, dotLp)
                    true
                }
                else -> false
            }
        }

        val label = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            text = "1/${steps.size} Drag ⊕ to ${steps[0].second}"
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(0xEE1A1D24.toInt())
            addView(label)
            val btnRow = LinearLayout(this@FarmerAccessibilityService)
            btnRow.addView(Button(this@FarmerAccessibilityService).apply {
                text = "Save dot"
                setOnClickListener {
                    val cx = (dotLp.x + dotSize / 2f) / sw.toFloat()
                    val cy = (dotLp.y + dotSize / 2f) / sh.toFloat()
                    AdvisorPrefs.savePoint(this@FarmerAccessibilityService, steps[calStep].first, sw, sh, cx, cy)
                    calStep++
                    if (calStep >= steps.size) {
                        Diagnostics.log(this@FarmerAccessibilityService, "Shop buttons calibrated for ${sw}x${sh}")
                        stopButtonCalibration()
                        android.widget.Toast.makeText(this@FarmerAccessibilityService, "Shop buttons saved!", android.widget.Toast.LENGTH_SHORT).show()
                        refreshStatus()
                    } else {
                        label.text = "${calStep + 1}/${steps.size} Drag ⊕ to ${steps[calStep].second}"
                    }
                }
            })
            btnRow.addView(Button(this@FarmerAccessibilityService).apply {
                text = "Cancel"
                setOnClickListener { stopButtonCalibration() }
            })
            addView(btnRow)
        }
        val barLp = WindowManager.LayoutParams(
            -2, -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }

        calDot = dot
        calOverlay = bar
        windowManager?.addView(bar, barLp)
        windowManager?.addView(dot, dotLp)
    }

    private fun stopButtonCalibration() {
        calDot?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        calOverlay?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        calDot = null
        calOverlay = null
    }

    private fun appendCsv(line: String) {
        try {
            val f = File(filesDir, "cellfarmer-calibration.csv")
            FileWriter(f, true).use { it.append(line).append('\n') }
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        Diagnostics.log(this, "Service destroyed")
        cancelShopScan("service destroyed")
        stopButtonCalibration()
        shopScanner.close()
        pauseAutomation()
        panel?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        panel = null
        instance = null
        super.onDestroy()
    }
}
