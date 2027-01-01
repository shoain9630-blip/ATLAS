package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.core.security.CrashRecoveryManager
import com.example.core.security.configureAppCheck
import com.example.ui.AtlasApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 0: Install crash recovery breadcrumb recorder (chained with default handler)
        CrashRecoveryManager.install(this)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        // STEP 2: Enable Edge-to-Edge and render ATLAS CORE
        enableEdgeToEdge()
        setContent {
            AtlasApp()
        }
    }
}
