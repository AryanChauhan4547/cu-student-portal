package com.aryan.custudentportal

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.util.concurrent.ConcurrentHashMap
import org.junit.Assert.assertEquals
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
        val composedRoutes = ConcurrentHashMap.newKeySet<String>()
        compose.setContent { TrackedTransition(route.value, composedRoutes) }
        compose.onNodeWithText("login").assertExists()
        compose.mainClock.autoAdvance = false
        try {
            // Each switch is checked well before the normal exit fade could end.
            val steps = listOf("sync", "autosync", "resultsync", "home", "login")
            var previous = "login"
            for (next in steps) {
                switchRoute(route, next, composedRoutes)
                compose.onNodeWithText(previous).assertDoesNotExist()
                compose.onNodeWithText(next).assertExists()
                // A screen hidden from accessibility could still own a WebView.
                compose.runOnIdle { assertEquals(setOf(next), composedRoutes) }
                previous = next
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun ordinaryTabsStillKeepTheirOutgoingContentDuringTheFade() {
        val route = mutableStateOf("home")
        val composedRoutes = ConcurrentHashMap.newKeySet<String>()
        compose.setContent { TrackedTransition(route.value, composedRoutes) }
        compose.onNodeWithText("home").assertExists()
        compose.mainClock.autoAdvance = false
        try {
            switchRoute(route, "timetable", composedRoutes)
            compose.runOnIdle { assertEquals(setOf("home", "timetable"), composedRoutes) }
            compose.onNodeWithText("home").assertExists()
            compose.onNodeWithText("timetable").assertExists()

            compose.mainClock.advanceTimeBy(1_000)
            compose.onNodeWithText("home").assertDoesNotExist()
            compose.onNodeWithText("timetable").assertExists()
            compose.runOnIdle { assertEquals(setOf("timetable"), composedRoutes) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun switchRoute(route: MutableState<String>, target: String, composedRoutes: Set<String>) {
        compose.runOnIdle {
            // Deliver the change to the recomposer without awaiting Android's next global snapshot.
            Snapshot.withMutableSnapshot { route.value = target }
        }
        // Wait for the target composition, not completion of the exit animation.
        // This cap is substantially shorter than the regular tab's exit fade.
        compose.mainClock.advanceTimeUntil(timeoutMillis = 80) { target in composedRoutes }
    }

    @Composable
    private fun TrackedTransition(route: String, composedRoutes: MutableSet<String>) {
        PortalScreenTransition(route) { screen ->
            DisposableEffect(screen) {
                composedRoutes.add(screen)
                onDispose { composedRoutes.remove(screen) }
            }
            Text(screen)
        }
    }
}
