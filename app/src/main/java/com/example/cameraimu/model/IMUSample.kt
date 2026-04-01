package com.example.cameraimu.model

data class IMUSample(
    val timestampNanos: Long,
    val accelX: Float,
    val accelY: Float,
    val accelZ: Float,
    val gyroX: Float,
    val gyroY: Float,
    val gyroZ: Float,
    val magX: Float,
    val magY: Float,
    val magZ: Float
) {
    companion object {
        const val CSV_HEADER = "timestamp,accel_x,accel_y,accel_z,gyro_x,gyro_y,gyro_z,mag_x,mag_y,mag_z"
    }

    fun csvRow(): String {
        val ts = timestampNanos / 1_000_000_000.0
        return "%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%.4f,%.4f,%.4f".format(
            ts, accelX, accelY, accelZ,
            gyroX, gyroY, gyroZ,
            magX, magY, magZ
        )
    }
}
