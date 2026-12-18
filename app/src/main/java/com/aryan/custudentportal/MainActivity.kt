package com.aryan.custudentportal

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aryan.custudentportal.ui.*

class CuApp : Application()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AppViewModel = viewModel()
            val profile by vm.profile.collectAsState()
            CuTheme(dark = profile.darkTheme) {
                AppRoot(vm)
            }
        }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

@Composable
fun AppRoot(vm: AppViewModel) {
    val profile by vm.profile.collectAsState()
    var route by remember { mutableStateOf<String?>(null) }
    val message by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(profile.loggedIn, route) {
        if (route == null) route = if (profile.loggedIn) "home" else "login"
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.clearToast() }
    }
    val current = route ?: "login"
    val tabs = listOf(
        Tab("marks", "Marks", Icons.Outlined.DonutLarge),
        Tab("home", "Home", Icons.Filled.Home),
        Tab("timetable", "TimeTable", Icons.Outlined.CalendarMonth),
        Tab("result", "Result", Icons.Outlined.BarChart)
    )
    val isTab = tabs.any { it.route == current }
    BackHandler(enabled = !isTab && current != "login") { route = "home" }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (current != "login") {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEach { tab ->
                            val selected = current == tab.route
                            val scale by animateFloatAsState(if (selected) 1.08f else 1f, spring(), label = "tab")
                            Row(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable {
                                        if (!selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        route = tab.route
                                    }
                                    .padding(horizontal = if (selected) 18.dp else 14.dp, vertical = 12.dp)
                                    .semantics { contentDescription = tab.label },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(tab.icon, tab.label, Modifier.size(24.dp).scale(scale),
                                    tint = if (selected) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant)
                                AnimatedVisibility(selected) {
                                    Text("  ${tab.label}", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)) {
            AnimatedContent(current, transitionSpec = {
                fadeIn() + slideInHorizontally { it / 12 } togetherWith fadeOut()
            }, label = "screen") { r ->
                when {
                    r == "login" -> LoginScreen(vm, onCuimsLogin = { route = "sync" }, onEnter = { route = "home" })
                    r == "home" -> HomeScreen(vm) { route = it }
                    r == "timetable" -> TimetableScreen(vm) { route = it }
                    r == "marks" -> MarksScreen(vm) { route = it }
                    r == "result" -> ResultScreen(vm) { route = it }
                    r == "sync" -> CuimsSyncScreen(vm, back = { route = if (profile.loggedIn) "home" else "login" }) { route = it }
                    r == "prediction" -> PredictionScreen(vm) { route = "home" }
                    r == "subjects" -> SubjectsScreen(vm, back = { route = "home" }) { route = it }
                    r.startsWith("subject:") -> SubjectDetailScreen(vm, r.removePrefix("subject:").toLongOrNull() ?: 0) { route = "home" }
                    r.startsWith("module:") -> ModuleScreen(vm, r.removePrefix("module:")) { route = "home" }
                    r == "idcard" -> IdCardScreen(vm) { route = "home" }
                    r == "settings" -> SettingsScreen(vm, back = { route = "home" }) { route = it }
                    r == "more" -> MoreScreen(vm, back = { route = "home" }) { route = it }
                    else -> HomeScreen(vm) { route = it }
                }
            }
        }
    }
}
