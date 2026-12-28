package com.laradroid.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.laradroid.app.ui.AppViewModel
import com.laradroid.app.ui.LaraDroidApp
import com.laradroid.app.ui.LaraDroidTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LaraDroidTheme {
                LaraDroidApp(viewModel)
            }
        }
    }
}
