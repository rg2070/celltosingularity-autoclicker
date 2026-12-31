package com.example.cellfarmercalibration

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.math.BigDecimal

class ShopScanner {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    data class OcrLine(
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val centerX: Float get() = (left + right) / 2f
        val centerY: Float get() = (top + bottom) / 2f
        val height: Float get() = (bottom - top).coerceAtLeast(0.001f)
    }

    data class DrawerInfo(
        val kind: ShopItemKind?,
        val handleY: Float,
        val listTop: Float,
        val listBottom: Float,
        val tabPoints: Map<String, Pair<Float, Float>>
    )

    data class ScanResult(
        val hud: HudSnapshot,
        val items: List<ShopItem>,
        val framesScanned: Int,
        val drawer: DrawerInfo,
        val reachedEnd: Boolean,
        val debugLog: String
    )

    private var currency: AdvisorCurrency = AdvisorCurrency.E
    private var kind: ShopItemKind = ShopItemKind.GENERATOR
    private var frameCount = 0
    private val collected = linkedMapOf<String, ShopItem>()
    private var bestBalance: BigDecimal? = null
    private var bestRate: BigDecimal? = null
    private var staleFrames = 0
    private var emptyFrames = 0
    private var lastDrawer = DrawerInfo(
        kind = null,
        handleY = 0.535f,
        listTop = 0.625f,
        listBottom = 0.905f,
        tabPoints = emptyMap()
    )
    private val debug = StringBuilder()

    private val ownedPrefixRegex = Regex("""^[xX]\s*(\d{1,6})$""")
    private val buyQtySuffixRegex = Regex("""^(\d{1,5})\s*[xX]$""")
    private val researchEffectRegex = Regex("""^(.+?)\s+[x×]\s*(\d+(?:[.,]\d+)?)\s*(?:more\s+efficient|faster|boost|efficiency)?""", RegexOption.IGNORE_CASE)

    fun begin(currency: AdvisorCurrency, kind: ShopItemKind) {
        this.currency = currency
        this.kind = kind
        frameCount = 0
        collected.clear()
        bestBalance = null
        bestRate = null
        staleFrames = 0
        emptyFrames = 0
        debug.clear()
        debug.appendLine("== Scan ${currency.code}/${kind.name} ==")
    }

    fun inspectFrame(
        frame: Bitmap,
        overlayRect: Rect?,
        callback: (DrawerInfo?, List<OcrLine>) -> Unit
    ) {
        runOcr(frame, overlayRect) { lines ->
            if (lines == null) {
                callback(null, emptyList())
            } else {
                val info = detectDrawer(lines)
                callback(info, lines)
            }
        }
    }

    fun processFrame(
        frame: Bitmap,
        overlayRect: Rect?,
        callback: (ScanResult?) -> Unit
    ) {
        runOcr(frame, overlayRect) { lines ->
            if (lines == null) {
                callback(null)
                return@runOcr
            }
            callback(ingestLines(lines))
        }
    }

    fun close() {
        try { recognizer.close() } catch (_: Exception) {}
    }

    private fun runOcr(frame: Bitmap, overlayRect: Rect?, callback: (List<OcrLine>?) -> Unit) {
        val copy = frame.copy(Bitmap.Config.ARGB_8888, true) ?: run {
            callback(null)
            return
        }
        if (overlayRect != null) {
            Canvas(copy).drawRect(overlayRect, Paint().apply { color = Color.BLACK })
        }
        try {
            recognizer.process(InputImage.fromBitmap(copy, 0))
                .addOnSuccessListener { result ->
                    callback(extractLines(result, copy.width, copy.height))
                }
                .addOnFailureListener {
                    debug.appendLine("OCR error: ${it.message}")
                    callback(null)
                }
                .addOnCompleteListener { copy.recycle() }
        } catch (e: Exception) {
            copy.recycle()
            debug.appendLine("OCR exception: ${e.javaClass.simpleName}")
            callback(null)
        }
    }

