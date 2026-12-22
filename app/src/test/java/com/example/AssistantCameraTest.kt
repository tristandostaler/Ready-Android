package com.example

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AiConfig
import com.example.data.local.ServerConfig
import com.example.data.model.HubAiStatus
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.screens.AssistantScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** The assistant's camera button asks for the camera permission first; opening the camera without it crashes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantCameraTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val launched = mutableListOf<String>()

    /** Behaves like Android: the camera app can't be opened while the declared CAMERA permission isn't granted. */
    private inner class FakePhone(val userAllows: Boolean, val hasCameraApp: Boolean = true) : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                when (contract) {
                    is ActivityResultContracts.RequestPermission -> {
                        launched += "permission"
                        if (userAllows) shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
                        dispatchResult(requestCode, userAllows)
                    }
                    is ActivityResultContracts.TakePicturePreview -> {
                        if (app.checkSelfPermission(Manifest.permission.CAMERA) != 0) throw SecurityException("Permission Denial: CAMERA")
                        if (!hasCameraApp) throw ActivityNotFoundException()
                        launched += "camera"
                        dispatchResult(requestCode, Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
                    }
                }
            }
        }
    }

    private fun tapCamera(phone: FakePhone) {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides phone) {
                AssistantScreen(
                    aiConfig = AiConfig(localBaseUrl = "http://localhost:11434", localModel = "m"),
                    serverConfig = ServerConfig(), hubAiStatus = HubAiStatus(), syncStatus = SyncStatusSnapshot(),
                    chats = emptyList(), activeChatId = null, messages = emptyList(),
                    liveTurn = null, liveTurnsByChat = emptyMap(), initialPrompt = null,
                    onConsumeInitialPrompt = {}, onBack = {}, onOpenSettings = {}, onOpenConflicts = {},
                    onSendMessage = { _, _ -> }, onReplaceMessage = { _, _, _ -> }, onStopStream = {}, onNewChat = {}, onSelectChat = {},
                    onDeleteChat = {}, onUndoBatch = {}
                )
            }
        }
        compose.onNodeWithTag("assistant_camera_button").performClick()
        compose.waitForIdle()
    }

    @Test
    fun asksForPermissionThenOpensTheCamera() {
        tapCamera(FakePhone(userAllows = true))
        assertEquals(listOf("permission", "camera"), launched)
    }

    @Test
    fun opensTheCameraDirectlyOnceAllowed() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        tapCamera(FakePhone(userAllows = true))
        assertEquals(listOf("camera"), launched)
    }

    @Test
    fun explainsWhenPermissionIsRefused() {
        tapCamera(FakePhone(userAllows = false))
        assertEquals(listOf("permission"), launched)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("allow the camera"))
    }

    @Test
    fun explainsWhenThereIsNoCameraApp() {
        tapCamera(FakePhone(userAllows = true, hasCameraApp = false))
        assertTrue(ShadowToast.getTextOfLatestToast().contains("No camera app"))
    }
}
