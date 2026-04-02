package com.example.cameraimu.model

import androidx.camera.core.CameraSelector

enum class LensType { ULTRA_WIDE, WIDE, TELEPHOTO, MACRO, OTHER }

data class CameraLens(
    val cameraSelector: CameraSelector,
    val cameraId: String,
    val label: String,
    val type: LensType,
    val focalLength: Float,
    val megapixels: Float = 0f,
    val verified: Boolean = false  // true after successfully binding
)