    private fun extractLines(result: Text, width: Int, height: Int): List<OcrLine> {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val out = mutableListOf<OcrLine>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val text = line.text.trim()
                if (text.isEmpty()) continue
                val ocr = OcrLine(
                    text = text,
                    left = box.left / w,
                    top = box.top / h,
                    right = box.right / w,
                    bottom = box.bottom / h
                )
                if (ocr.height < 0.007f) continue
                out.add(ocr)
            }
        }
        return out
    }

    private fun detectDrawer(lines: List<OcrLine>): DrawerInfo {
        var detectedKind: ShopItemKind? = null
        var headerTop: Float? = null
        var tabBottom: Float? = null
        val tabs = mutableMapOf<String, Pair<Float, Float>>()

        for (line in lines) {
            val u = line.text.uppercase()
            if (line.centerY in 0.05f..0.70f) {
                if (u.contains("RESEARCH")) {
                    detectedKind = ShopItemKind.RESEARCH
                    headerTop = line.top
                } else if (u.contains("GENERATOR")) {
                    detectedKind = ShopItemKind.GENERATOR
                    headerTop = line.top
                }
            }
            if (line.centerY in 0.08f..0.75f) {
                when {
                    u.contains("EVOLUTION") -> {
                        tabs["EVOLUTION"] = line.centerX to line.centerY
                        tabBottom = maxOf(tabBottom ?: 0f, line.bottom)
                    }
                    u.contains("TECHNOLOGY") -> {
                        tabs["TECHNOLOGY"] = line.centerX to line.centerY
                        tabBottom = maxOf(tabBottom ?: 0f, line.bottom)
                    }
                    u.startsWith("LIFE") || u.contains("LIFE ") || u == "LIFE" -> {
                        tabs["LIFE"] = line.centerX to line.centerY
                        tabBottom = maxOf(tabBottom ?: 0f, line.bottom)
                    }
                    u.contains("CIVILIZATION") -> {
                        tabs["CIVILIZATION"] = line.centerX to line.centerY
                        tabBottom = maxOf(tabBottom ?: 0f, line.bottom)
                    }
                }
            }
        }
        val handleY = (headerTop?.minus(0.026f) ?: lastDrawer.handleY).coerceIn(0.06f, 0.58f)
        val rawListTop = tabBottom?.plus(0.012f) ?: (handleY + 0.095f)
        // Only allow a very high listTop if we actually saw the drawer header near the top (full-screen mode).
        val listTop = if (headerTop != null && headerTop < 0.40f) {
            rawListTop.coerceIn(0.16f, 0.65f)
        } else {
            rawListTop.coerceIn(0.60f, 0.70f)
        }
        val info = DrawerInfo(
            kind = detectedKind ?: lastDrawer.kind,
            handleY = handleY,
            listTop = listTop,
            listBottom = 0.905f,
            tabPoints = tabs
        )
        if (detectedKind != null || tabs.isNotEmpty()) lastDrawer = info
        return info
    }

    private fun ingestLines(lines: List<OcrLine>): ScanResult {
        frameCount++
        val drawer = detectDrawer(lines)
        extractHud(lines)

        if (frameCount == 1) {
            debug.appendLine("Drawer detected: kind=${drawer.kind} handleY=${"%.2f".format(drawer.handleY)} list=${"%.2f".format(drawer.listTop)}..${"%.2f".format(drawer.listBottom)} tabs=${drawer.tabPoints.keys}")
            debug.appendLine("Raw lines (${lines.size}):")
            for (l in lines.take(25)) {
                debug.appendLine("  (${"%.2f".format(l.centerX)},${"%.2f".format(l.centerY)}) ${l.text}")
            }
        }

        val bodyLines = lines.filter { line ->
            line.centerY in drawer.listTop..drawer.listBottom &&
                !isHeaderNoise(line.text)
        }
        val rows = clusterIntoRows(bodyLines)
        var added = 0
        for (row in rows) {
            val item = if (kind == ShopItemKind.RESEARCH) parseResearchRow(row) else parseGeneratorRow(row)
            if (item == null) continue
            val existing = collected[item.key]
            if (existing == null) {
                collected[item.key] = item
                added++
                debug.appendLine("  + [${kind.name.first()}] ${item.name} cost=${AdvisorFormat.number(item.cost)} Δ=${AdvisorFormat.number(item.deltaRate)} tot=${AdvisorFormat.number(item.currentTotalRate)} qty=${item.buyQty ?: "-"} mult=${item.buffMultiplier ?: "-"}")
            } else if (scoreRichness(item) > scoreRichness(existing)) {
                collected[item.key] = item
            }
        }

        emptyFrames = if (rows.isEmpty() && collected.isEmpty()) emptyFrames + 1 else 0
        staleFrames = if (frameCount > 1 && added == 0) staleFrames + 1 else 0
        val reachedEnd = emptyFrames >= 2 || staleFrames >= 2 || frameCount >= 12
        debug.appendLine("Frame $frameCount: list=${"%.2f".format(drawer.listTop)}..${"%.2f".format(drawer.listBottom)} rows=${rows.size} added=$added total=${collected.size} empty=$emptyFrames stale=$staleFrames end=$reachedEnd")

        val hud = HudSnapshot(
            currency = currency,
            balance = bestBalance,
            ratePerSec = bestRate,
            timestampMs = System.currentTimeMillis()
        )
        return ScanResult(
            hud = hud,
            items = collected.values.toList(),
            framesScanned = frameCount,
            drawer = drawer,
            reachedEnd = reachedEnd,
            debugLog = debug.toString()
        )
    }

    private fun extractHud(lines: List<OcrLine>) {
        // From actual screenshots:
        // Entropy: x in 0.25..0.54; Ideas: x in 0.55..0.84
        // Balance row: y in 0.072..0.104 (no /s); Rate row: y in 0.100..0.132 (/s)
        val xRange = if (currency == AdvisorCurrency.E) 0.24f..0.55f else 0.54f..0.86f
        for (line in lines) {
            if (line.centerX !in xRange) continue
            if (line.centerY !in 0.068f..0.132f) continue
            val value = NumberParser.parseNumber(line.text) ?: continue
            if (value.signum() <= 0) continue
            if (NumberParser.isRateText(line.text)) {
                bestRate = value
            } else if (line.centerY < 0.105f) {
                bestBalance = value
            }
        }
    }

    private fun isHeaderNoise(text: String): Boolean {
        val u = text.uppercase().trim()
        return u == "RESEARCH" || u == "GENERATOR" || u == "EVOLUTION" ||
            u == "TECHNOLOGY" || u == "CIVILIZATION" || u == "BUY MAX" ||
            u == "BUY 1" || u == "BUY 10" || u == "BUY 100" || u == "SMART" ||
            u.startsWith("LIFE") && u.length <= 8
    }

    private fun clusterIntoRows(lines: List<OcrLine>): List<List<OcrLine>> {
        if (lines.isEmpty()) return emptyList()
        val sorted = lines.sortedWith(compareBy({ it.centerY }, { it.left }))
        val rows = mutableListOf<MutableList<OcrLine>>()
        var current = mutableListOf(sorted.first())
        var clusterBottom = sorted.first().bottom
        var avgHeight = sorted.first().height

        for (i in 1 until sorted.size) {
            val line = sorted[i]
            val gap = line.top - clusterBottom
            val threshold = maxOf(0.022f, avgHeight * 1.15f)
            if (gap <= threshold && (line.bottom - current.first().top) <= 0.115f) {
                current.add(line)
                clusterBottom = maxOf(clusterBottom, line.bottom)
                avgHeight = (avgHeight + line.height) / 2f
            } else {
                rows.add(current)
                current = mutableListOf(line)
                clusterBottom = line.bottom
                avgHeight = line.height
            }
        }
        rows.add(current)
        return rows.filter { it.isNotEmpty() }
    }

    private fun parseGeneratorRow(row: List<OcrLine>): ShopItem? {
        var name: String? = null
        var ownedCount: Int? = null
        var currentTotalRate: BigDecimal? = null
        var deltaRate: BigDecimal? = null
        var cost: BigDecimal? = null
        var buyQty: Int? = null

        val rawText = row.joinToString(" | ") { it.text }.trim()

        for (line in row) {
            val t = line.text.trim()
            val isRight = line.centerX >= 0.62f

            // Owned badge on left icon: "X1769"
            ownedPrefixRegex.matchEntire(t)?.let {
                if (!isRight) {
                    ownedCount = it.groupValues[1].toIntOrNull()
                    return@let
                }
            }
            // Buy quantity badge on right button: "3X", "8X", "17X"
            buyQtySuffixRegex.matchEntire(t)?.let {
                if (isRight) {
                    buyQty = it.groupValues[1].toIntOrNull()
                    return@let
                }
            }
            // Rates: right side is EXACT +Δrate, left side is current total production
            if (NumberParser.isRateText(t)) {
                val r = NumberParser.parseNumber(t)
                if (r != null && r.signum() > 0) {
                    if (isRight) deltaRate = r else currentTotalRate = r
                }
                continue
            }
            // Right button cost (e.g. "1.04 E242")
            if (isRight) {
                val c = NumberParser.parseNumber(t)
                if (c != null && c.signum() > 0 && (cost == null || c > cost)) {
                    cost = c
                }
                continue
            }
            // Left side title
            val cleaned = t.replace(Regex("""^[•\-+:\s]+|[•\-+:\s]+$"""), "")
            if (name == null && cleaned.any { it.isLetter() } && !ownedPrefixRegex.matches(cleaned)) {
                name = cleaned.take(40)
            }
        }

        if (name == null || (cost == null && deltaRate == null && currentTotalRate == null)) return null
        val buyable = cost != null && bestBalance != null && bestBalance!! >= cost
        return ShopItem(
            currency = currency,
            kind = ShopItemKind.GENERATOR,
            name = name,
            cost = cost,
            deltaRate = deltaRate,
            currentTotalRate = currentTotalRate,
            buyQty = buyQty,
            targetGeneratorName = null,
            buffMultiplier = null,
            buffBonusPct = null,
            ownedCount = ownedCount,
            rawText = rawText,
            buyableNow = buyable
        )
    }

    private fun parseResearchRow(row: List<OcrLine>): ShopItem? {
        var name: String? = null
        var targetGen: String? = null
        var buffMult: BigDecimal? = null
        var buffPct: BigDecimal? = null
        var cost: BigDecimal? = null

        val rawText = row.joinToString(" | ") { it.text }.trim()

        for (line in row) {
            val t = line.text.trim()
            val isRight = line.centerX >= 0.66f
            if (isRight) {
                if (t.equals("UNLOCK", ignoreCase = true) || t.equals("BUY", ignoreCase = true)) continue
                val c = NumberParser.parseNumber(t)
                if (c != null && c.signum() > 0 && (cost == null || c > cost)) cost = c
                continue
            }
            val effect = researchEffectRegex.find(t)
            if (effect != null && (t.contains("efficient", ignoreCase = true) || t.contains("faster", ignoreCase = true) || t.contains("x", ignoreCase = true) || t.contains("×"))) {
                val candTarget = effect.groupValues[1].trim()
                val candMult = effect.groupValues[2].replace(',', '.').toBigDecimalOrNull()
                if (candTarget.length >= 3 && candMult != null && candMult > BigDecimal.ONE) {
                    targetGen = candTarget
                    buffMult = candMult
                    continue
                }
            }
            val pct = NumberParser.parseBonusPercent(t)
            if (pct != null) {
                buffPct = pct
                continue
            }
            val cleaned = t.replace(Regex("""^[•\-+:\s]+|[•\-+:\s]+$"""), "")
            if (name == null && cleaned.any { it.isLetter() } && cleaned.length >= 2) {
                name = cleaned.take(40)
            }
        }

        if (name == null || cost == null) return null
        val buyable = bestBalance != null && bestBalance!! >= cost
        return ShopItem(
            currency = currency,
            kind = ShopItemKind.RESEARCH,
            name = name,
            cost = cost,
            deltaRate = null,
            currentTotalRate = null,
            buyQty = null,
            targetGeneratorName = targetGen,
            buffMultiplier = buffMult,
            buffBonusPct = buffPct,
            ownedCount = null,
            rawText = rawText,
            buyableNow = buyable
        )
    }

    private fun scoreRichness(item: ShopItem): Int {
        var score = 0
        if (item.cost != null) score += 2
        if (item.deltaRate != null) score += 3
        if (item.currentTotalRate != null) score += 2
        if (item.buffMultiplier != null || item.buffBonusPct != null) score += 2
        if (item.buyQty != null) score += 1
        return score
    }
}
