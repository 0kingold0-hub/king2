package com.example.analysis

import kotlin.math.floor

data class LotCalculation(
    val riskAmount: Double,
    val lots: Double,
    val isValid: Boolean
)

/**
 * Pure on-device lot size calculator for MT5 instruments (Gold, Forex, Crypto/Indices).
 */
object LotSizeCalculator {
    const val CONTRACT_GOLD = 100.0
    const val CONTRACT_FOREX = 100_000.0
    const val CONTRACT_BTC = 1.0

    fun calculate(
        accountBalance: Double,
        riskPercent: Double,
        stopDistancePrice: Double,
        contractSize: Double = CONTRACT_GOLD
    ): LotCalculation {
        if (accountBalance <= 0.0 || riskPercent <= 0.0 || stopDistancePrice <= 0.0 || contractSize <= 0.0) {
            return LotCalculation(riskAmount = 0.0, lots = 0.0, isValid = false)
        }
        val riskAmount = accountBalance * (riskPercent / 100.0)
        val rawLots = riskAmount / (stopDistancePrice * contractSize)
        val floored = floor(rawLots * 100.0) / 100.0
        return LotCalculation(
            riskAmount = riskAmount,
            lots = floored.coerceAtLeast(0.0),
            isValid = floored >= 0.01
        )
    }
}
