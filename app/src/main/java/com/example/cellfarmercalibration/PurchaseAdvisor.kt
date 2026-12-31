package com.example.cellfarmercalibration

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

enum class AdvisorCurrency(val code: String, val label: String) {
    E("E", "Entropy"),
    I("I", "Ideas")
}

data class HudSnapshot(
    val currency: AdvisorCurrency,
    val balance: BigDecimal?,
    val ratePerSec: BigDecimal?,
    val timestampMs: Long
)

data class ShopItem(
    val currency: AdvisorCurrency,
    val name: String,
    val cost: BigDecimal?,
    val deltaRate: BigDecimal?,
    val buffMultiplier: BigDecimal?,
    val buffBonusPct: BigDecimal?,
    val ownedCount: Int?,
    val rawText: String,
    val buyableNow: Boolean
) {
    val key: String
        get() = name.lowercase().replace(Regex("[^a-z0-9]+"), "").ifEmpty {
            rawText.lowercase().replace(Regex("[^a-z0-9]+"), "").take(24)
        }
}

data class RankedPurchase(
    val item: ShopItem,
    val effectiveDeltaRate: BigDecimal?,
    val saveSeconds: BigDecimal?,
    val paybackSeconds: BigDecimal?,
    val totalSeconds: BigDecimal?,
    val note: String
)

object NumberParser {
    private val suffixes = mapOf(
        "k" to 3,
        "m" to 6,
        "b" to 9,
        "t" to 12,
        "qa" to 15,
        "q" to 15,
        "qi" to 18,
        "sx" to 21,
        "sp" to 24,
        "oc" to 27,
        "no" to 30,
        "dc" to 33,
        "udc" to 36,
        "ddc" to 39,
        "tdc" to 42,
        "qadc" to 45,
        "qidc" to 48,
        "sxdc" to 51,
        "spdc" to 54,
        "ocdc" to 57,
        "nodc" to 60,
        "vg" to 63
    )

    private val sciRegex = Regex("""(?<![\d.])(\d{1,4}(?:[.,]\d{1,6})?)\s*[Ee]\s*([+-]?\d{1,5})(?!\d)""")
    private val suffixRegex = Regex("""(?<![\d.])(\d{1,4}(?:[.,]\d{1,4})?)\s*(qadc|qidc|sxdc|spdc|ocdc|nodc|udc|ddc|tdc|qa|qi|sx|sp|oc|no|dc|vg|[kmbtq])(?![a-zA-Z])""", RegexOption.IGNORE_CASE)
    private val plainRegex = Regex("""(?<![\d.])(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d+))?(?![\d.])""")
    private val rateRegex = Regex("""/\s*(?:s|sec)\b""", RegexOption.IGNORE_CASE)
    private val multRegex = Regex("""(?:[x×]\s*(\d+(?:[.,]\d+)?)|(\d+(?:[.,]\d+)?)\s*[x×])""", RegexOption.IGNORE_CASE)
    private val pctRegex = Regex("""\+?\s*(\d+(?:[.,]\d+)?)\s*%""")

    fun isRateText(text: String): Boolean = rateRegex.containsMatchIn(text)

    fun parseNumber(text: String): BigDecimal? {
        val sci = sciRegex.find(text)
        if (sci != null) {
            val mantissa = sci.groupValues[1].replace(',', '.').toBigDecimalOrNull()
            val exp = sci.groupValues[2].toIntOrNull()
            if (mantissa != null && exp != null && exp in -1000..10000) {
                return try { mantissa.scaleByPowerOfTen(exp) } catch (_: Exception) { null }
            }
        }
        val suf = suffixRegex.find(text)
        if (suf != null) {
            val mantissa = suf.groupValues[1].replace(',', '.').toBigDecimalOrNull()
            val exp = suffixes[suf.groupValues[2].lowercase()]
            if (mantissa != null && exp != null) {
                return try { mantissa.scaleByPowerOfTen(exp) } catch (_: Exception) { null }
            }
        }
        val plain = plainRegex.find(text)
        if (plain != null) {
            val cleaned = plain.value.replace(",", "")
            return cleaned.toBigDecimalOrNull()
        }
        return null
    }

