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
import kotlin.math.abs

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

    data class ScanResult(
        val hud: HudSnapshot,
        val items: List<ShopItem>,
        val framesScanned: Int,
        val swipeRegion: RectFNorm,
        val nextSwipeFraction: Float,
        val reachedEnd: Boolean,
        val debugLog: String
    )

    data class RectFNorm(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    private var currency: AdvisorCurrency = AdvisorCurrency.E
    private var frameCount = 0
    private var previousLines: List<OcrLine> = emptyList()
    private var fixedHudLines: List<OcrLine> = emptyList()
    private var listBounds = RectFNorm(0.10f, 0.22f, 0.90f, 0.80f)
    private val collected = linkedMapOf<String, ShopItem>()
    private var bestBalance: BigDecimal? = null
    private var bestRate: BigDecimal? = null
    private var staleFrames = 0
    private var lastSwipeFraction = 0.36f
    private val debug = StringBuilder()

    fun begin(currency: AdvisorCurrency) {
        this.currency = currency
        frameCount = 0
        previousLines = emptyList()
        fixedHudLines = emptyList()
        listBounds = RectFNorm(0.10f, 0.22f, 0.90f, 0.80f)
        collected.clear()
        bestBalance = null
        bestRate = null
        staleFrames = 0
        lastSwipeFraction = 0.36f
        debug.clear()
        debug.appendLine("== ShopScan ${currency.code} (${currency.label}) ==")
    }

    fun processFrame(
        frame: Bitmap,
        overlayRect: Rect?,
        callback: (ScanResult?) -> Unit
    ) {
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
                    val lines = extractLines(result, copy.width, copy.height)
                    val scanResult = ingestLines(lines)
                    callback(scanResult)
                }
                .addOnFailureListener {
                    debug.appendLine("OCR error on frame $frameCount: ${it.message}")
                    callback(null)
                }
                .addOnCompleteListener { copy.recycle() }
        } catch (e: Exception) {
            copy.recycle()
            debug.appendLine("OCR exception: ${e.javaClass.simpleName}")
            callback(null)
        }
    }

    fun close() {
        try { recognizer.close() } catch (_: Exception) {}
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
                if (ocr.height < 0.008f) continue
                out.add(ocr)
            }
        }
        return out
    }

    private fun ingestLines(lines: List<OcrLine>): ScanResult {
        frameCount++
        // 1. Separate fixed HUD (non-moving top lines) vs moving shop rows on frame 2.
        if (frameCount == 2 && previousLines.isNotEmpty()) {
            val topNow = lines.filter { it.centerY < 0.22f }
            val topPrev = previousLines.filter { it.centerY < 0.22f }
            fixedHudLines = topNow.filter { cur ->
                topPrev.any { prev ->
                    abs(cur.centerY - prev.centerY) < 0.018f &&
                        abs(cur.centerX - prev.centerX) < 0.04f &&
                        (NumberParser.isRateText(cur.text) == NumberParser.isRateText(prev.text))
                }
            }
            val moving = lines.filter { cur ->
                cur.centerY in 0.16f..0.88f && previousLines.any { prev ->
                    val dy = cur.centerY - prev.centerY
                    dy < -0.025f && cur.text.equals(prev.text, ignoreCase = true)
                }
            }
            if (moving.size >= 2) {
                val minL = moving.minOf { it.left }.coerceIn(0.04f, 0.30f)
                val maxR = moving.maxOf { it.right }.coerceIn(0.70f, 0.96f)
                val minT = moving.minOf { it.top }.coerceIn(0.16f, 0.38f)
                val maxB = moving.maxOf { it.bottom }.coerceIn(0.62f, 0.86f)
                if (maxB - minT > 0.22f) {
                    listBounds = RectFNorm(minL, minT, maxR, maxB)
                }
                val deltas = moving.mapNotNull { cur ->
                    previousLines.firstOrNull { it.text.equals(cur.text, ignoreCase = true) }
                        ?.let { it.centerY - cur.centerY }
                }.filter { it in 0.05f..0.75f }
                if (deltas.isNotEmpty()) {
                    val measured = deltas.average().toFloat()
                    // Target ~25% overlap inside the list viewport height.
                    val target = ((listBounds.bottom - listBounds.top) * 0.72f).coerceIn(0.24f, 0.50f)
                    val ratio = (target / measured).coerceIn(0.65f, 1.45f)
                    lastSwipeFraction = (lastSwipeFraction * ratio).coerceIn(0.20f, 0.52f)
                }
            }
            debug.appendLine("HUD lines=${fixedHudLines.size} list=${fmtRect(listBounds)} nextSwipe=${"%.2f".format(lastSwipeFraction)}")
        }

        // 2. Read HUD balance & passive rate (fixed lines if learned, else top 18%).
        val hudCandidates = if (fixedHudLines.isNotEmpty()) fixedHudLines else lines.filter { it.centerY < 0.18f }
        extractHud(hudCandidates)

        // 3. Cluster scrollable body lines into shop rows/cards.
        val bodyLines = lines.filter { line ->
            line.centerY >= (if (fixedHudLines.isNotEmpty()) 0.14f else 0.16f) &&
                line.centerY <= 0.88f &&
                fixedHudLines.none { hud -> abs(hud.centerY - line.centerY) < 0.015f && hud.text == line.text }
        }
        val rows = clusterIntoRows(bodyLines)
        var added = 0
        for (row in rows) {
            val item = parseRow(row) ?: continue
            val existing = collected[item.key]
            if (existing == null) {
                collected[item.key] = item
                added++
                debug.appendLine("  + ${item.name} cost=${AdvisorFormat.number(item.cost)} rate=${AdvisorFormat.number(item.deltaRate)} buff=${item.buffMultiplier ?: item.buffBonusPct ?: "-"}")
            } else if (scoreRichness(item) > scoreRichness(existing)) {
                collected[item.key] = item
            }
        }

        val overlapSame = frameCount > 1 && added == 0 && rows.isNotEmpty()
        staleFrames = if (overlapSame) staleFrames + 1 else 0
        val reachedEnd = staleFrames >= 2 || frameCount >= 14
        previousLines = lines

        debug.appendLine("Frame $frameCount: lines=${lines.size} rows=${rows.size} added=$added total=${collected.size} stale=$staleFrames")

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
            swipeRegion = listBounds,
            nextSwipeFraction = lastSwipeFraction,
            reachedEnd = reachedEnd,
            debugLog = debug.toString()
        )
    }

    private fun extractHud(candidates: List<OcrLine>) {
        // Prefer X band matching currency when both E and I are visible in the top bar.
        val scoped = candidates.filter { line ->
            when (currency) {
                AdvisorCurrency.E -> line.centerX < 0.62f
                AdvisorCurrency.I -> line.centerX > 0.38f
            }
        }.ifEmpty { candidates }

        for (line in scoped) {
            val value = NumberParser.parseNumber(line.text) ?: continue
            if (value.signum() <= 0) continue
            if (NumberParser.isRateText(line.text)) {
                if (bestRate == null || value > bestRate) bestRate = value
            } else {
                if (bestBalance == null || value > bestBalance) bestBalance = value
            }
        }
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
            val threshold = maxOf(0.032f, avgHeight * 1.45f)
            if (gap <= threshold) {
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

    private fun parseRow(row: List<OcrLine>): ShopItem? {
        val rawText = row.joinToString(" | ") { it.text }.trim()
        if (rawText.length < 2) return null

        var deltaRate: BigDecimal? = null
        var cost: BigDecimal? = null
        var buffMultiplier: BigDecimal? = null
        var buffBonusPct: BigDecimal? = null
        var ownedCount: Int? = null
        val nameParts = mutableListOf<String>()

        for (line in row) {
            val t = line.text.trim()
            if (NumberParser.isRateText(t)) {
                val r = NumberParser.parseNumber(t)
                if (r != null && r.signum() > 0 && deltaRate == null) deltaRate = r
                continue
            }
            val mult = NumberParser.parseMultiplier(t)
            if (mult != null && buffMultiplier == null) {
                buffMultiplier = mult
            }
            val pct = NumberParser.parseBonusPercent(t)
            if (pct != null && buffBonusPct == null) {
                buffBonusPct = pct
            }
            val num = NumberParser.parseNumber(t)
            if (num != null && isMostlyNumeric(t)) {
                val isSmallInt = num.stripTrailingZeros().scale() <= 0 &&
                    num >= BigDecimal.ONE && num <= BigDecimal("50000") &&
                    !t.contains("E", ignoreCase = true) && !t.contains("%")
                if (cost == null && !isSmallInt) {
                    cost = num
                } else if (cost == null && line.centerX > 0.55f) {
                    cost = num
                } else if (ownedCount == null && isSmallInt) {
                    ownedCount = num.toInt()
                } else if (cost == null || num > cost) {
                    cost = num
                }
                continue
            }
            // Keep clean descriptive text as the item name.
            val cleaned = t.replace(Regex("""^[•\-+:\s]+|[•\-+:\s]+$"""), "")
            if (cleaned.any { it.isLetter() } && cleaned.length >= 2) {
                nameParts.add(cleaned)
            }
        }

        // Ignore pure headers/tabs without any cost, rate, or buff.
        if (cost == null && deltaRate == null && buffMultiplier == null && buffBonusPct == null) {
            return null
        }

        val name = nameParts.firstOrNull { !it.equals("buy", ignoreCase = true) && !it.equals("max", ignoreCase = true) }
            ?: return null

        val buyable = cost != null && bestBalance != null && bestBalance!! >= cost
        return ShopItem(
            currency = currency,
            name = name.take(40),
            cost = cost,
            deltaRate = deltaRate,
            buffMultiplier = buffMultiplier,
            buffBonusPct = buffBonusPct,
            ownedCount = ownedCount,
            rawText = rawText,
            buyableNow = buyable
        )
    }

    private fun isMostlyNumeric(text: String): Boolean {
        val letters = text.count { it.isLetter() }
        val digits = text.count { it.isDigit() }
        if (digits == 0) return false
        return letters <= 4 || Regex("""^[\d.,\sEe+\-kKmMbBtTqQsSpPoOnNdDvVgGxX×%]+$""").matches(text)
    }

    private fun scoreRichness(item: ShopItem): Int {
        var score = 0
        if (item.cost != null) score += 2
        if (item.deltaRate != null) score += 3
        if (item.buffMultiplier != null || item.buffBonusPct != null) score += 2
        if (item.ownedCount != null) score += 1
        return score
    }

    private fun fmtRect(r: RectFNorm): String =
        "(${"%.2f".format(r.left)},${"%.2f".format(r.top)}..${"%.2f".format(r.right)},${"%.2f".format(r.bottom)})"
}
