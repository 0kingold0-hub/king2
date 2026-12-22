package com.example.analysis

import java.util.concurrent.ConcurrentHashMap

data class TimeframeDashboardRow(
    val timeframe: String,
    val isRead: Boolean,
    val bias: MarketBias?,
    val lastStructure: String?,
    val ageText: String
)

/**
 * Remembers detected market structure bias per (symbol, timeframe) ONLY when that exact timeframe
 * is opened and analyzed in MT5. Dashboard always covers M1, M5, M15, H1, H4, D1 showing "Not read"
 * for unopened timeframes.
 */
class TimeframeBiasStore {
    private val entries = ConcurrentHashMap<String, TimeframeBias>()

    fun record(
        symbol: String?,
        timeframe: String?,
        bias: MarketBias,
        lastStructure: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val sym = symbol?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val tf = normalizeTimeframe(timeframe) ?: return
        val item = TimeframeBias(
            symbol = sym,
            timeframe = tf,
            bias = bias,
            lastStructure = lastStructure,
            updatedAtMs = nowMs
        )
        entries[item.key] = item
    }

    fun get(symbol: String?, timeframe: String?): TimeframeBias? {
        if (symbol.isNullOrBlank()) return null
        val tf = normalizeTimeframe(timeframe) ?: return null
        return entries["${symbol.trim().uppercase()}_$tf"]
    }

    fun allForSymbol(symbol: String?): List<TimeframeBias> {
        val all = entries.values.toList()
        val filtered = if (!symbol.isNullOrBlank()) {
            all.filter { it.symbol.equals(symbol.trim(), ignoreCase = true) }
        } else {
            all
        }
        return filtered.sortedByDescending { it.updatedAtMs }
    }

    fun dashboardRows(symbol: String?, nowMs: Long = System.currentTimeMillis()): List<TimeframeDashboardRow> {
        return DASHBOARD_TIMEFRAMES.map { tf ->
            val saved = if (!symbol.isNullOrBlank()) {
                get(symbol, tf)
            } else {
                entries.values
                    .filter { it.timeframe.equals(tf, ignoreCase = true) }
                    .maxByOrNull { it.updatedAtMs }
            }
            if (saved == null) {
                TimeframeDashboardRow(
                    timeframe = tf,
                    isRead = false,
                    bias = null,
                    lastStructure = null,
                    ageText = "Not read"
                )
            } else {
                TimeframeDashboardRow(
                    timeframe = tf,
                    isRead = true,
                    bias = saved.bias,
                    lastStructure = saved.lastStructure,
                    ageText = formatAge(saved.updatedAtMs, nowMs)
                )
            }
        }
    }

    fun clear() {
        entries.clear()
    }

    companion object {
        val DASHBOARD_TIMEFRAMES = listOf("M1", "M5", "M15", "H1", "H4", "D1")

        fun normalizeTimeframe(raw: String?): String? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return when (clean) {
                "M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN", "MN1" -> clean
                else -> null
            }
        }

        fun formatAge(updatedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
            val diffSec = ((nowMs - updatedAtMs) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60L -> "${diffSec}s ago"
                diffSec < 3600L -> "${diffSec / 60L}m ago"
                diffSec < 86400L -> "${diffSec / 3600L}h ago"
                else -> "${diffSec / 86400L}d ago"
            }
        }
    }
}