    fun parseMultiplier(text: String): BigDecimal? {
        val match = multRegex.find(text) ?: return null
        val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }.replace(',', '.')
        val value = raw.toBigDecimalOrNull() ?: return null
        return value.takeIf { it > BigDecimal.ONE && it <= BigDecimal("1000000") }
    }

    fun parseBonusPercent(text: String): BigDecimal? {
        val match = pctRegex.find(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toBigDecimalOrNull() ?: return null
        return value.takeIf { it > BigDecimal.ZERO && it <= BigDecimal("10000000") }
    }
}

object PurchaseRanker {
    private val mc = MathContext.DECIMAL128
    private val maxSeconds = BigDecimal("86400000") // 1000 days cap

    fun rank(
        items: List<ShopItem>,
        hud: HudSnapshot?
    ): List<RankedPurchase> {
        val balance = hud?.balance
        val totalRate = hud?.ratePerSec
        val byKey = items.associateBy { it.key }

        val ranked = items.map { item ->
            val effectiveDelta = inferDeltaRate(item, totalRate, byKey)
            val cost = item.cost
            val saveSeconds = when {
                cost == null -> null
                item.buyableNow -> BigDecimal.ZERO
                balance != null && balance >= cost -> BigDecimal.ZERO
                balance != null && totalRate != null && totalRate.signum() > 0 ->
                    cost.subtract(balance, mc).max(BigDecimal.ZERO).divide(totalRate, mc).min(maxSeconds)
                else -> null
            }
            val paybackSeconds = when {
                cost == null || effectiveDelta == null || effectiveDelta.signum() <= 0 -> null
                else -> cost.divide(effectiveDelta, mc).min(maxSeconds)
            }
            val totalSeconds = when {
                saveSeconds != null && paybackSeconds != null -> saveSeconds.add(paybackSeconds, mc)
                else -> null
            }
            val note = when {
                totalSeconds != null && saveSeconds?.signum() == 0 -> "Best immediate ROI"
                totalSeconds != null -> "Includes save + payback"
                item.buffMultiplier != null -> "x${item.buffMultiplier.stripTrailingZeros().toPlainString()} buff (target rate unknown)"
                item.buffBonusPct != null -> "+${item.buffBonusPct.stripTrailingZeros().toPlainString()}% buff (target rate unknown)"
                item.cost == null -> "Cost unreadable"
                else -> "Rate unreadable"
            }
            RankedPurchase(item, effectiveDelta, saveSeconds, paybackSeconds, totalSeconds, note)
        }

        return ranked.sortedWith { a, b ->
            when {
                a.totalSeconds != null && b.totalSeconds != null -> a.totalSeconds.compareTo(b.totalSeconds)
                a.totalSeconds != null -> -1
                b.totalSeconds != null -> 1
                a.item.buyableNow && !b.item.buyableNow -> -1
                !a.item.buyableNow && b.item.buyableNow -> 1
                a.item.cost != null && b.item.cost != null -> a.item.cost.compareTo(b.item.cost)
                a.item.cost != null -> -1
                b.item.cost != null -> 1
                else -> a.item.name.compareTo(b.item.name, ignoreCase = true)
            }
        }
    }

    private fun inferDeltaRate(
        item: ShopItem,
        totalRate: BigDecimal?,
        itemsByKey: Map<String, ShopItem>
    ): BigDecimal? {
        if (item.deltaRate != null && item.deltaRate.signum() > 0) return item.deltaRate
        val mult = item.buffMultiplier ?: item.buffBonusPct?.let {
            BigDecimal.ONE.add(it.divide(BigDecimal("100"), mc), mc)
        } ?: return null
        if (mult <= BigDecimal.ONE) return null

        val lower = item.rawText.lowercase()
        val isGlobal = lower.contains("all ") || lower.contains("total") || lower.contains("every ")
        if (isGlobal && totalRate != null && totalRate.signum() > 0) {
            return totalRate.multiply(mult.subtract(BigDecimal.ONE, mc), mc)
        }
        // Only apply a multiplier to a specific target item if its name matches another parsed row.
        val target = itemsByKey.values.firstOrNull { candidate ->
            candidate.key != item.key &&
                candidate.deltaRate != null &&
                candidate.name.length >= 4 &&
                lower.contains(candidate.name.lowercase())
        }
        if (target?.deltaRate != null) {
            val count = BigDecimal.valueOf((target.ownedCount ?: 1).coerceAtLeast(1).toLong())
            return target.deltaRate.multiply(count, mc).multiply(mult.subtract(BigDecimal.ONE, mc), mc)
        }
        return null
    }
}

