package com.example.cameraimu.ui

import android.Manifest
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.cameraimu.viewmodel.RecordingViewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState

@OptIn(
    ExperimentalPermissionsApi::class,
    androidx.camera.camera2.interop.ExperimentalCamera2Interop::class
)
@Composable
fun CameraScreen(viewModel: RecordingViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val isRecording by viewModel.isRecording.collectAsState()
    val duration by viewModel.recordingDuration.collectAsState()
    val lenses by viewModel.availableLenses.collectAsState()
    val currentLensIndex by viewModel.currentLensIndex.collectAsState()
    val sampleCount by viewModel.sampleCount.collectAsState()

    var showRecordings by remember { mutableStateOf(false) }

    val permissionsState = rememberMultiplePermissionsState(
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    )

    LaunchedEffect(Unit) {
        permissionsState.launchMultiplePermissionRequest()
    }

    val allGranted = permissionsState.permissions.all { it.status.isGranted }

    LaunchedEffect(allGranted) {
        if (allGranted) {
            viewModel.initialize(lifecycleOwner)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Camera preview
        if (allGranted) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        viewModel.setSurfaceProvider(surfaceProvider)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Top gradient
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent)
                    )
                )
        )

        // Bottom gradient
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))
                    )
                )
        )

        // UI overlay
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar
            TopBar(
                isRecording = isRecording,
                duration = duration,
                onRecordingsClick = { showRecordings = true }
            )

            Spacer(modifier = Modifier.weight(1f))

            // Recording info panel
            AnimatedVisibility(
                visible = isRecording,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut()
            ) {
                RecordingInfoPanel(
                    sampleCount = sampleCount,
                    lensLabel = if (lenses.isNotEmpty()) lenses[currentLensIndex].label else "--"
                )
            }

            if (isRecording) Spacer(modifier = Modifier.height(20.dp))

            // Lens picker
            if (lenses.size > 1) {
                LensPicker(
                    lenses = lenses.map { it.label },
                    selectedIndex = currentLensIndex,
                    enabled = !isRecording,
                    onSelect = { viewModel.switchCamera(it) }
                )
                Spacer(modifier = Modifier.height(24.dp))
            }

            // Record button
            RecordButton(
                isRecording = isRecording,
                onClick = { viewModel.toggleRecording() }
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = if (isRecording) "Recording" else "Ready",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    // Recordings sheet
    if (showRecordings) {
        RecordingsScreen(
            viewModel = viewModel,
            onDismiss = { showRecordings = false }
        )
    }
}

@Composable
private fun TopBar(
    isRecording: Boolean,
    duration: Double,
    onRecordingsClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Duration badge
        if (isRecording) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.15f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.FiberManualRecord,
                    contentDescription = null,
                    tint = Color.Red,
                    modifier = Modifier.size(10.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatDuration(duration),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
            }
        } else {
            Spacer(modifier = Modifier.width(1.dp))
        }

        // Recordings button
        IconButton(
            onClick = onRecordingsClick,
            enabled = !isRecording
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = "Recordings",
                tint = Color.White.copy(alpha = if (isRecording) 0.4f else 1f),
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun RecordingInfoPanel(sampleCount: Int, lensLabel: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.15f))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        InfoItem(label = "IMU", value = "$sampleCount")
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .width(1.dp)
                .height(28.dp)
                .background(Color.White.copy(alpha = 0.2f))
        )
        InfoItem(label = "Lens", value = lensLabel)
    }
}

@Composable
private fun InfoItem(label: String, value: String) {
    Column {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = value,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun LensPicker(
    lenses: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.3f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        lenses.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) Color.White.copy(alpha = 0.2f) else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = when {
                        !enabled -> Color.White.copy(alpha = 0.4f)
                        isSelected -> Color.Yellow
                        else -> Color.White.copy(alpha = 0.7f)
                    },
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun RecordButton(isRecording: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = if (isPressed) 0.9f else 1.0f

    Box(
        modifier = Modifier
            .scale(scale)
            .size(76.dp)
            .clip(CircleShape)
            .clickable(interactionSource = interactionSource, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        // Outer ring
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(Color.Transparent)
                .then(
                    Modifier.background(
                        color = Color.Transparent,
                        shape = CircleShape
                    )
                )
        ) {
            // White ring border
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(Color.Transparent)
                ) {
                    // Inner shape
                    if (isRecording) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Red)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(Color.Red)
                        )
                    }
                }
            }
        }
    }
}

private fun formatDuration(duration: Double): String {
    val totalSeconds = duration.toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    val tenths = ((duration * 10) % 10).toInt()
    return "%02d:%02d.%d".format(minutes, seconds, tenths)
}
