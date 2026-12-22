package com.example.analysis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs

enum class TradeEventType {
    NONE,
    TP1_HIT,
    TP2_HIT,
    TP3_WIN,
    SL_LOSS
}

data class TradeEvalResult(
    val updatedTrade: ActiveTrade?,
    val closedEntry: JournalEntry?,
    val event: TradeEventType
)

data class JournalSummary(
    val wins: Int,
    val losses: Int,
    val winRatePercent: Int,
    val totalR: Double
)

/**
 * Manages the single frozen ActiveTrade (Entry, SL, TP1-3 never move once opened) and the
 * persistent win/loss journal. If SL and any TP are touched in the same candle, it ALWAYS counts as a LOSS.
 */
class TradeJournalStore(context: Context? = null) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var activeTrade: ActiveTrade? = null
    private val entries = mutableListOf<JournalEntry>()

    init {
        load()
    }

    @Synchronized
    fun getActiveTrade(): ActiveTrade? = activeTrade

    @Synchronized
    fun getEntries(): List<JournalEntry> = entries.toList()

    @Synchronized
    fun getSummary(): JournalSummary {
        val wins = entries.count { it.outcome == TradeOutcome.WIN }
        val losses = entries.count { it.outcome == TradeOutcome.LOSS }
        val total = wins + losses
        val winRate = if (total > 0) (wins * 100) / total else 0
        val totalR = entries.sumOf { it.rMultiple }
        return JournalSummary(wins, losses, winRate, totalR)
    }

    @Synchronized
    fun openTradeIfNone(
        symbol: String,
        timeframe: String,
        signal: TradeSignal,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveTrade? {
        if (activeTrade != null) return null
        if (signal.direction != SignalDirection.BUY && signal.direction != SignalDirection.SELL) return null
        val entry = signal.entryPrice ?: return null
        val sl = signal.stopLoss ?: return null
        val tp1 = signal.tp1 ?: return null
        val tp2 = signal.tp2 ?: tp1
        val tp3 = signal.tp3 ?: tp2

        val trade = ActiveTrade(
            id = UUID.randomUUID().toString(),
            symbol = symbol.trim().ifEmpty { "UNKNOWN" },
            timeframe = timeframe.trim().ifEmpty { "M5" },
            mode = signal.mode,
            direction = signal.direction,
            entryPrice = entry,
            stopLoss = sl,
            tp1 = tp1,
            tp2 = tp2,
            tp3 = tp3,
            riskRewardTp1 = signal.riskRewardTp1,
            reason = signal.reason,
            openedAtMs = nowMs
        )
        activeTrade = trade
        save()
        return trade
    }

    @Synchronized
    fun evaluateCandle(candle: Candle, nowMs: Long = System.currentTimeMillis()): TradeEvalResult {
        val trade = activeTrade ?: return TradeEvalResult(null, null, TradeEventType.NONE)
        val result = evaluateActiveTradeAgainstCandle(trade, candle, nowMs)
        if (result.updatedTrade != trade || result.closedEntry != null) {
            activeTrade = result.updatedTrade
            result.closedEntry?.let { entries.add(0, it) }
            if (entries.size > MAX_JOURNAL_ENTRIES) {
                entries.removeAt(entries.lastIndex)
            }
            save()
        }
        return result
    }

    @Synchronized
    fun closeActiveManually(exitPrice: Double? = null, nowMs: Long = System.currentTimeMillis()): JournalEntry? {
        val trade = activeTrade ?: return null
        val outcome = if (exitPrice != null) {
            val isProfit = if (trade.direction == SignalDirection.BUY) exitPrice > trade.entryPrice else exitPrice < trade.entryPrice
            if (isProfit) TradeOutcome.WIN else TradeOutcome.LOSS
        } else {
            TradeOutcome.LOSS
        }
        val risk = abs(trade.entryPrice - trade.stopLoss).coerceAtLeast(1e-6)
        val rMult = if (exitPrice != null) {
            val diff = if (trade.direction == SignalDirection.BUY) exitPrice - trade.entryPrice else trade.entryPrice - exitPrice
            diff / risk
        } else {
            0.0
        }
        val entry = JournalEntry(
            id = trade.id,
            symbol = trade.symbol,
            timeframe = trade.timeframe,
            mode = trade.mode,
            direction = trade.direction,
            entryPrice = trade.entryPrice,
            stopLoss = trade.stopLoss,
            tp1 = trade.tp1,
            tp2 = trade.tp2,
            tp3 = trade.tp3,
            outcome = outcome,
            exitReason = "MANUAL",
            rMultiple = rMult,
            reason = trade.reason,
            openedAtMs = trade.openedAtMs,
            closedAtMs = nowMs
        )
        activeTrade = null
        entries.add(0, entry)
        save()
        return entry
    }

    @Synchronized
    fun clearJournal() {
        entries.clear()
        save()
    }

    private fun save() {
        val sp = prefs ?: return
        val editor = sp.edit()
        val trade = activeTrade
        if (trade == null) {
            editor.remove(KEY_ACTIVE)
        } else {
            editor.putString(
                KEY_ACTIVE,
                JSONObject().apply {
                    put("id", trade.id)
                    put("sym", trade.symbol)
                    put("tf", trade.timeframe)
                    put("mode", trade.mode.name)
                    put("dir", trade.direction.name)
                    put("entry", trade.entryPrice)
                    put("sl", trade.stopLoss)
                    put("tp1", trade.tp1)
                    put("tp2", trade.tp2)
                    put("tp3", trade.tp3)
                    put("rr", trade.riskRewardTp1 ?: JSONObject.NULL)
                    put("reason", trade.reason)
                    put("openedAt", trade.openedAtMs)
                    put("tp1Hit", trade.tp1Hit)
                    put("tp2Hit", trade.tp2Hit)
                }.toString()
            )
        }

        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("sym", e.symbol)
                    put("tf", e.timeframe)
                    put("mode", e.mode.name)
                    put("dir", e.direction.name)
                    put("entry", e.entryPrice)
                    put("sl", e.stopLoss)
                    put("tp1", e.tp1)
                    put("tp2", e.tp2)
                    put("tp3", e.tp3)
                    put("outcome", e.outcome.name)
                    put("exit", e.exitReason)
                    put("r", e.rMultiple)
                    put("reason", e.reason)
                    put("openedAt", e.openedAtMs)
                    put("closedAt", e.closedAtMs)
                }
            )
        }
        editor.putString(KEY_JOURNAL, arr.toString()).apply()
    }

    private fun load() {
        val sp = prefs ?: return
        sp.getString(KEY_ACTIVE, null)?.let { raw ->
            try {
                val o = JSONObject(raw)
                activeTrade = ActiveTrade(
                    id = o.getString("id"),
                    symbol = o.getString("sym"),
                    timeframe = o.getString("tf"),
                    mode = SignalMode.valueOf(o.optString("mode", SignalMode.NORMAL.name)),
                    direction = SignalDirection.valueOf(o.getString("dir")),
                    entryPrice = o.getDouble("entry"),
                    stopLoss = o.getDouble("sl"),
                    tp1 = o.getDouble("tp1"),
                    tp2 = o.getDouble("tp2"),
                    tp3 = o.getDouble("tp3"),
                    riskRewardTp1 = if (o.isNull("rr")) null else o.getDouble("rr"),
                    reason = o.optString("reason", ""),
                    openedAtMs = o.optLong("openedAt", 0L),
                    tp1Hit = o.optBoolean("tp1Hit", false),
                    tp2Hit = o.optBoolean("tp2Hit", false)
                )
            } catch (_: Exception) {
                activeTrade = null
            }
        }

        sp.getString(KEY_JOURNAL, null)?.let { raw ->
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    entries.add(
                        JournalEntry(
                            id = o.getString("id"),
                            symbol = o.getString("sym"),
                            timeframe = o.getString("tf"),
                            mode = SignalMode.valueOf(o.optString("mode", SignalMode.NORMAL.name)),
                            direction = SignalDirection.valueOf(o.getString("dir")),
                            entryPrice = o.getDouble("entry"),
                            stopLoss = o.getDouble("sl"),
                            tp1 = o.getDouble("tp1"),
                            tp2 = o.getDouble("tp2"),
                            tp3 = o.getDouble("tp3"),
                            outcome = TradeOutcome.valueOf(o.getString("outcome")),
                            exitReason = o.optString("exit", "SL"),
                            rMultiple = o.optDouble("r", 0.0),
                            reason = o.optString("reason", ""),
                            openedAtMs = o.optLong("openedAt", 0L),
                            closedAtMs = o.optLong("closedAt", 0L)
                        )
                    )
                }
            } catch (_: Exception) {
                entries.clear()
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "meta_smc_journal"
        private const val KEY_ACTIVE = "active_trade_json"
        private const val KEY_JOURNAL = "journal_entries_json"
        private const val MAX_JOURNAL_ENTRIES = 100

        /**
         * Pure evaluation rule:
         * - Checks whether SL and any TP were touched inside the same candle -> ALWAYS counts as a LOSS!
         * - Marks TP1/TP2 as hit without moving Entry/SL/TP1-3.
         * - Closes trade as WIN only when TP3 (final TP) is reached without SL hitting in the same candle.
         */
        fun evaluateActiveTradeAgainstCandle(
            trade: ActiveTrade,
            candle: Candle,
            nowMs: Long
        ): TradeEvalResult {
            val isBuy = trade.direction == SignalDirection.BUY
            val hitSl = if (isBuy) candle.lowPrice <= trade.stopLoss else candle.highPrice >= trade.stopLoss
            val hitTp1 = if (isBuy) candle.highPrice >= trade.tp1 else candle.lowPrice <= trade.tp1
            val hitTp2 = if (isBuy) candle.highPrice >= trade.tp2 else candle.lowPrice <= trade.tp2
            val hitTp3 = if (isBuy) candle.highPrice >= trade.tp3 else candle.lowPrice <= trade.tp3
            val risk = abs(trade.entryPrice - trade.stopLoss).coerceAtLeast(1e-6)

            // SL takes priority — even if TP is also hit inside the SAME candle!
            if (hitSl) {
                val exitTag = if (hitTp1 || hitTp2 || hitTp3) "SL (same candle)" else "SL"
                return TradeEvalResult(
                    updatedTrade = null,
                    closedEntry = JournalEntry(
                        id = trade.id,
                        symbol = trade.symbol,
                        timeframe = trade.timeframe,
                        mode = trade.mode,
                        direction = trade.direction,
                        entryPrice = trade.entryPrice,
                        stopLoss = trade.stopLoss,
                        tp1 = trade.tp1,
                        tp2 = trade.tp2,
                        tp3 = trade.tp3,
                        outcome = TradeOutcome.LOSS,
                        exitReason = exitTag,
                        rMultiple = -1.0,
                        reason = trade.reason,
                        openedAtMs = trade.openedAtMs,
                        closedAtMs = nowMs
                    ),
                    event = TradeEventType.SL_LOSS
                )
            }

            if (hitTp3) {
                val rMult = abs(trade.tp3 - trade.entryPrice) / risk
                return TradeEvalResult(
                    updatedTrade = null,
                    closedEntry = JournalEntry(
                        id = trade.id,
                        symbol = trade.symbol,
                        timeframe = trade.timeframe,
                        mode = trade.mode,
                        direction = trade.direction,
                        entryPrice = trade.entryPrice,
                        stopLoss = trade.stopLoss,
                        tp1 = trade.tp1,
                        tp2 = trade.tp2,
                        tp3 = trade.tp3,
                        outcome = TradeOutcome.WIN,
                        exitReason = "TP3",
                        rMultiple = rMult,
                        reason = trade.reason,
                        openedAtMs = trade.openedAtMs,
                        closedAtMs = nowMs
                    ),
                    event = TradeEventType.TP3_WIN
                )
            }

            if (hitTp2 && !trade.tp2Hit) {
                return TradeEvalResult(
                    updatedTrade = trade.copy(tp1Hit = true, tp2Hit = true),
                    closedEntry = null,
                    event = TradeEventType.TP2_HIT
                )
            }

            if (hitTp1 && !trade.tp1Hit) {
                return TradeEvalResult(
                    updatedTrade = trade.copy(tp1Hit = true),
                    closedEntry = null,
                    event = TradeEventType.TP1_HIT
                )
            }

            return TradeEvalResult(trade, null, TradeEventType.NONE)
        }
    }
}
