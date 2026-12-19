package com.aryan.custudentportal

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PortalScreenTransitionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun secureRoutesAreRemovedWithoutWaitingForAnExitAnimation() {
        val route = mutableStateOf("login")
        compose.setContent { PortalScreenTransition(route.value) { Text(it) } }
        compose.onNodeWithText("login").assertExists()
        compose.mainClock.autoAdvance = false
        try {
            // Each switch is checked well before the normal exit fade could end.
            val steps = listOf("sync", "autosync", "resultsync", "home", "login")
            var previous = "login"
            for (next in steps) {
                compose.runOnIdle { route.value = next }
                compose.mainClock.advanceTimeByFrame()
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithText(previous).assertDoesNotExist()
                compose.onNodeWithText(next).assertExists()
                previous = next
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun ordinaryTabsStillKeepTheirOutgoingContentDuringTheFade() {
        val route = mutableStateOf("home")
        compose.setContent { PortalScreenTransition(route.value) { Text(it) } }
        compose.onNodeWithText("home").assertExists()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { route.value = "timetable" }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("home").assertExists()
            compose.onNodeWithText("timetable").assertExists()

            compose.mainClock.advanceTimeBy(1_000)
            compose.onNodeWithText("home").assertDoesNotExist()
            compose.onNodeWithText("timetable").assertExists()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
