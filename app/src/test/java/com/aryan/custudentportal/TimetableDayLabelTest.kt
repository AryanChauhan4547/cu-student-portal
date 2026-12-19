package com.aryan.custudentportal

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Repo
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedSlot
import com.aryan.custudentportal.ui.AppViewModel
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.TimetableScreen
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Uses the real import, Room, ViewModel and screen with an injected synthetic weekday. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp", application = Application::class)
class TimetableDayLabelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val repo get() = Repo(PortalDb.get(app))
    private val saturday = LocalDate.of(2026, 12, 19)
    private lateinit var originalLocale: Locale

    @Before fun seedCalendar() {
        originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        runBlocking {
            repo.clearAll()
            val slots = listOf(
                ParsedSlot(1, 540, 590, "Data Structures", "Block-A-100", "", "", "Lecture"),
                ParsedSlot(1, 600, 650, "Operating Systems", "Block-A-101", "", "", "Lecture"),
                ParsedSlot(6, 660, 710, "Saturday Studio", "Block-A-106", "", "", "Practical")
            )
            assertEquals(3, repo.importParsed(ParseResult(slots = slots), ImportSource.CUIMS_AUTO))
        }
    }

    @After fun cleanCalendar() {
        try { runBlocking { repo.clearAll() } } finally { Locale.setDefault(originalLocale) }
    }

    private fun showSchedule(today: LocalDate) {
        val vm = AppViewModel(app)
        compose.setContent { CuTheme(dark = true) { TimetableScreen(vm, today) {} } }
        compose.waitUntil(timeoutMillis = 15_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.slots.value.size == 3 && vm.summaries.value.size == 3
        }
        compose.waitForIdle()
    }

    @Test fun showsTodayOnlyForTheActualSelectedWeekdayAndDoesNotInventEmptyDayClasses() {
        val originalSlots = runBlocking { repo.slots.first() }
        showSchedule(saturday)
        compose.onNodeWithText("Today, December 19").assertIsDisplayed()
        compose.onNodeWithText("TODAY").assertIsDisplayed()
        compose.onNodeWithText("Saturday Studio").assertIsDisplayed()
        compose.onNodeWithText("Data Structures").assertDoesNotExist()

        compose.onNodeWithText("Mon").performClick()
        compose.onNodeWithText("Data Structures").assertIsDisplayed()
        compose.onNodeWithText("Operating Systems").assertIsDisplayed()
        compose.onNodeWithText("Block-A-100").assertIsDisplayed()
        compose.onNodeWithText("Monday").assertIsDisplayed()
        compose.onNodeWithText("TODAY").assertDoesNotExist()
        compose.onNodeWithText("Today, December 19").assertDoesNotExist()
        compose.onNodeWithText("Saturday Studio").assertDoesNotExist()

        compose.onNodeWithText("Tue").performClick()
        compose.onNodeWithText("Tuesday").assertIsDisplayed()
        compose.onNodeWithText("0 classes scheduled", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Is din koi class nahi").assertIsDisplayed()
        compose.onNodeWithText("TODAY").assertDoesNotExist()
        compose.onNodeWithText("Data Structures").assertDoesNotExist()
        compose.onNodeWithText("Saturday Studio").assertDoesNotExist()
        assertEquals(originalSlots, runBlocking { repo.slots.first() })
    }

    @Test fun sundayKeepsExistingSaturdayPreviewWithoutCallingItToday() {
        showSchedule(saturday.plusDays(1))
        compose.onNodeWithText("Saturday Studio").assertIsDisplayed()
        compose.onNodeWithText("Saturday").assertIsDisplayed()
        compose.onNodeWithText("TODAY").assertDoesNotExist()
        compose.onNodeWithText("Today, December 20").assertDoesNotExist()
    }
}
