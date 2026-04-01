package com.example.cameraimu.viewmodel

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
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
import com.example.cameraimu.sensor.SensorCollector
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

    private val context = application.applicationContext

    // Camera
    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: androidx.camera.video.Recording? = null
    private var preview: Preview? = null
    private var camera: Camera? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null
    private var lifecycleOwner: LifecycleOwner? = null

    // IMU
    private val sensorCollector = SensorCollector(application)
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
        lifecycleOwner = owner
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            cameraProvider = future.get()
            discoverCameras()
            bindCamera()
            loadRecordings()
        }, ContextCompat.getMainExecutor(context))
    }

    @androidx.camera.camera2.interop.ExperimentalCamera2Interop
    private fun discoverCameras() {
        val provider = cameraProvider ?: return

        // Use Camera2 CameraManager to enumerate all cameras with full info
        val cm = context.getSystemService(android.content.Context.CAMERA_SERVICE) as CameraManager
        val allIds = cm.cameraIdList

        Log.d("CameraIMU", "Camera2 IDs: ${allIds.toList()}")

        // Also get CameraX's available cameras for binding
        val cameraXInfos = provider.availableCameraInfos
        val cameraXBackIds = mutableSetOf<String>()
        for (info in cameraXInfos) {
            try {
                val c2info = Camera2CameraInfo.from(info)
                if (info.lensFacing == CameraSelector.LENS_FACING_BACK) {
                    cameraXBackIds.add(c2info.cameraId)
                }
            } catch (_: Exception) {}
        }

        Log.d("CameraIMU", "CameraX back camera IDs: $cameraXBackIds")

        val lenses = mutableListOf<CameraLens>()

        for (cameraId in allIds) {
            val chars = cm.getCameraCharacteristics(cameraId)
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing != CameraMetadata.LENS_FACING_BACK) continue

            // Check if this camera supports video (has BACKWARD_COMPATIBLE capability)
            val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?: continue
            val supportsVideo = capabilities.contains(
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
            )
            if (!supportsVideo) continue

            // Only include cameras that CameraX can bind to
            if (cameraId !in cameraXBackIds) {
                Log.d("CameraIMU", "Camera $cameraId: not in CameraX, skipping")
                continue
            }

            val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val focalLength = focalLengths?.firstOrNull() ?: 0f

            // Classify by focal length relative to a "normal" ~4-5mm phone wide lens
            val type = when {
                focalLength < 2.5f -> LensType.ULTRA_WIDE
                focalLength < 7.0f -> LensType.WIDE
                else -> LensType.TELEPHOTO
            }

            val label = when (type) {
                LensType.ULTRA_WIDE -> "0.5"
                LensType.WIDE -> "1x"
                LensType.TELEPHOTO -> "3x"
            }

            Log.d("CameraIMU", "Camera $cameraId: focal=$focalLength type=$type label=$label")

            val selector = CameraSelector.Builder()
                .addCameraFilter { cameras ->
                    cameras.filter {
                        try {
                            Camera2CameraInfo.from(it).cameraId == cameraId
                        } catch (_: Exception) {
                            false
                        }
                    }
                }
                .build()

            lenses.add(CameraLens(selector, label, type, focalLength))
        }

        // Sort by focal length: ultra-wide → wide → telephoto
        lenses.sortBy { it.focalLength }

        // If multiple cameras share the same label, disambiguate
        val labelCounts = lenses.groupBy { it.label }
        for ((label, group) in labelCounts) {
            if (group.size > 1) {
                group.forEachIndexed { i, lens ->
                    val idx = lenses.indexOf(lens)
                    lenses[idx] = lens.copy(label = "${label.removeSuffix("x")}${('a' + i)}")
                }
            }
        }

        Log.d("CameraIMU", "Final lenses: ${lenses.map { "${it.label} (${it.focalLength}mm)" }}")

        // Default to ultra-wide, fallback to wide, fallback to first
        val defaultIndex = lenses.indexOfFirst { it.type == LensType.ULTRA_WIDE }
            .takeIf { it >= 0 }
            ?: lenses.indexOfFirst { it.type == LensType.WIDE }.takeIf { it >= 0 }
            ?: 0

        _availableLenses.value = lenses
        _currentLensIndex.value = defaultIndex
    }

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

        val selector = lenses[_currentLensIndex.value].cameraSelector
        try {
            camera = provider.bindToLifecycle(owner, selector, preview, videoCapture)
            Log.d("CameraIMU", "Bound camera index=${_currentLensIndex.value} label=${lenses[_currentLensIndex.value].label}")
        } catch (e: Exception) {
            Log.e("CameraIMU", "Failed to bind camera ${lenses[_currentLensIndex.value].label}: ${e.message}")
            // Fallback: try default back camera
            try {
                camera = provider.bindToLifecycle(
                    owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture
                )
                Log.d("CameraIMU", "Fell back to default back camera")
            } catch (e2: Exception) {
                Log.e("CameraIMU", "Failed to bind fallback camera: ${e2.message}")
            }
        }
    }

    fun switchCamera(index: Int) {
        if (index == _currentLensIndex.value) return
        if (_isRecording.value) return
        _currentLensIndex.value = index
        bindCamera()
    }

    fun toggleRecording() {
        if (_isRecording.value) stopRecording() else startRecording()
    }

    @androidx.annotation.OptIn(androidx.camera.video.ExperimentalPersistentRecording::class)
    private fun startRecording() {
        val vc = videoCapture ?: return

        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH-mm-ss'Z'", Locale.US).format(Date())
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
        activeRecording = vc.output
            .prepareRecording(context, outputOptions)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(context)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    if (event.hasError()) {
                        videoFile.delete()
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
    }

    private fun stopRecording() {
        durationTimer?.cancel()
        durationTimer = null

        activeRecording?.stop()
        activeRecording = null

        val samples = sensorCollector.stop()

        // Write CSV
        currentCsvFile?.let { csvFile ->
            currentAnchor?.let { anchor ->
                writeCSV(samples, anchor, csvFile)
            }
        }

        // Add to recordings list
        val videoFile = currentVideoFile
        val csvFile = currentCsvFile
        if (videoFile != null && csvFile != null) {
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

    private fun writeCSV(samples: List<IMUSample>, anchor: SyncAnchor, file: File) {
        file.bufferedWriter().use { writer ->
            writer.write(anchor.csvHeader())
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
        recording.videoFile.delete()
        recording.csvFile.delete()
        _recordings.value = _recordings.value.filter { it.id != recording.id }
    }

    private fun recordingsDir(): File {
        val dir = File(context.getExternalFilesDir(null), "Recordings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }
}
