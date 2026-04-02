package com.example.cameraimu.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import com.example.cameraimu.model.CameraLens
import com.example.cameraimu.model.IMUSample
import com.example.cameraimu.model.LensType
import com.example.cameraimu.model.Recording
import com.example.cameraimu.model.SyncAnchor
import com.example.cameraimu.sensor.QrCodeAnalyzer
import com.example.cameraimu.sensor.SensorCollector
import com.example.cameraimu.sensor.TonePlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Timer
import java.util.TimerTask

class RecordingViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "CameraIMU"
    }

    private val context = application.applicationContext

    // Camera
    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: androidx.camera.video.Recording? = null
    private var preview: Preview? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var initialized = false

    // IMU
    val sensorCollector = SensorCollector(application)
    val sampleCount: StateFlow<Int> = sensorCollector.sampleCount

    // UI State
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordings = MutableStateFlow<List<Recording>>(emptyList())
    val recordings: StateFlow<List<Recording>> = _recordings.asStateFlow()

    private val _recordingDuration = MutableStateFlow(0.0)
    val recordingDuration: StateFlow<Double> = _recordingDuration.asStateFlow()

    private val _availableLenses = MutableStateFlow<List<CameraLens>>(emptyList())
    val availableLenses: StateFlow<List<CameraLens>> = _availableLenses.asStateFlow()

    private val _currentLensIndex = MutableStateFlow(0)
    val currentLensIndex: StateFlow<Int> = _currentLensIndex.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _lastQrEvent = MutableStateFlow<String?>(null)
    val lastQrEvent: StateFlow<String?> = _lastQrEvent.asStateFlow()

    // Internal recording state
    private var currentVideoFile: File? = null
    private var currentCsvFile: File? = null
    private var currentAnchor: SyncAnchor? = null
    private var durationTimer: Timer? = null

    fun setSurfaceProvider(provider: Preview.SurfaceProvider) {
        surfaceProvider = provider
        preview?.setSurfaceProvider(provider)
    }

    @androidx.camera.camera2.interop.ExperimentalCamera2Interop
    fun initialize(owner: LifecycleOwner) {
        if (initialized) return
        initialized = true
        lifecycleOwner = owner
        try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    cameraProvider = future.get()
                    discoverCameras()
                    bindCamera()
                    loadRecordings()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initialize camera provider", e)
                    _errorMessage.value = "Camera init failed: ${e.message}"
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get camera provider instance", e)
            _errorMessage.value = "Camera not available: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────
    //  Camera Discovery — handles all Android phone brands
    // ─────────────────────────────────────────────────────

    @androidx.camera.camera2.interop.ExperimentalCamera2Interop
    private fun discoverCameras() {
        val provider = cameraProvider ?: return

        // Step 1: Build a set of camera IDs that CameraX knows about (back-facing only)
        val cameraXBackIds = mutableSetOf<String>()
        for (info in provider.availableCameraInfos) {
            try {
                if (info.lensFacing == CameraSelector.LENS_FACING_BACK) {
                    cameraXBackIds.add(Camera2CameraInfo.from(info).cameraId)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error reading CameraX info: ${e.message}")
            }
        }
        Log.d(TAG, "CameraX back IDs: $cameraXBackIds")

        // Step 2: Enumerate all cameras via Camera2 for detailed characteristics
        val cm = try {
            context.getSystemService(android.content.Context.CAMERA_SERVICE) as CameraManager
        } catch (e: Exception) {
            Log.e(TAG, "Cannot get CameraManager: ${e.message}")
            // Fallback: use CameraX default
            fallbackToDefaultCamera()
            return
        }

        val allIds = try {
            cm.cameraIdList
        } catch (e: Exception) {
            Log.e(TAG, "Cannot enumerate cameras: ${e.message}")
            fallbackToDefaultCamera()
            return
        }

        Log.d(TAG, "Camera2 IDs: ${allIds.toList()}")

        val candidates = mutableListOf<CameraLens>()

        for (cameraId in allIds) {
            try {
                val chars = cm.getCameraCharacteristics(cameraId)

                // Back-facing only
                val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: continue
                if (facing != CameraMetadata.LENS_FACING_BACK) continue

                // Must have BACKWARD_COMPATIBLE (can produce image/video frames)
                val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                if (capabilities == null || !capabilities.contains(
                        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
                    )
                ) {
                    Log.d(TAG, "Camera $cameraId: no BACKWARD_COMPATIBLE, skip")
                    continue
                }

                // Skip depth-only cameras (some Samsung/Huawei expose these)
                if (capabilities.contains(
                        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT
                    ) && !capabilities.contains(
                        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
                    )
                ) {
                    Log.d(TAG, "Camera $cameraId: depth-only, skip")
                    continue
                }

                // Must exist in CameraX's list (otherwise we can't bind it)
                if (cameraId !in cameraXBackIds) {
                    Log.d(TAG, "Camera $cameraId: not available via CameraX, skip")
                    continue
                }

                // Get physical properties
                val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val focalLength = focalLengths?.firstOrNull() ?: 0f

                // Get max resolution to estimate megapixels and filter tiny sensors
                val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val outputSizes = streamMap?.getOutputSizes(android.graphics.ImageFormat.JPEG)
                val maxSize = outputSizes?.maxByOrNull { it.width.toLong() * it.height }
                val megapixels = if (maxSize != null) {
                    (maxSize.width.toLong() * maxSize.height) / 1_000_000f
                } else 0f

                // Skip very low-res cameras (< 1MP) — typically depth/aux sensors
                // that slipped through the capability check
                if (megapixels > 0f && megapixels < 1.0f) {
                    Log.d(TAG, "Camera $cameraId: ${megapixels}MP too low, skip")
                    continue
                }

                // Classify lens type
                val type = classifyLens(focalLength, megapixels, chars)

                Log.d(TAG, "Camera $cameraId: focal=${focalLength}mm ${megapixels}MP type=$type")

                // Build a CameraSelector that targets this specific camera
                val selector = CameraSelector.Builder()
                    .addCameraFilter { cameras ->
                        cameras.filter { camInfo ->
                            try {
                                Camera2CameraInfo.from(camInfo).cameraId == cameraId
                            } catch (_: Exception) {
                                false
                            }
                        }
                    }
                    .build()

                candidates.add(
                    CameraLens(
                        cameraSelector = selector,
                        cameraId = cameraId,
                        label = "", // assigned below
                        type = type,
                        focalLength = focalLength,
                        megapixels = megapixels
                    )
                )
            } catch (e: Exception) {
                Log.w(TAG, "Error reading camera $cameraId: ${e.message}")
            }
        }

        if (candidates.isEmpty()) {
            Log.w(TAG, "No suitable cameras found via Camera2, falling back to default")
            fallbackToDefaultCamera()
            return
        }

        // Sort: ultra-wide → wide → telephoto → macro → other (by focal length within type)
        candidates.sortWith(compareBy<CameraLens> { it.type.ordinal }.thenBy { it.focalLength })

        // Assign user-facing labels
        assignLabels(candidates)

        // Verify each camera can actually bind (some devices report cameras that fail)
        val verified = verifyBindable(candidates)

        if (verified.isEmpty()) {
            Log.w(TAG, "No cameras could be bound, falling back to default")
            fallbackToDefaultCamera()
            return
        }

        Log.i(TAG, "Final cameras: ${verified.map { "${it.label} id=${it.cameraId} ${it.focalLength}mm ${it.megapixels}MP" }}")

        // Default: prefer ultra-wide → wide → first available
        val defaultIndex = verified.indexOfFirst { it.type == LensType.ULTRA_WIDE }
            .takeIf { it >= 0 }
            ?: verified.indexOfFirst { it.type == LensType.WIDE }.takeIf { it >= 0 }
            ?: 0

        _availableLenses.value = verified
        _currentLensIndex.value = defaultIndex
    }

    /**
     * Classify a back camera based on focal length, resolution, and characteristics.
     * Focal length ranges vary across manufacturers, so we use generous thresholds.
     */
    private fun classifyLens(
        focalLength: Float,
        megapixels: Float,
        chars: CameraCharacteristics
    ): LensType {
        // Some manufacturers (Huawei) have macro cameras with normal focal lengths
        // but very low resolution — check resolution as a secondary signal
        val isMacroCandidate = megapixels in 1.0f..3.5f

        // Focal length based classification
        // Ultra-wide: typically 1.5-2.5mm on phones
        // Wide (main): typically 3.5-7mm on phones
        // Telephoto: typically 7mm+ on phones
        // Macro: varies widely, but usually 2-4mm with low MP
        return when {
            focalLength <= 0f -> LensType.OTHER
            focalLength < 2.8f -> {
                if (isMacroCandidate) LensType.MACRO else LensType.ULTRA_WIDE
            }
            focalLength < 7.5f -> {
                if (isMacroCandidate && focalLength < 4.0f) LensType.MACRO else LensType.WIDE
            }
            else -> LensType.TELEPHOTO
        }
    }

    /**
     * Assign short labels. Handles duplicate types by appending a/b suffixes.
     */
    private fun assignLabels(lenses: MutableList<CameraLens>) {
        val baseLabel = mapOf(
            LensType.ULTRA_WIDE to "0.5",
            LensType.WIDE to "1x",
            LensType.TELEPHOTO to "3x",
            LensType.MACRO to "Ma",
            LensType.OTHER to "?"
        )

        // Count how many of each type
        val typeCounts = lenses.groupBy { it.type }

        for ((type, group) in typeCounts) {
            val base = baseLabel[type] ?: "?"
            if (group.size == 1) {
                val idx = lenses.indexOf(group[0])
                lenses[idx] = group[0].copy(label = base)
            } else {
                // Multiple cameras of same type (e.g., two wide cameras on some Xiaomi)
                group.forEachIndexed { i, lens ->
                    val idx = lenses.indexOf(lens)
                    val suffix = ('a' + i)
                    lenses[idx] = lens.copy(label = "$base$suffix")
                }
            }
        }
    }

    /**
     * Try to bind each camera with CameraX to verify it actually works.
     * Some devices (Huawei, OPPO) report cameras via Camera2 that CameraX can't use.
     */
    @androidx.camera.camera2.interop.ExperimentalCamera2Interop
    private fun verifyBindable(candidates: List<CameraLens>): List<CameraLens> {
        val provider = cameraProvider ?: return candidates
        val owner = lifecycleOwner ?: return candidates

        val verified = mutableListOf<CameraLens>()
        for (lens in candidates) {
            try {
                provider.unbindAll()
                val testPreview = Preview.Builder().build()
                provider.bindToLifecycle(owner, lens.cameraSelector, testPreview)
                provider.unbindAll()
                verified.add(lens.copy(verified = true))
                Log.d(TAG, "Verified camera ${lens.cameraId}: OK")
            } catch (e: Exception) {
                Log.w(TAG, "Camera ${lens.cameraId} failed bind test: ${e.message}")
                // Skip this camera — it can't be used
            }
        }
        return verified
    }

    /**
     * Last resort: just use CameraX's default back camera.
     * Works on every device but only gives one camera.
     */
    private fun fallbackToDefaultCamera() {
        val lens = CameraLens(
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA,
            cameraId = "default",
            label = "1x",
            type = LensType.WIDE,
            focalLength = 0f,
            verified = true
        )
        _availableLenses.value = listOf(lens)
        _currentLensIndex.value = 0
    }

    // ─────────────────────────────────────────────────────
    //  Camera Binding
    // ─────────────────────────────────────────────────────

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val owner = lifecycleOwner ?: return
        val lenses = _availableLenses.value
        if (lenses.isEmpty()) return

        provider.unbindAll()

        preview = Preview.Builder().build().also {
            surfaceProvider?.let { sp -> it.setSurfaceProvider(sp) }
        }

        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
            .build()
        videoCapture = VideoCapture.withOutput(recorder)

        // QR code scanner — runs on every preview frame
        imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { analysis ->
                analysis.setAnalyzer(
                    ContextCompat.getMainExecutor(context),
                    QrCodeAnalyzer { command ->
                        handleQrCommand(command)
                    }
                )
            }

        val currentIdx = _currentLensIndex.value.coerceIn(0, lenses.lastIndex)
        val selector = lenses[currentIdx].cameraSelector

        try {
            camera = provider.bindToLifecycle(
                owner, selector, preview, videoCapture, imageAnalysis
            )
            Log.d(TAG, "Bound camera: ${lenses[currentIdx].label} (${lenses[currentIdx].cameraId})")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bind ${lenses[currentIdx].label}: ${e.message}")

            // Try other cameras in order
            for ((i, lens) in lenses.withIndex()) {
                if (i == currentIdx) continue
                try {
                    provider.unbindAll()
                    preview = Preview.Builder().build().also {
                        surfaceProvider?.let { sp -> it.setSurfaceProvider(sp) }
                    }
                    camera = provider.bindToLifecycle(
                        owner, lens.cameraSelector, preview, videoCapture, imageAnalysis
                    )
                    _currentLensIndex.value = i
                    Log.d(TAG, "Fell back to camera: ${lens.label} (${lens.cameraId})")
                    return
                } catch (e2: Exception) {
                    Log.w(TAG, "Fallback ${lens.label} also failed: ${e2.message}")
                }
            }

            // Absolute last resort
            try {
                provider.unbindAll()
                preview = Preview.Builder().build().also {
                    surfaceProvider?.let { sp -> it.setSurfaceProvider(sp) }
                }
                camera = provider.bindToLifecycle(
                    owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture, imageAnalysis
                )
                Log.d(TAG, "Fell back to DEFAULT_BACK_CAMERA")
            } catch (e3: Exception) {
                Log.e(TAG, "All camera bind attempts failed", e3)
                _errorMessage.value = "Cannot open camera"
            }
        }
    }

    private fun handleQrCommand(command: QrCodeAnalyzer.Command) {
        when (command) {
            QrCodeAnalyzer.Command.START -> {
                if (!_isRecording.value) {
                    Log.i(TAG, "QR START → beginning recording")
                    _lastQrEvent.value = "QR: START detected"
                    TonePlayer.playStartTone()  // ascending tone
                    startRecording()
                }
            }
            QrCodeAnalyzer.Command.STOP -> {
                if (_isRecording.value) {
                    Log.i(TAG, "QR STOP → stopping recording")
                    _lastQrEvent.value = "QR: STOP detected"
                    TonePlayer.playStopTone()  // descending tone
                    stopRecording()
                }
            }
        }
    }

    fun switchCamera(index: Int) {
        if (index == _currentLensIndex.value) return
        if (_isRecording.value) return
        val lenses = _availableLenses.value
        if (index < 0 || index >= lenses.size) return
        _currentLensIndex.value = index
        bindCamera()
    }

    // ─────────────────────────────────────────────────────
    //  Recording
    // ─────────────────────────────────────────────────────

    fun toggleRecording() {
        if (_isRecording.value) stopRecording() else startRecording()
    }

    @androidx.annotation.OptIn(androidx.camera.video.ExperimentalPersistentRecording::class)
    private fun startRecording() {
        val vc = videoCapture ?: run {
            _errorMessage.value = "Camera not ready"
            return
        }

        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH-mm-ss", Locale.US).format(Date())
        val dir = recordingsDir()
        val videoFile = File(dir, "rec_$timestamp.mp4")
        val csvFile = File(dir, "rec_$timestamp.csv")

        currentVideoFile = videoFile
        currentCsvFile = csvFile

        // Start IMU first to capture sync anchor before first video frame
        val anchor = sensorCollector.start()
        currentAnchor = anchor

        // Start video recording
        val outputOptions = FileOutputOptions.Builder(videoFile).build()
        try {
            val pendingRecording = vc.output.prepareRecording(context, outputOptions)

            // Only enable audio if permission is granted
            val hasAudioPermission = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (hasAudioPermission) {
                pendingRecording.withAudioEnabled()
            } else {
                Log.w(TAG, "Audio permission not granted, recording video only")
            }

            activeRecording = pendingRecording
                .start(ContextCompat.getMainExecutor(context)) { event ->
                    when (event) {
                        is VideoRecordEvent.Finalize -> {
                            if (event.hasError()) {
                                Log.e(TAG, "Video recording error: ${event.error} ${event.cause?.message}")
                                // Don't delete — partial file may still be useful
                            }
                        }
                    }
                }

            _isRecording.value = true
            _recordingDuration.value = 0.0

            durationTimer = Timer("duration").apply {
                scheduleAtFixedRate(object : TimerTask() {
                    override fun run() {
                        _recordingDuration.value += 0.1
                    }
                }, 100L, 100L)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording", e)
            _errorMessage.value = "Recording failed: ${e.message}"
            sensorCollector.stop()
            currentVideoFile = null
            currentCsvFile = null
            currentAnchor = null
        }
    }

    private fun stopRecording() {
        durationTimer?.cancel()
        durationTimer = null

        try {
            activeRecording?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping recording: ${e.message}")
        }
        activeRecording = null

        val samples = sensorCollector.stop()

        // Write CSV
        currentCsvFile?.let { csvFile ->
            currentAnchor?.let { anchor ->
                try {
                    writeCSV(samples, anchor, csvFile)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to write CSV", e)
                    _errorMessage.value = "Failed to save IMU data"
                }
            }
        }

        // Add to recordings list
        val videoFile = currentVideoFile
        val csvFile = currentCsvFile
        if (videoFile != null && csvFile != null && videoFile.exists()) {
            val recording = Recording(
                date = Date(),
                videoFile = videoFile,
                csvFile = csvFile
            )
            _recordings.value = listOf(recording) + _recordings.value
        }

        _isRecording.value = false
        currentVideoFile = null
        currentCsvFile = null
        currentAnchor = null
    }

    fun clearError() {
        _errorMessage.value = null
    }

    private fun writeCSV(samples: List<IMUSample>, anchor: SyncAnchor, file: File) {
        file.bufferedWriter().use { writer ->
            writer.write(anchor.csvHeader())
            writer.newLine()
            // Record which sensors were available
            writer.write("# has_accel=${sensorCollector.hasAccelerometer}")
            writer.newLine()
            writer.write("# has_gyro=${sensorCollector.hasGyroscope}")
            writer.newLine()
            writer.write("# has_mag=${sensorCollector.hasMagnetometer}")
            writer.newLine()
            writer.write(IMUSample.CSV_HEADER)
            writer.newLine()
            for (sample in samples) {
                writer.write(sample.csvRow())
                writer.newLine()
            }
        }
    }

    fun loadRecordings() {
        val dir = recordingsDir()
        if (!dir.exists()) return
        val mp4Files = dir.listFiles { f -> f.extension == "mp4" } ?: return

        val loaded = mp4Files.mapNotNull { mp4 ->
            val baseName = mp4.nameWithoutExtension
            val csv = File(dir, "$baseName.csv")
            if (!csv.exists()) return@mapNotNull null
            Recording(
                date = Date(mp4.lastModified()),
                videoFile = mp4,
                csvFile = csv
            )
        }.sortedByDescending { it.date }

        _recordings.value = loaded
    }

    fun deleteRecording(recording: Recording) {
        try {
            recording.videoFile.delete()
            recording.csvFile.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Error deleting recording: ${e.message}")
        }
        _recordings.value = _recordings.value.filter { it.id != recording.id }
    }

    private fun recordingsDir(): File {
        val dir = File(context.getExternalFilesDir(null), "Recordings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }
}
