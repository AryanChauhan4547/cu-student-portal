package com.aryan.custudentportal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aryan.custudentportal.security.AttemptPolicy

@Composable
fun CuLogo(size: Int = 76) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)).background(Palette.BrandRed),
        contentAlignment = Alignment.Center) {
        Text("CU", color = Color.White, fontSize = (size / 2.5).sp, fontWeight = FontWeight.Bold, fontFamily = Inter)
    }
}

@Composable
private fun PinDots(entered: Int, total: Int = 6) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(total) { i ->
            Box(Modifier.size(14.dp).clip(CircleShape)
                .background(if (i < entered) Palette.BrandRedBright else Color.Transparent)
                .border(1.5.dp, if (i < entered) Palette.BrandRedBright else MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
        }
    }
}

@Composable
private fun PinPad(onDigit: (String) -> Unit, onBackspace: () -> Unit, onBiometric: (() -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                row.forEach { d -> PinKey(d) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit(d) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBiometric != null) {
                Box(Modifier.size(72.dp).clip(CircleShape).clickable { onBiometric() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Fingerprint, "Biometric unlock", Modifier.size(34.dp), tint = Palette.BrandRedBright)
                }
            } else Spacer(Modifier.size(72.dp))
            PinKey("0") { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit("0") }
            Box(Modifier.size(72.dp).clip(CircleShape).clickable { onBackspace() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Backspace, "Delete", Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PinKey(digit: String, onClick: () -> Unit) {
    Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface)
        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center) {
        Text(digit, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, fontFamily = Inter)
    }
}

/**
 * App lock screen. PIN entry auto-submits at 4-6 digits via [onSubmit] returning
 * via callback state from caller; caller handles verify/wipe.
 */
@Composable
fun LockScreen(
    pinLength: Int = 4,
    failedAttempts: Int,
    error: String?,
    biometricAvailable: Boolean,
    onBiometric: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(Palette.Ink).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        CuLogo()
        Spacer(Modifier.height(22.dp))
        Icon(Icons.Filled.Lock, null, tint = Palette.BrandRedBright, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(10.dp))
        Text("App Locked", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        Spacer(Modifier.height(6.dp))
        Text("Apna PIN dalo", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB8B8B8))
        Spacer(Modifier.height(28.dp))
        PinDots(pin.length, pinLength)
        Spacer(Modifier.height(18.dp))
        when {
            error != null -> Text(error, color = Palette.BrandRedBright,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            AttemptPolicy.showWarning(failedAttempts) -> Text(
                "Warning: ${AttemptPolicy.remaining(failedAttempts)} galat koshish aur, phir saara data wipe ho jayega",
                color = Palette.AmberSoft, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            else -> Text("5 galat PIN par saara local data wipe ho jata hai",
                color = Color(0xFF8A8A8A), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.weight(1f))
        PinPad(
            onDigit = { d ->
                if (pin.length < 6) {
                    pin += d
                    if (pin.length >= pinLength) { val entered = pin; pin = ""; onSubmit(entered) }
                }
            },
            onBackspace = { pin = pin.dropLast(1) },
            onBiometric = if (biometricAvailable) onBiometric else null
        )
        Spacer(Modifier.height(36.dp))
    }
}

/** First-time optional PIN setup prompt. */
@Composable
fun PinSetupScreen(onSetPin: (String) -> Unit, onSkip: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(Palette.Ink).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(40.dp))
        CuLogo()
        Spacer(Modifier.height(22.dp))
        Icon(Icons.Filled.Shield, null, tint = Palette.BrandRedBright, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(10.dp))
        Text(if (confirm == null) "App PIN banao" else "PIN dobara dalo",
            style = MaterialTheme.typography.headlineMedium, color = Color.White)
        Spacer(Modifier.height(8.dp))
        Text("Phone chori ho jaye to koi app nahi khol payega.\n5 galat PIN par saara local data wipe ho jayega.\n4-6 digit ka PIN rakho, phir ✓ dabao.",
            style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB8B8B8), textAlign = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        PinDots(pin.length)
        Spacer(Modifier.height(16.dp))
        if (error != null) Text(error!!, color = Palette.BrandRedBright, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        PinPad(
            onDigit = { d -> if (pin.length < 6) pin += d },
            onBackspace = { pin = pin.dropLast(1) }
        )
        Spacer(Modifier.height(22.dp))
        Button(onClick = {
            when {
                pin.length < 4 -> error = "PIN kam se kam 4 digit ka rakho"
                confirm == null -> { confirm = pin; pin = ""; error = null }
                pin != confirm -> { error = "PIN match nahi hua, dobara try karo"; confirm = null; pin = "" }
                else -> onSetPin(pin)
            }
        }, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(14.dp)) {
            Text(if (confirm == null) "Aage badho" else "PIN set karo", style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = onSkip) { Text("Abhi nahi, baad me Settings se", color = Color(0xFFB8B8B8)) }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
fun RootBlockedScreen() {
    Column(Modifier.fillMaxSize().background(Palette.Ink).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        CuLogo()
        Spacer(Modifier.height(26.dp))
        Icon(Icons.Filled.Shield, null, tint = Palette.BrandRedBright, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(14.dp))
        Text("Rooted device par app nahi chalegi",
            style = MaterialTheme.typography.headlineSmall, color = Color.White, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text("Is phone me root access mila hai. Suraksha ke liye tumhara data yahan nahi dikhaya jayega. " +
            "Data delete nahi hua hai — root hata kar app dobara kholo.",
            style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB8B8B8), textAlign = TextAlign.Center)
    }
}

/** Settings > Security card: PIN set/change/disable, biometric, timeout, screenshot block, wipe. */
@Composable
fun SecuritySettingsCard(vm: AppViewModel, go: (String) -> Unit) {
    val security by vm.security.collectAsState()
    val sec = security ?: return
    var dialog by remember { mutableStateOf<String?>(null) } // set | change | disable | wipe
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    PortalCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Shield, null, tint = Palette.BrandRedBright)
            Spacer(Modifier.width(10.dp))
            Text("Security", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(6.dp))
        Text("App PIN lock: phone chori ho jaye to koi app nahi khol payega. " +
            "5 galat PIN par saara local data wipe ho jayega. Rooted phone par app data nahi dikhayegi.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("App PIN lock", style = MaterialTheme.typography.titleMedium)
                Text(if (sec.pinEnabled) "On — app khulne par PIN lagega" else "Off",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(sec.pinEnabled, { want ->
                currentPin = ""; newPin = ""; error = null
                dialog = if (want) "set" else "disable"
            })
        }
        if (sec.pinEnabled) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { currentPin = ""; newPin = ""; error = null; dialog = "change" },
                Modifier.fillMaxWidth()) { Text("PIN badlo") }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Biometric unlock", style = MaterialTheme.typography.titleMedium)
                    Text("Fingerprint / face se unlock, PIN backup rahega",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(sec.biometricEnabled, { vm.updateSecurity { s -> s.copy(biometricEnabled = it) } })
            }
            Spacer(Modifier.height(12.dp))
            Text("Background ke baad lock", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "Turant", 1 to "1 min", 5 to "5 min", 15 to "15 min").forEach { (min, label) ->
                    FilterChip(selected = sec.lockTimeoutMin == min,
                        onClick = { vm.updateSecurity { s -> s.copy(lockTimeoutMin = min) } },
                        label = { Text(label) })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Poori app me screenshot block", style = MaterialTheme.typography.titleMedium)
                Text("Lock aur login screen par hamesha block rehta hai",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(sec.screenshotBlockAll, { vm.updateSecurity { s -> s.copy(screenshotBlockAll = it) } })
        }
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = { dialog = "wipe" }, Modifier.fillMaxWidth()) {
            Text("Saara local data abhi wipe karo", color = Palette.Red)
        }
    }

    if (dialog != null) {
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = {
                Text(when (dialog) {
                    "set" -> "App PIN banao"; "change" -> "PIN badlo"
                    "disable" -> "PIN lock band karo"; else -> "Data wipe karo?"
                })
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (dialog) {
                        "set" -> {
                            Text("4-6 digit ka PIN rakho. Ye PIN yaad rakhna — 5 galat koshish par saara data wipe ho jayega.")
                            PinField(newPin, { newPin = it }, "Naya PIN")
                        }
                        "change" -> {
                            PinField(currentPin, { currentPin = it }, "Purana PIN")
                            PinField(newPin, { newPin = it }, "Naya PIN (4-6 digit)")
                        }
                        "disable" -> PinField(currentPin, { currentPin = it }, "Apna PIN dalo")
                        else -> Text("Subjects, attendance, marks, profile, UID aur CUIMS session — sab kuch is phone se delete ho jayega. Wapas nahi aayega.")
                    }
                    if (error != null) Text(error!!, color = Palette.BrandRedBright,
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    when (dialog) {
                        "set" -> if (com.aryan.custudentportal.security.PinHasher.isValidPin(newPin)) {
                            vm.setPin(newPin); dialog = null
                        } else error = "PIN 4-6 digit ka rakho"
                        "change" -> if (!com.aryan.custudentportal.security.PinHasher.isValidPin(newPin)) {
                            error = "Naya PIN 4-6 digit ka rakho"
                        } else vm.changePin(currentPin, newPin) { ok ->
                            if (ok) dialog = null else error = "Purana PIN galat hai"
                        }
                        "disable" -> vm.disablePin(currentPin) { ok ->
                            if (ok) { dialog = null; vm.toast("PIN lock band ho gaya") }
                            else error = "PIN galat hai"
                        }
                        else -> { dialog = null; vm.wipeNow { go("login") } }
                    }
                }) {
                    Text(when (dialog) {
                        "set" -> "PIN set karo"; "change" -> "Badlo"
                        "disable" -> "Band karo"; else -> "Wipe karo"
                    })
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PinField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, { v -> onChange(v.filter { it.isDigit() }.take(6)) },
        label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
}
