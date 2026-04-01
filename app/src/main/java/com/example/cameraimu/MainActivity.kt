package com.example.cameraimu

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.cameraimu.ui.CameraScreen
import com.example.cameraimu.ui.theme.CameraIMUTheme
import com.example.cameraimu.viewmodel.RecordingViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: RecordingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CameraIMUTheme {
                CameraScreen(viewModel = viewModel)
            }
        }
    }
}
