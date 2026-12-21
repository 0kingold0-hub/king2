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

enum class MarketBias {
    BULLISH,
    BEARISH,
    NEUTRAL
}

enum class StructureBreakType {
    BOS_BULL,
    BOS_BEAR,
    CHOCH_BULL,
    CHOCH_BEAR
}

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
    val bodySize: Double get() = kotlin.math.abs(closePrice - openPrice)
    val totalRange: Double get() = (highPrice - lowPrice).coerceAtLeast(0.0)
}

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
    val isBullishSweep: Boolean // true = swept low & closed back above (bullish reversal fuel)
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

data class DealingRange(
    val highPrice: Double,
    val lowPrice: Double,
    val equilibriumPrice: Double,
    val highY: Float,
    val lowY: Float,
    val equilibriumY: Float,
    val isInDiscount: Boolean
)

data class ChecklistItem(
    val label: String,
    val passed: Boolean
)

data class TradeSignal(
    val direction: SignalDirection = SignalDirection.WAIT,
    val entryPrice: Double? = null,
    val stopLoss: Double? = null,
    val tp1: Double? = null,
    val tp2: Double? = null,
    val tp3: Double? = null,
    val riskRewardTp1: Double? = null,
    val checklist: List<ChecklistItem> = emptyList(),
    val checklistScore: Int = 0,
    val checklistMax: Int = 6,
    val reason: String = "Waiting for valid chart frame"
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
    val candleCount: Int = 0,
    val priceAxisFit: PriceAxisFit? = null,
    val trendBias: MarketBias = MarketBias.NEUTRAL,
    val latestBos: StructureBreak? = null,
    val latestChoch: StructureBreak? = null,
    val latestSweep: LiquiditySweep? = null,
    val activeFvgs: List<FairValueGap> = emptyList(),
    val activeOrderBlocks: List<OrderBlock> = emptyList(),
    val dealingRange: DealingRange? = null,
    val signal: TradeSignal = TradeSignal(),
    val analyzedAtMs: Long = 0L
)
