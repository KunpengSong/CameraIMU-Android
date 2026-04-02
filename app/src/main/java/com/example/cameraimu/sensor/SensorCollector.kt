package com.example.cameraimu.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import com.example.cameraimu.model.IMUSample
import com.example.cameraimu.model.SyncAnchor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Timer
import java.util.TimerTask

/**
 * Collects accelerometer, gyroscope, and magnetometer data at ~30Hz.
 * Gracefully handles missing sensors — many budget phones lack gyroscope
 * or magnetometer. Missing values are recorded as 0.
 */
class SensorCollector(context: Context) {

    companion object {
        private const val TAG = "CameraIMU"
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    // Each sensor may or may not be present
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val magSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    val hasAccelerometer: Boolean get() = accelSensor != null
    val hasGyroscope: Boolean get() = gyroSensor != null
    val hasMagnetometer: Boolean get() = magSensor != null

    // Latest sensor values (updated by sensor callbacks)
    @Volatile private var latestAccel = floatArrayOf(0f, 0f, 0f)
    @Volatile private var latestGyro = floatArrayOf(0f, 0f, 0f)
    @Volatile private var latestMag = floatArrayOf(0f, 0f, 0f)
    @Volatile private var latestTimestampNanos = 0L
    @Volatile private var hasReceivedAnySensorData = false

    // Collected samples
    private val samples = mutableListOf<IMUSample>()
    private val samplesLock = Object()

    private var samplingTimer: Timer? = null

    private val _sampleCount = MutableStateFlow(0)
    val sampleCount: StateFlow<Int> = _sampleCount.asStateFlow()

    private val _sensorStatus = MutableStateFlow("")
    val sensorStatus: StateFlow<String> = _sensorStatus.asStateFlow()

    init {
        val available = mutableListOf<String>()
        val missing = mutableListOf<String>()
        if (hasAccelerometer) available.add("Accel") else missing.add("Accel")
        if (hasGyroscope) available.add("Gyro") else missing.add("Gyro")
        if (hasMagnetometer) available.add("Mag") else missing.add("Mag")
        Log.i(TAG, "Sensors available: ${available.joinToString()}")
        if (missing.isNotEmpty()) {
            Log.w(TAG, "Sensors MISSING: ${missing.joinToString()}")
        }
        _sensorStatus.value = if (missing.isEmpty()) {
            "All sensors OK"
        } else {
            "Missing: ${missing.joinToString()}"
        }
    }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            hasReceivedAnySensorData = true
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    latestAccel = event.values.copyOf()
                    latestTimestampNanos = event.timestamp
                }
                Sensor.TYPE_GYROSCOPE -> {
                    latestGyro = event.values.copyOf()
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    latestMag = event.values.copyOf()
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    fun start(): SyncAnchor {
        val anchor = SyncAnchor.capture()

        synchronized(samplesLock) {
            samples.clear()
        }
        _sampleCount.value = 0
        hasReceivedAnySensorData = false

        // Register available sensors at game rate (~50Hz) so we always have fresh values
        val delay = SensorManager.SENSOR_DELAY_GAME
        accelSensor?.let {
            if (!sensorManager.registerListener(listener, it, delay)) {
                Log.w(TAG, "Failed to register accelerometer listener")
            }
        }
        gyroSensor?.let {
            if (!sensorManager.registerListener(listener, it, delay)) {
                Log.w(TAG, "Failed to register gyroscope listener")
            }
        }
        magSensor?.let {
            if (!sensorManager.registerListener(listener, it, delay)) {
                Log.w(TAG, "Failed to register magnetometer listener")
            }
        }

        // Sample at 30Hz using a timer
        samplingTimer = Timer("imu-sampling").apply {
            scheduleAtFixedRate(object : TimerTask() {
                override fun run() {
                    // Don't record until we've received at least one sensor event
                    if (!hasReceivedAnySensorData) return

                    // Convert accel from m/s^2 to G
                    val g = SensorManager.GRAVITY_EARTH
                    val accel = latestAccel
                    val gyro = latestGyro
                    val mag = latestMag

                    val sample = IMUSample(
                        timestampNanos = latestTimestampNanos,
                        accelX = accel[0] / g,
                        accelY = accel[1] / g,
                        accelZ = accel[2] / g,
                        gyroX = gyro[0],
                        gyroY = gyro[1],
                        gyroZ = gyro[2],
                        magX = mag[0],
                        magY = mag[1],
                        magZ = mag[2]
                    )

                    val count: Int
                    synchronized(samplesLock) {
                        samples.add(sample)
                        count = samples.size
                    }

                    // Update UI every ~1 second (30 samples)
                    if (count % 30 == 0) {
                        _sampleCount.value = count
                    }
                }
            }, 0L, 33L) // ~30Hz
        }

        return anchor
    }

    fun stop(): List<IMUSample> {
        samplingTimer?.cancel()
        samplingTimer = null
        try {
            sensorManager.unregisterListener(listener)
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering sensor listener: ${e.message}")
        }

        val collected: List<IMUSample>
        synchronized(samplesLock) {
            collected = samples.toList()
            samples.clear()
        }
        _sampleCount.value = collected.size
        return collected
    }
}
