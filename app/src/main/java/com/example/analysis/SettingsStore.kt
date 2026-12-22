package com.example.analysis

import android.content.Context

/**
 * Persists user strategy toggles (SMC / ICT / S&R), signal mode (SCALP / NORMAL), and alerts.
 */
class SettingsStore(context: Context? = null) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): StrategySettings {
        val sp = prefs ?: return StrategySettings()
        val modeRaw = sp.getString(KEY_MODE, SignalMode.NORMAL.name) ?: SignalMode.NORMAL.name
        val mode = try {
            SignalMode.valueOf(modeRaw)
        } catch (_: IllegalArgumentException) {
            SignalMode.NORMAL
        }
        return StrategySettings(
            smcEnabled = sp.getBoolean(KEY_SMC, true),
            ictEnabled = sp.getBoolean(KEY_ICT, true),
            srEnabled = sp.getBoolean(KEY_SR, true),
            signalMode = mode,
            alertsEnabled = sp.getBoolean(KEY_ALERTS, true)
        )
    }

    fun save(settings: StrategySettings) {
        prefs?.edit()
            ?.putBoolean(KEY_SMC, settings.smcEnabled)
            ?.putBoolean(KEY_ICT, settings.ictEnabled)
            ?.putBoolean(KEY_SR, settings.srEnabled)
            ?.putString(KEY_MODE, settings.signalMode.name)
            ?.putBoolean(KEY_ALERTS, settings.alertsEnabled)
            ?.apply()
    }

    companion object {
        private const val PREFS_NAME = "meta_smc_settings"
        private const val KEY_SMC = "smc_enabled"
        private const val KEY_ICT = "ict_enabled"
        private const val KEY_SR = "sr_enabled"
        private const val KEY_MODE = "signal_mode"
        private const val KEY_ALERTS = "alerts_enabled"
    }
}
