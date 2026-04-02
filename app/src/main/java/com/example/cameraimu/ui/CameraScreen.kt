package com.example.cameraimu.ui

import android.Manifest
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.QrCodeScanner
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
    val errorMessage by viewModel.errorMessage.collectAsState()
    val sensorStatus by viewModel.sensorCollector.sensorStatus.collectAsState()
    val lastQrEvent by viewModel.lastQrEvent.collectAsState()

    var showRecordings by remember { mutableStateOf(false) }

    val permissionsState = rememberMultiplePermissionsState(
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    )

    LaunchedEffect(Unit) {
        permissionsState.launchMultiplePermissionRequest()
    }

    // Camera is required; audio is nice-to-have (recording works without it)
    val cameraGranted = permissionsState.permissions
        .firstOrNull { it.permission == Manifest.permission.CAMERA }
        ?.status?.isGranted == true

    LaunchedEffect(cameraGranted) {
        if (cameraGranted) {
            viewModel.initialize(lifecycleOwner)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Camera preview
        if (cameraGranted) {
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
                    lensLabel = lenses.getOrNull(currentLensIndex)?.label ?: "--"
                )
            }

            if (isRecording) Spacer(modifier = Modifier.height(20.dp))

            // Sensor status warning
            if (sensorStatus.startsWith("Missing")) {
                Text(
                    text = sensorStatus,
                    color = Color.Yellow.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.4f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Lens picker — show even with 1 camera so user sees which lens is active
            if (lenses.isNotEmpty()) {
                LensPicker(
                    lenses = lenses.map { it.label },
                    selectedIndex = currentLensIndex,
                    enabled = !isRecording && lenses.size > 1,
                    onSelect = { viewModel.switchCamera(it) }
                )
                Spacer(modifier = Modifier.height(24.dp))
            }

            // QR scan status indicator
            QrStatusIndicator(
                isRecording = isRecording,
                lastQrEvent = lastQrEvent
            )

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    // Error snackbar
    errorMessage?.let { msg ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFB00020))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .clickable { viewModel.clearError() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = msg,
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "OK",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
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
private fun QrStatusIndicator(isRecording: Boolean, lastQrEvent: String?) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (isRecording) {
            // Recording indicator — red pulsing dot + text
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Red.copy(alpha = 0.8f))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
                Text(
                    text = "REC",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Show STOP QR to end",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp
            )
        } else {
            // Waiting for QR — scanning animation
            Icon(
                Icons.Default.QrCodeScanner,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Show START QR to begin",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Last QR event feedback
        lastQrEvent?.let { event ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = event,
                color = Color.Green.copy(alpha = 0.8f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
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
