package com.example.state

object AppConstants {
    const val MT5_PACKAGE_NAME = "net.metaquotes.metatrader5"

    const val ACTION_START = "com.example.action.START_OVERLAY_MONITOR"
    const val ACTION_STOP = "com.example.action.STOP_OVERLAY_MONITOR"
    const val ACTION_TOGGLE_VISIBILITY = "com.example.action.TOGGLE_VISIBILITY"
    const val ACTION_TOGGLE_PAUSE = "com.example.action.TOGGLE_PAUSE"
    const val ACTION_SET_ALPHA = "com.example.action.SET_ALPHA"

    const val EXTRA_RESULT_CODE = "extra_result_code"
    const val EXTRA_RESULT_DATA = "extra_result_data"
    const val EXTRA_ALPHA = "extra_alpha"

    const val NOTIFICATION_CHANNEL_ID = "overlay_monitor_channel"
    const val NOTIFICATION_ID = 1001

    const val DEFAULT_OVERLAY_ALPHA = 0.8f
    const val MIN_OVERLAY_ALPHA = 0.2f
    const val MAX_OVERLAY_ALPHA = 1.0f

    const val FRAME_INTERVAL_MS = 1000L
}
