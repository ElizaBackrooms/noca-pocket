package com.nocapocket.android

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.nocapocket.android.ui.NocaApp
import com.nocapocket.android.ui.NocaPocketTheme
import com.nocapocket.android.ui.NocaViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: NocaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.refreshAccessibilityStatus()
        setContent {
            NocaPocketTheme {
                NocaApp(
                    viewModel = viewModel,
                    onScreenSecurityChanged = { secure ->
                        if (secure) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAccessibilityStatus()
    }
}
