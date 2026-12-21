package com.example.analysis

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers detected market structure bias per (symbol, timeframe) when switching charts in MT5,
 * and formats elapsed age cleanly for display.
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
        val tf = timeframe?.trim()?.takeIf { it.isNotEmpty() } ?: return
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
        if (symbol.isNullOrBlank() || timeframe.isNullOrBlank()) return null
        return entries["${symbol.trim().uppercase()}_${timeframe.trim().uppercase()}"]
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

    fun clear() {
        entries.clear()
    }

    companion object {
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