object AdvisorFormat {
    fun number(value: BigDecimal?): String {
        if (value == null) return "?"
        val abs = value.abs()
        return if (abs >= BigDecimal("1000000") || (abs.signum() > 0 && abs < BigDecimal("0.01"))) {
            value.round(MathContext(3, RoundingMode.HALF_UP)).toString()
        } else {
            value.setScale(if (abs >= BigDecimal("100")) 0 else 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        }
    }

    fun duration(seconds: BigDecimal?): String {
        if (seconds == null) return "?"
        if (seconds.signum() <= 0) return "0s"
        val s = seconds.toLong().coerceAtLeast(0L)
        if (s > 99L * 86400L) return ">99d"
        val d = s / 86400L
        val h = (s % 86400L) / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return when {
            d > 0 -> "${d}d ${h}h"
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${sec}s"
            else -> "${sec}s"
        }
    }
}

object AdvisorPrefs {
    private const val PREF = "cell_farmer_advisor"
    private const val KEY_AUTO_ENABLED = "auto_scan_enabled"
    private const val KEY_AUTO_INTERVAL_MIN = "auto_scan_interval_min"
    const val BTN_E_SHOP = "e_shop"
    const val BTN_I_SHOP = "i_shop"
    const val BTN_CLOSE = "close_shop"

    private fun prefs(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isAutoScanEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_ENABLED, false)
    fun setAutoScanEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply()
    }

    fun getAutoScanIntervalMinutes(context: Context): Int = prefs(context).getInt(KEY_AUTO_INTERVAL_MIN, 20).coerceIn(5, 180)
    fun setAutoScanIntervalMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_AUTO_INTERVAL_MIN, minutes.coerceIn(5, 180)).apply()
    }

    private fun resKey(button: String, width: Int, height: Int) = "btn_${button}_${width}x${height}"

    fun savePoint(context: Context, button: String, width: Int, height: Int, xNorm: Float, yNorm: Float) {
        prefs(context).edit()
            .putFloat("${resKey(button, width, height)}_x", xNorm.coerceIn(0f, 1f))
            .putFloat("${resKey(button, width, height)}_y", yNorm.coerceIn(0f, 1f))
            .apply()
    }

    fun getPoint(context: Context, button: String, width: Int, height: Int): Pair<Float, Float>? {
        val p = prefs(context)
        val kx = "${resKey(button, width, height)}_x"
        val ky = "${resKey(button, width, height)}_y"
        if (!p.contains(kx) || !p.contains(ky)) return null
        return p.getFloat(kx, -1f) to p.getFloat(ky, -1f)
    }

    fun hasCalibration(context: Context, width: Int, height: Int): Boolean =
        getPoint(context, BTN_E_SHOP, width, height) != null &&
            getPoint(context, BTN_I_SHOP, width, height) != null &&
            getPoint(context, BTN_CLOSE, width, height) != null

    fun clearCalibration(context: Context, width: Int, height: Int) {
        val editor = prefs(context).edit()
        for (btn in listOf(BTN_E_SHOP, BTN_I_SHOP, BTN_CLOSE)) {
            editor.remove("${resKey(btn, width, height)}_x").remove("${resKey(btn, width, height)}_y")
        }
        editor.apply()
    }
}

object AdvisorStore {
    private const val FILE_NAME = "shop-advisor.json"
    @Volatile private var cachedOverlaySummary: String? = null

    data class Snapshot(
        val updatedAtMs: Long,
        val hudE: HudSnapshot?,
        val hudI: HudSnapshot?,
        val itemsE: List<ShopItem>,
        val itemsI: List<ShopItem>,
        val rankedE: List<RankedPurchase>,
        val rankedI: List<RankedPurchase>,
        val debugLog: String
    )

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun saveCurrencyScan(
        context: Context,
        currency: AdvisorCurrency,
        hud: HudSnapshot?,
        items: List<ShopItem>,
        debugLog: String
    ) {
        val existing = loadRaw(context)
        val now = System.currentTimeMillis()
        existing.put("updatedAtMs", now)
        val cKey = currency.code
        if (hud != null) {
            existing.put("hud_$cKey", JSONObject().apply {
                put("balance", hud.balance?.toPlainString() ?: JSONObject.NULL)
                put("ratePerSec", hud.ratePerSec?.toPlainString() ?: JSONObject.NULL)
                put("timestampMs", hud.timestampMs)
            })
        }
        val arr = JSONArray()
        for (item in items) {
            arr.put(JSONObject().apply {
                put("name", item.name)
                put("cost", item.cost?.toPlainString() ?: JSONObject.NULL)
                put("deltaRate", item.deltaRate?.toPlainString() ?: JSONObject.NULL)
                put("buffMultiplier", item.buffMultiplier?.toPlainString() ?: JSONObject.NULL)
                put("buffBonusPct", item.buffBonusPct?.toPlainString() ?: JSONObject.NULL)
                put("ownedCount", item.ownedCount ?: JSONObject.NULL)
                put("rawText", item.rawText)
                put("buyableNow", item.buyableNow)
            })
        }
        existing.put("items_$cKey", arr)
        existing.put("debugLog", debugLog.takeLast(12000))
        try {
            file(context).writeText(existing.toString())
        } catch (_: Exception) {}
        cachedOverlaySummary = null
    }

