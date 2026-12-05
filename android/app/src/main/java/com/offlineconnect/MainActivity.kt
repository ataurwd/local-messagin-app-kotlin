package com.offlineconnect

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.offlineconnect.presentation.navigation.OfflineConnectAppRoot
import com.offlineconnect.worker.MessageSyncWorker
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MessageSyncWorker.schedulePeriodic(applicationContext)
        setContent {
            OfflineConnectAppRoot()
        }
    }
}
