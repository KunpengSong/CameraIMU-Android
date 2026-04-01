package com.example.cameraimu.model

import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SyncAnchor(
    val elapsedRealtimeNanos: Long,
    val uptimeMillis: Long,
    val wallClock: Date
) {
    companion object {
        fun capture(): SyncAnchor = SyncAnchor(
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(),
            uptimeMillis = SystemClock.uptimeMillis(),
            wallClock = Date()
        )
    }

    fun csvHeader(): String {
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val elapsedSeconds = elapsedRealtimeNanos / 1_000_000_000.0
        return "# platform=android\n" +
                "# sync_elapsed_realtime_seconds=%.6f\n".format(elapsedSeconds) +
                "# sync_uptime_millis=$uptimeMillis\n" +
                "# sync_wall_clock=${isoFormat.format(wallClock)}\n" +
                "# accel_unit=G\n" +
                "# gyro_unit=rad/s\n" +
                "# mag_unit=microtesla"
    }
}