    @Synchronized
    fun load(context: Context): Snapshot {
        val json = loadRaw(context)
        val updated = json.optLong("updatedAtMs", 0L)
        val hudE = parseHud(json.optJSONObject("hud_E"), AdvisorCurrency.E)
        val hudI = parseHud(json.optJSONObject("hud_I"), AdvisorCurrency.I)
        val itemsE = parseItems(json.optJSONArray("items_E"), AdvisorCurrency.E)
        val itemsI = parseItems(json.optJSONArray("items_I"), AdvisorCurrency.I)
        return Snapshot(
            updatedAtMs = updated,
            hudE = hudE,
            hudI = hudI,
            itemsE = itemsE,
            itemsI = itemsI,
            rankedE = PurchaseRanker.rank(itemsE, hudE),
            rankedI = PurchaseRanker.rank(itemsI, hudI),
            debugLog = json.optString("debugLog", "")
        )
    }

    fun overlaySummary(context: Context): String {
        cachedOverlaySummary?.let { return it }
        val snap = load(context)
        fun topLabel(code: String, list: List<RankedPurchase>): String {
            val top = list.firstOrNull() ?: return "$code: ?"
            val shortName = top.item.name.take(14).trim()
            val eta = when {
                top.item.buyableNow || top.saveSeconds?.signum() == 0 -> "now"
                top.saveSeconds != null -> AdvisorFormat.duration(top.saveSeconds)
                else -> "?"
            }
            return "$code: $shortName ($eta)"
        }
        val summary = if (snap.itemsE.isEmpty() && snap.itemsI.isEmpty()) "Shop: not scanned"
        else "${topLabel("E", snap.rankedE)} • ${topLabel("I", snap.rankedI)}"
        cachedOverlaySummary = summary
        return summary
    }

    private fun loadRaw(context: Context): JSONObject {
        return try {
            val f = file(context)
            if (f.exists()) JSONObject(f.readText()) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun parseHud(obj: JSONObject?, currency: AdvisorCurrency): HudSnapshot? {
        if (obj == null) return null
        val balance = obj.optString("balance", "").takeIf { it.isNotEmpty() && it != "null" }?.toBigDecimalOrNull()
        val rate = obj.optString("ratePerSec", "").takeIf { it.isNotEmpty() && it != "null" }?.toBigDecimalOrNull()
        return HudSnapshot(currency, balance, rate, obj.optLong("timestampMs", 0L))
    }

    private fun parseItems(arr: JSONArray?, currency: AdvisorCurrency): List<ShopItem> {
        if (arr == null) return emptyList()
        val out = mutableListOf<ShopItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                ShopItem(
                    currency = currency,
                    name = o.optString("name", "Item"),
                    cost = o.optString("cost", "").takeIf { it.isNotEmpty() && it != "null" }?.toBigDecimalOrNull(),
                    deltaRate = o.optString("deltaRate", "").takeIf { it.isNotEmpty() && it != "null" }?.toBigDecimalOrNull(),
                    buffMultiplier = o.optString("buffMultiplier", "").takeIf { it.isNotEmpty() && it != "null" }?.toBigDecimalOrNull(),
                    buffBonusPct = o.optString("buffBonusPct", "").takeIf { it.isNotEmpty() && it != "null" }?.toBigDecimalOrNull(),
                    ownedCount = if (o.isNull("ownedCount")) null else o.optInt("ownedCount"),
                    rawText = o.optString("rawText", ""),
                    buyableNow = o.optBoolean("buyableNow", false)
                )
            )
        }
        return out
    }
}
