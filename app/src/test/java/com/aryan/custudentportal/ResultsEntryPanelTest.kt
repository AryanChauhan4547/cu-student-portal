package com.aryan.custudentportal

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.ResultsEntryPanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResultsEntryPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun unavailablePanelOffersSavedRouteAndOnlyExplicitOfficialStep() {
        val choices = mutableListOf<String>()
        compose.setContent {
            CuTheme(dark = true) { ResultsEntryPanel(true, false,
                onBack = { choices += "saved" }, onShowOfficial = { choices += "official" }) }
        }
        compose.onNodeWithText("CUIMS didn’t confirm a session.").assertExists()
        compose.onNodeWithText("Checking CUIMS for your results…").assertDoesNotExist()
        compose.onNodeWithText("Any previously saved results and CGPA were kept.").assertExists()
        compose.runOnIdle { assertEquals(emptyList<String>(), choices) }
        compose.onNodeWithText("Back to saved results").performClick()
        compose.onNodeWithText("Open official sign-in in app").performClick()
        compose.runOnIdle { assertEquals(listOf("saved", "official"), choices) }
    }

    @Test fun failedFetchAfterVerificationDoesNotTellStudentThatSignInFailed() {
        compose.setContent { CuTheme(dark = true) { ResultsEntryPanel(true, true, {}, {}) } }
        compose.onNodeWithText("CUIMS couldn’t finish refreshing results.").assertExists()
        compose.onNodeWithText("CUIMS didn’t confirm a session.").assertDoesNotExist()
    }
}
