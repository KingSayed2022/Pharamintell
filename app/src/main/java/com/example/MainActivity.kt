package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.apqr.ui.PharmaQlinesApp
import com.example.apqr.ui.theme.PharmaQlinesTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PharmaQlinesTheme {
                PharmaQlinesApp()
            }
        }
    }
}
