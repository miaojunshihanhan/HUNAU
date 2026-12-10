package com.campusbox.hunau

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.ui.graphics.Color

private val green = Color(0xff165744)
private val paper = Color(0xfff7f9f5)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = green, surface = paper)) {
                CampusApp()
            }
        }
    }
}



