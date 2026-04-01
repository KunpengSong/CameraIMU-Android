package com.example.cameraimu.model

import androidx.camera.core.CameraSelector

enum class LensType { ULTRA_WIDE, WIDE, TELEPHOTO }

data class CameraLens(
    val cameraSelector: CameraSelector,
    val label: String,
    val type: LensType,
    val focalLength: Float
)
