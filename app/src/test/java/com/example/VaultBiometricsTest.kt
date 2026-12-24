package com.example

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.data.remote.ReadyApiException
import com.example.data.repository.VaultState
import com.example.security.VaultPasswordKeeper
import com.example.ui.screens.VaultScreen
import com.example.ui.theme.FieldsteadTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unlocking the vault with a saved password. The system's biometric check itself needs a real phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h900dp")
class VaultBiometricsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(VaultState(savedCount = 1))
    private var hubPassword = "correct horse"
    private val tried = mutableListOf<String>()
    private val keeper = object : VaultPasswordKeeper {
        var kept: String? = null
        var enrolled = true
        var cancel = false
        override fun available() = enrolled
        override fun hasPassword() = kept != null
        override suspend fun save(password: String): Result<Unit?> = Result.success(if (cancel) null else Unit.also { kept = password })
        override suspend fun read(): Result<String?> = Result.success(if (cancel) null else kept)
        override fun forget() { kept = null }
    }

    private fun show() = compose.setContent {
        FieldsteadTheme {
            VaultScreen(
                state = state, documentNames = emptyMap(), hubConnected = true,
                onUnlock = { p ->
                    tried += p
                    if (p == hubPassword) { state = state.copy(unlocked = true, withHub = true); Result.success(Unit) }
                    else Result.failure(ReadyApiException("Wrong vault password", 401, "VAULT_PASSWORD"))
                },
                onLock = { state = state.copy(unlocked = false) }, onReload = {}, onKeep = {}, onCancelKeep = {}, onForget = {},
                onOpen = { Result.failure(IllegalStateException()) }, onCloseFile = {}, onExport = {}, onCarryOver = { Result.success(Unit) },
                onDropEarlier = {}, onToast = {}, onBack = {}, passwordKeeper = keeper
            )
        }
    }

    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun type(password: String) { compose.onNodeWithTag("vault_password").performTextInput(password); tap("vault_submit") }

    @Test
    fun theSavedPasswordUnlocksUntilItIsErased() {
        show()
        compose.onNodeWithTag("vault_biometrics").assertDoesNotExist()
        tap("vault_keep_password")
        type("correct horse")
        assertEquals("correct horse", keeper.kept)
        tap("vault_lock")
        tap("vault_biometrics")
        assertEquals(listOf("correct horse", "correct horse"), tried)
        compose.onNodeWithText("Stop unlocking with biometrics").performClick()
        assertNull(keeper.kept)
        tap("vault_lock")
        compose.onNodeWithTag("vault_biometrics").assertDoesNotExist()
    }

    @Test
    fun openingThePageAsksOnceByItself() {
        keeper.kept = "correct horse"
        show()
        compose.waitForIdle()
        assertEquals(listOf("correct horse"), tried)
        tap("vault_lock")
        assertEquals(1, tried.size)
        compose.onNodeWithTag("vault_biometrics").assertIsDisplayed()
    }

    @Test
    fun nothingIsKeptUnlessAsked() {
        show()
        type("correct horse")
        assertNull(keeper.kept)
    }

    @Test
    fun aWrongPasswordIsNotKept() {
        show()
        tap("vault_keep_password")
        type("wrong")
        assertNull(keeper.kept)
    }

    @Test
    fun aPasswordChangedOnTheHubIsTriedOnceThenErased() {
        keeper.kept = "correct horse"
        hubPassword = "new password"
        show()
        compose.waitForIdle()
        compose.onNodeWithText("The vault password has changed. Enter the new one.").assertIsDisplayed()
        compose.onNodeWithTag("vault_biometrics").assertDoesNotExist()
        assertEquals(1, tried.size)
    }

    @Test
    fun cancellingTheCheckSendsNothingAndKeepsThePassword() {
        keeper.kept = "correct horse"
        keeper.cancel = true
        show()
        tap("vault_biometrics")
        assertEquals(0, tried.size)
        compose.onNodeWithTag("vault_biometrics").assertIsDisplayed()
    }

    @Test
    fun noChoiceWithoutAFingerprintOrFace() {
        keeper.enrolled = false
        show()
        compose.onNodeWithTag("vault_keep_password").assertDoesNotExist()
    }
}
