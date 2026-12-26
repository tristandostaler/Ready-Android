package com.example

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.data.repository.PhoneDataSummary
import com.example.ui.screens.PhoneTransferDialogs
import com.example.ui.screens.PhoneTransferState
import com.example.ui.theme.FieldsteadTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhoneTransferDialogTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun unsyncedChangesMustBeAcceptedAndPasswordsMatch() {
        var password: String? = null
        val state = mutableStateOf<PhoneTransferState>(PhoneTransferState.AskExport(PhoneDataSummary(1, 2, 0, 0, 5_000_000, library = 1, hubConnected = true, unsynced = 2)))
        rule.setContent {
            FieldsteadTheme {
                PhoneTransferDialogs(state.value, onExport = { password = it }, onImport = {}, onSync = {}, onCancel = {}, onDismiss = {})
            }
        }
        rule.onNodeWithText("2 changes have not reached the Hub", substring = true).assertExists()
        rule.onNodeWithTag("phone_data_password").performScrollTo().performTextInput("long enough")
        rule.onNodeWithTag("phone_data_password_again").performScrollTo().performTextInput("long enoug")
        rule.onNodeWithTag("phone_data_accept").performScrollTo().performClick()
        rule.onNodeWithTag("phone_data_export_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("phone_data_password_again").performScrollTo().performTextInput("h")
        rule.onNodeWithTag("phone_data_export_confirm").assertIsEnabled()
        rule.onNodeWithTag("phone_data_accept").performScrollTo().performClick()
        rule.onNodeWithTag("phone_data_export_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("phone_data_accept").performScrollTo().performClick()
        rule.onNodeWithTag("phone_data_export_confirm").performClick()
        assertEquals("long enough", password)

        state.value = PhoneTransferState.Running(export = true, step = "Saving", progress = 0.4f)
        rule.onNodeWithText("Saving… 40%").assertExists()
    }
}
