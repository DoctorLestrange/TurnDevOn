package com.doctorlestrange.turndevon

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.doctorlestrange.turndevon.data.AndroidDeveloperOptionsGateway
import com.doctorlestrange.turndevon.ui.DevModeScreen
import com.doctorlestrange.turndevon.ui.DevModeViewModel
import com.doctorlestrange.turndevon.ui.theme.DevModeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            DevModeTheme {
                val factory = remember {
                    DevModeViewModel.Factory {
                        AndroidDeveloperOptionsGateway(applicationContext)
                    }
                }
                val viewModel: DevModeViewModel = viewModel(factory = factory)
                DevModeScreen(viewModel = viewModel)
            }
        }
    }
}
