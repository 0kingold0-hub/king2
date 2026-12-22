package com.example.analysis

enum class AnalysisStatus {
    IDLE,
    CANNOT_READ,
    ANALYZED
}

enum class SignalDirection {
    BUY,
    SELL,
    WAIT
}

enum class SignalMode(val label: String, val minRiskReward: Double) {
    SCALP("SCALP", 1.5),
    NORMAL("NORMAL", 2.0)
}

enum class MarketBias(val label: String) {
    BULLISH("Bullish"),
    BEARISH("Bearish"),
    RANGE("Range")
}

enum class StructureBreakType {
    BOS_BULL,
    BOS_BEAR,
    CHOCH_BULL,
    CHOCH_BEAR
}

enum class DrawLineMode {
    OFF,
    WAITING_FIRST_POINT,
    WAITING_SECOND_POINT
}

enum class TradeOutcome(val label: String) {
    WIN("WIN"),
    LOSS("LOSS")
}

data class StrategySettings(
    val smcEnabled: Boolean = true,
    val ictEnabled: Boolean = true,
    val srEnabled: Boolean = true,
    val signalMode: SignalMode = SignalMode.NORMAL,
    val alertsEnabled: Boolean = true
)

data class ChartRegion(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val priceAxisLeft: Int,
    val priceAxisRight: Int,
    val headerBottom: Int,
    val isDarkChart: Boolean
) {
    val chartWidth: Int get() = (priceAxisLeft - left).coerceAtLeast(0)
    val chartHeight: Int get() = (bottom - top).coerceAtLeast(0)
    val isValid: Boolean get() = chartWidth > 120 && chartHeight > 120 && priceAxisRight > priceAxisLeft + 24
}

data class PriceAxisSample(
    val price: Double,
    val yCenter: Float
)

data class PriceAxisFit(
    val slope: Double,
    val intercept: Double,
    val rSquared: Double,
    val sampleCount: Int
) {
    fun priceAtY(y: Float): Double = slope * y.toDouble() + intercept

    fun yAtPrice(price: Double): Float {
        if (slope == 0.0) return 0f
        return ((price - intercept) / slope).toFloat()
    }

    val isReliable: Boolean
        get() = sampleCount >= MIN_SAMPLES &&
            slope < 0.0 &&
            rSquared >= MIN_R_SQUARED &&
            slope.isFinite() &&
            intercept.isFinite()

    companion object {
        const val MIN_SAMPLES = 4
        const val MIN_R_SQUARED = 0.985
    }
}

data class RawCandlePixel(
    val index: Int,
    val xCenter: Float,
    val xLeft: Float,
    val xRight: Float,
    val highY: Float,
    val lowY: Float,
    val openY: Float,
    val closeY: Float,
    val isBullish: Boolean
)

data class Candle(
    val index: Int,
    val xCenter: Float,
    val xLeft: Float,
    val xRight: Float,
    val openY: Float,
    val closeY: Float,
    val highY: Float,
    val lowY: Float,
    val openPrice: Double,
    val closePrice: Double,
    val highPrice: Double,
    val lowPrice: Double,
    val isBullish: Boolean
) {
    val bodyTopPrice: Double get() = maxOf(openPrice, closePrice)
    val bodyBottomPrice: Double get() = minOf(openPrice, closePrice)
}

data class CandleAnchor(
    val lastCandleX: Float,
    val firstCandleX: Float,
    val candleSpacingPx: Float,
    val closedCandleCount: Int
)

data class SwingPoint(
    val candleIndex: Int,
    val x: Float,
    val price: Double,
    val y: Float,
    val isHigh: Boolean
)

data class StructureBreak(
    val type: StructureBreakType,
    val swingIndex: Int,
    val breakCandleIndex: Int,
    val startX: Float,
    val endX: Float,
    val price: Double,
    val y: Float
) {
    val isBullish: Boolean
        get() = type == StructureBreakType.BOS_BULL || type == StructureBreakType.CHOCH_BULL

    val isChoch: Boolean
        get() = type == StructureBreakType.CHOCH_BULL || type == StructureBreakType.CHOCH_BEAR

    val shortLabel: String
        get() = when (type) {
            StructureBreakType.BOS_BULL -> "BOS ↑"
            StructureBreakType.BOS_BEAR -> "BOS ↓"
            StructureBreakType.CHOCH_BULL -> "CHoCH ↑"
            StructureBreakType.CHOCH_BEAR -> "CHoCH ↓"
        }
}

data class LiquiditySweep(
    val candleIndex: Int,
    val x: Float,
    val sweptSwingIndex: Int,
    val sweptSwingX: Float,
    val sweptPrice: Double,
    val sweptY: Float,
    val extremePrice: Double,
    val extremeY: Float,
    val isBullishSweep: Boolean
)

data class InducementPoint(
    val candleIndex: Int,
    val x: Float,
    val price: Double,
    val y: Float,
    val isBullish: Boolean
)

