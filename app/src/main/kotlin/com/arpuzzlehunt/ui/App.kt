package com.arpuzzlehunt.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.arpuzzlehunt.GameViewModel
import com.arpuzzlehunt.Screen

private fun requiredPermissions(): Array<String> = buildList {
    add(Manifest.permission.CAMERA)
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
    }
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
}.toTypedArray()

@Composable
fun App(model: GameViewModel) {
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            PermissionGate { Game(model) }
        }
    }
}

@Composable
private fun PermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    fun granted() = requiredPermissions().all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
    var ok by remember { mutableStateOf(granted()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ok = granted() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ok = granted() }

    if (ok) content() else Page {
        Title("Before you hunt")
        Text("Camera: shows puzzle pieces in the AR view.")
        Text("Precise location: GPS distance and direction to pieces.")
        Text("Nearby devices (Bluetooth and Wi-Fi): connects the phones directly.")
        Text("Location is shared only with the players in your room.")
        BigButton("Grant permissions") { launcher.launch(requiredPermissions()) }
        TextButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }) { Text("Open app settings (choose Precise location)") }
    }
}

@Composable
private fun Game(model: GameViewModel) {
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.startSensors() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.stopSensors() }
    // Also covers the first launch, when permission is granted after ON_START already happened.
    LaunchedEffect(Unit) { model.startSensors() }

    var confirmLeave by remember { mutableStateOf(false) }
    BackHandler(model.screen != Screen.HOME) {
        when (model.screen) {
            Screen.AR, Screen.BOARD -> model.screen = Screen.HUD
            Screen.SETUP -> model.screen = Screen.LOBBY
            else -> confirmLeave = true
        }
    }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("Leave the hunt?") },
        text = { Text("If you are the host, the hunt ends for everyone.") },
        confirmButton = { TextButton({ confirmLeave = false; model.leave() }) { Text("Leave") } },
        dismissButton = { TextButton({ confirmLeave = false }) { Text("Stay") } },
    )

    Box(Modifier.fillMaxSize()) {
        when (model.screen) {
            Screen.HOME -> HomeScreen(model)
            Screen.LOBBY -> LobbyScreen(model)
            Screen.SETUP -> SetupScreen(model)
            Screen.HUD -> HudScreen(model)
            Screen.AR -> ArScreen(model)
            Screen.BOARD -> BoardScreen(model)
            Screen.END -> EndScreen(model)
        }
        CollectedOverlay(model)
    }
}

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

@Composable
fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().height(56.dp), enabled = enabled) { Text(text) }
}
