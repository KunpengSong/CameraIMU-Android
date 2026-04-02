package com.example.cameraimu.sensor

import android.util.Log
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

/**
 * CameraX ImageAnalysis.Analyzer that scans for QR codes using ML Kit.
 *
 * Recognized commands:
 *   "CAMERAIMU:START" → onCommand(Command.START)
 *   "CAMERAIMU:STOP"  → onCommand(Command.STOP)
 *
 * Includes cooldown to prevent rapid-fire duplicate detections.
 */
class QrCodeAnalyzer(
    private val onCommand: (Command) -> Unit
) : ImageAnalysis.Analyzer {

    enum class Command { START, STOP }

    companion object {
        private const val TAG = "CameraIMU"
        private const val PREFIX = "CAMERAIMU:"
        private const val COOLDOWN_MS = 2000L // ignore same command for 2 seconds
        private const val SCAN_INTERVAL_MS = 500L // ~2fps scan rate
    }

    private val scanner = BarcodeScanning.getClient()
    private var lastCommandTime = 0L
    private var lastCommand: Command? = null
    private var processing = false
    private var lastScanTime = 0L

    @ExperimentalGetImage
    override fun analyze(imageProxy: ImageProxy) {
        // Throttle to ~5fps to save CPU/battery
        val now = System.currentTimeMillis()
        if (now - lastScanTime < SCAN_INTERVAL_MS) {
            imageProxy.close()
            return
        }

        // Skip if previous frame is still processing
        if (processing) {
            imageProxy.close()
            return
        }

        lastScanTime = now

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        processing = true
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                for (barcode in barcodes) {
                    if (barcode.format != Barcode.FORMAT_QR_CODE) continue
                    val value = barcode.rawValue ?: continue

                    if (!value.startsWith(PREFIX)) continue

                    val commandStr = value.removePrefix(PREFIX).uppercase()
                    val command = when (commandStr) {
                        "START" -> Command.START
                        "STOP" -> Command.STOP
                        else -> {
                            Log.d(TAG, "Unknown QR command: $commandStr")
                            continue
                        }
                    }

                    // Cooldown: don't fire same command repeatedly
                    val now = System.currentTimeMillis()
                    if (command == lastCommand && (now - lastCommandTime) < COOLDOWN_MS) {
                        continue
                    }

                    lastCommand = command
                    lastCommandTime = now
                    Log.i(TAG, "QR command detected: $command")
                    onCommand(command)
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Barcode scan failed: ${e.message}")
            }
            .addOnCompleteListener {
                processing = false
                imageProxy.close()
            }
    }
}
