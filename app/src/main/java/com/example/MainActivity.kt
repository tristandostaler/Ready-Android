package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.notifications.ReadyReminderScheduler
import com.example.ui.FieldsteadApp
import com.example.ui.FieldsteadViewModel
import com.example.ui.theme.FieldsteadTheme

class MainActivity : FragmentActivity() {
    private val pendingRouteState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ReadyReminderScheduler.ensureChannel(applicationContext)
        extractRoute(intent)

        val db = FieldsteadDatabase.getInstance(applicationContext)
        val themePreferences = ThemePreferences(applicationContext)
        val repository = FieldsteadRepository(
            context = applicationContext,
            database = db,
            guideDao = db.survivalGuideDao(),
            recordDao = db.readyRecordDao(),
            mutationDao = db.pendingMutationDao(),
            conflictDao = db.syncConflictDao(),
            snapshotDao = db.cachedSnapshotDao(),
            aiDao = db.readyAiDao(),
            historyDao = db.recordHistoryDao(),
            docAttachmentDao = db.documentAttachmentDao(),
            themePreferences = themePreferences
        )
        val factory = FieldsteadViewModel.Factory(repository, themePreferences)

        setContent {
            val viewModel: FieldsteadViewModel = viewModel(factory = factory)
            val customizeSettings by viewModel.customizeSettings.collectAsStateWithLifecycle()
            val pendingRoute by pendingRouteState
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val isDarkMode = when (customizeSettings.themeMode) {
                com.example.data.local.ThemeMode.DARK -> true
                com.example.data.local.ThemeMode.LIGHT -> false
                com.example.data.local.ThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(isDarkMode) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkMode) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkMode) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            FieldsteadTheme(darkTheme = isDarkMode, accent = customizeSettings.accent) {
                FieldsteadApp(
                    viewModel = viewModel,
                    pendingRoute = pendingRoute,
                    onConsumePendingRoute = { pendingRouteState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractRoute(intent)
    }

    private fun extractRoute(intent: Intent?) {
        val route = intent?.getStringExtra(ReadyReminderScheduler.EXTRA_START_ROUTE)?.trim()
        if (!route.isNullOrBlank()) {
            pendingRouteState.value = route
        }
    }
}
