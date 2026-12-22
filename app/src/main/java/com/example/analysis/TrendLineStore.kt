package com.example.analysis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Persists user-drawn trend lines per (symbol, timeframe) anchored to price and bar offset from the
 * rightmost closed candle so lines survive panning, timeframe switches, and app restarts.
 */
class TrendLineStore(context: Context? = null) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val linesByChart = ConcurrentHashMap<String, MutableList<UserTrendLine>>()

    init {
        loadFromPrefs()
    }

    fun addLine(
        symbol: String,
        timeframe: String,
        p1Price: Double,
        p1OffsetFromLastCandle: Float,
        p2Price: Double,
        p2OffsetFromLastCandle: Float,
        nowMs: Long = System.currentTimeMillis()
    ): UserTrendLine {
        val line = UserTrendLine(
            id = UUID.randomUUID().toString(),
            symbol = symbol.trim().ifEmpty { "UNKNOWN" },
            timeframe = timeframe.trim().ifEmpty { "M5" },
            p1Price = p1Price,
            p1OffsetFromLastCandle = p1OffsetFromLastCandle,
            p2Price = p2Price,
            p2OffsetFromLastCandle = p2OffsetFromLastCandle,
            createdAtMs = nowMs
        )
        val list = linesByChart.getOrPut(line.chartKey) { mutableListOf() }
        synchronized(list) {
            list.add(line)
        }
        saveToPrefs()
        return line
    }

    fun getLines(symbol: String?, timeframe: String?): List<UserTrendLine> {
        val key = makeKey(symbol, timeframe)
        val list = linesByChart[key] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    fun deleteLastLine(symbol: String?, timeframe: String?): Boolean {
        val key = makeKey(symbol, timeframe)
        val list = linesByChart[key] ?: return false
        val removed = synchronized(list) {
            if (list.isNotEmpty()) {
                list.removeAt(list.lastIndex)
                true
            } else {
                false
            }
        }
        if (removed) saveToPrefs()
        return removed
    }

    fun clearLines(symbol: String?, timeframe: String?) {
        val key = makeKey(symbol, timeframe)
        linesByChart.remove(key)
        saveToPrefs()
    }

    private fun makeKey(symbol: String?, timeframe: String?): String {
        val s = symbol?.trim()?.takeIf { it.isNotEmpty() } ?: "UNKNOWN"
        val t = timeframe?.trim()?.takeIf { it.isNotEmpty() } ?: "M5"
        return "${s.uppercase()}_${t.uppercase()}"
    }

    private fun saveToPrefs() {
        val sp = prefs ?: return
        val arr = JSONArray()
        for ((_, list) in linesByChart) {
            synchronized(list) {
                for (l in list) {
                    arr.put(
                        JSONObject().apply {
                            put("id", l.id)
                            put("symbol", l.symbol)
                            put("timeframe", l.timeframe)
                            put("p1Price", l.p1Price)
                            put("p1Off", l.p1OffsetFromLastCandle.toDouble())
                            put("p2Price", l.p2Price)
                            put("p2Off", l.p2OffsetFromLastCandle.toDouble())
                            put("ts", l.createdAtMs)
                        }
                    )
                }
            }
        }
        sp.edit().putString(KEY_LINES, arr.toString()).apply()
    }

    private fun loadFromPrefs() {
        val raw = prefs?.getString(KEY_LINES, null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val line = UserTrendLine(
                    id = o.getString("id"),
                    symbol = o.getString("symbol"),
                    timeframe = o.getString("timeframe"),
                    p1Price = o.getDouble("p1Price"),
                    p1OffsetFromLastCandle = o.getDouble("p1Off").toFloat(),
                    p2Price = o.getDouble("p2Price"),
                    p2OffsetFromLastCandle = o.getDouble("p2Off").toFloat(),
                    createdAtMs = o.optLong("ts", 0L)
                )
                linesByChart.getOrPut(line.chartKey) { mutableListOf() }.add(line)
            }
        } catch (_: Exception) {
            // Ignore malformed saved JSON
        }
    }

    companion object {
        private const val PREFS_NAME = "meta_smc_trendlines"
        private const val KEY_LINES = "saved_lines_json"
    }
}