data class FairValueGap(
    val startIndex: Int,
    val startX: Float,
    val endX: Float,
    val topPrice: Double,
    val bottomPrice: Double,
    val topY: Float,
    val bottomY: Float,
    val isBullish: Boolean,
    val isFilled: Boolean = false
)

data class OrderBlock(
    val candleIndex: Int,
    val startX: Float,
    val endX: Float,
    val topPrice: Double,
    val bottomPrice: Double,
    val topY: Float,
    val bottomY: Float,
    val isBullish: Boolean,
    val isInvalidated: Boolean = false
)

data class OteZone(
    val topPrice: Double,
    val bottomPrice: Double,
    val topY: Float,
    val bottomY: Float,
    val isBullish: Boolean
)

data class KillZoneInfo(
    val name: String,
    val timeLabel: String
)

data class SrZone(
    val bottomPrice: Double,
    val topPrice: Double,
    val midPrice: Double,
    val bottomY: Float,
    val topY: Float,
    val touches: Int,
    val isResistance: Boolean,
    val isFlipped: Boolean,
    val firstX: Float
)

data class DealingRange(
    val highPrice: Double,
    val lowPrice: Double,
    val equilibriumPrice: Double,
    val highY: Float,
    val lowY: Float,
    val equilibriumY: Float,
    val isInDiscount: Boolean
)

data class AutoTrendLine(
    val x1: Float,
    val y1: Float,
    val p1Price: Double,
    val x2: Float,
    val y2: Float,
    val p2Price: Double,
    val isUpperResistance: Boolean
) {
    fun projectedPriceAtX(x: Float): Double {
        val dx = (x2 - x1).toDouble()
        if (kotlin.math.abs(dx) < 1e-6) return p2Price
        val slopePerPx = (p2Price - p1Price) / dx
        return p1Price + slopePerPx * (x - x1).toDouble()
    }
}

data class UserTrendLine(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val p1Price: Double,
    val p1OffsetFromLastCandle: Float,
    val p2Price: Double,
    val p2OffsetFromLastCandle: Float,
    val createdAtMs: Long
) {
    val chartKey: String get() = "${symbol.uppercase()}_${timeframe.uppercase()}"
}

data class ChecklistItem(
    val label: String,
    val passed: Boolean
)

data class TradeSignal(
    val direction: SignalDirection = SignalDirection.WAIT,
    val mode: SignalMode = SignalMode.NORMAL,
    val entryPrice: Double? = null,
    val stopLoss: Double? = null,
    val tp1: Double? = null,
    val tp2: Double? = null,
    val tp3: Double? = null,
    val riskRewardTp1: Double? = null,
    val checklist: List<ChecklistItem> = emptyList(),
    val checklistScore: Int = 0,
    val checklistMax: Int = 6,
    val missingReasons: List<String> = emptyList(),
    val reason: String = "Waiting for valid setup"
)

data class ActiveTrade(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val mode: SignalMode,
    val direction: SignalDirection,
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val riskRewardTp1: Double?,
    val reason: String,
    val openedAtMs: Long,
    val tp1Hit: Boolean = false,
    val tp2Hit: Boolean = false
)

data class JournalEntry(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val mode: SignalMode,
    val direction: SignalDirection,
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val outcome: TradeOutcome,
    val exitReason: String,
    val rMultiple: Double,
    val reason: String,
    val openedAtMs: Long,
    val closedAtMs: Long
)

data class TimeframeBias(
    val symbol: String,
    val timeframe: String,
    val bias: MarketBias,
    val lastStructure: String,
    val updatedAtMs: Long
) {
    val key: String get() = "${symbol.uppercase()}_${timeframe.uppercase()}"
}

data class ChartAnalysisResult(
    val status: AnalysisStatus = AnalysisStatus.IDLE,
    val message: String? = null,
    val symbol: String? = null,
    val timeframe: String? = null,
    val chartRegion: ChartRegion? = null,
    val candleAnchor: CandleAnchor? = null,
    val candleCount: Int = 0,
    val processingTimeMs: Long = 0L,
    val priceAxisFit: PriceAxisFit? = null,
    val trendBias: MarketBias = MarketBias.RANGE,
    val latestBos: StructureBreak? = null,
    val latestChoch: StructureBreak? = null,
    val latestSweep: LiquiditySweep? = null,
    val inducement: InducementPoint? = null,
    val activeFvgs: List<FairValueGap> = emptyList(),
    val activeOrderBlocks: List<OrderBlock> = emptyList(),
    val oteZone: OteZone? = null,
    val killZone: KillZoneInfo? = null,
    val supportZones: List<SrZone> = emptyList(),
    val resistanceZones: List<SrZone> = emptyList(),
    val autoTrendLines: List<AutoTrendLine> = emptyList(),
    val dealingRange: DealingRange? = null,
    val signal: TradeSignal? = null,
    val analyzedAtMs: Long = 0L
)
