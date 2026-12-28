package com.example.ledcontrol

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ------------------------------------------------------------------ helpers

fun parseColor(hex: String): Color = try {
    Color(AndroidColor.parseColor(hex))
} catch (e: Exception) {
    Color.Black
}

fun requiredBlePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

fun blePermissionsGranted(ctx: Context): Boolean =
    requiredBlePermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

// ------------------------------------------------------------------ root

@Composable
fun AppRoot(model: AppModel) {
    var page by remember { mutableStateOf(1) } // 0 = Control, 1 = Devices
    val draft = model.editing
    if (draft != null) {
        CustomEditorScreen(model, draft)
        return
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (page == 0) ControlScreen(model) { page = 1 } else DevicesScreen(model)
                }
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NavButton("Control", page == 0, Modifier.weight(1f)) { page = 0 }
                    NavButton("Devices", page == 1, Modifier.weight(1f)) { page = 1 }
                }
            }
            val err = model.error
            if (err != null) {
                LaunchedEffect(err) {
                    delay(3500)
                    if (model.error == err) model.error = null
                }
                Surface(
                    color = Color(0xFF5A1F1F),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                ) {
                    Text(err, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = Color(0xFFFFD9D9))
                }
            }
        }
    }
}

@Composable
fun NavButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = modifier.clickable { onClick() }
    ) {
        Text(
            label,
            Modifier.padding(vertical = 10.dp),
            textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ------------------------------------------------------------------ devices

@Composable
fun DevicesScreen(model: AppModel) {
    val ctx = LocalContext.current
    val ble = model.ble
    var granted by remember { mutableStateOf(blePermissionsGranted(ctx)) }
    var renameTarget by remember { mutableStateOf<SavedDevice?>(null) }
    var renameText by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) } // false = only lights (names containing "632"), like the mini program
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (ble.isEnabled) ble.startScan()
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = blePermissionsGranted(ctx)
        if (granted) {
            if (!ble.isEnabled) enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) else ble.startScan()
        }
    }
    // Connect helper shared by favorites and scan results.
    fun connectDevice(address: String, name: String) {
        if (!granted) permLauncher.launch(requiredBlePermissions())
        else if (!ble.isEnabled) enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        else ble.connect(address, name)
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Devices", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (!ble.isEnabled) "Bluetooth is off" else if (ble.scanning) "Scanning…" else "Nearby BLE lights",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(onClick = {
                if (ble.scanning) {
                    ble.stopScan()
                } else if (!granted) {
                    permLauncher.launch(requiredBlePermissions())
                } else if (!ble.isEnabled) {
                    enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } else {
                    ble.startScan()
                }
            }) { Text(if (ble.scanning) "Stop" else "Scan") }
        }

        if (!granted) {
            Spacer(Modifier.height(12.dp))
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Bluetooth permission is needed to scan and connect.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { permLauncher.launch(requiredBlePermissions()) }) { Text("Grant permission") }
                }
            }
        }

        val favs = model.favorites.toList()
        if (favs.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Favorites", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            favs.forEach { f ->
                val conn = ble.connections[f.address]
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("★", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.label.ifBlank { f.advName }, fontWeight = FontWeight.Bold)
                                Text(
                                    (if (f.advName.isNotBlank() && f.advName != f.label) "${f.advName} · " else "") + f.address,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (conn != null) {
                                    Text(
                                        when (conn.status) {
                                            BleManager.ConnStatus.CONNECTING -> conn.note.ifBlank { "Connecting…" }
                                            BleManager.ConnStatus.CONNECTED -> "Setting up…"
                                            BleManager.ConnStatus.READY -> "Connected"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (conn.status == BleManager.ConnStatus.READY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (conn == null) {
                                Button(onClick = { connectDevice(f.address, f.label) }, modifier = Modifier.weight(1f)) { Text("Connect") }
                            } else {
                                OutlinedButton(onClick = { ble.disconnect(f.address) }, modifier = Modifier.weight(1f)) { Text("Disconnect") }
                            }
                            OutlinedButton(onClick = { renameTarget = f; renameText = f.label }) { Text("Rename") }
                            TextButton(onClick = { model.toggleFavorite(f.address, f.advName) }) { Text("Remove") }
                        }
                    }
                }
            }
        }

        val conns = ble.connections.values.toList()
        if (conns.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Connected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            conns.forEach { c ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(model.displayName(c.address, c.name), fontWeight = FontWeight.SemiBold)
                            Text(
                                when (c.status) {
                                    BleManager.ConnStatus.CONNECTING -> c.note.ifBlank { "Connecting…" }
                                    BleManager.ConnStatus.CONNECTED -> "Connected, setting up…"
                                    BleManager.ConnStatus.READY -> "Connected"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (c.status == BleManager.ConnStatus.READY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = { ble.disconnect(c.address) }) { Text("Disconnect") }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Available devices", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Lights only" else "Show all") }
        }
        Spacer(Modifier.height(2.dp))
        // The mini program only lists devices whose name contains "632" (the LED controllers).
        val allFound = ble.scanResults.values.toList()
        val list = (if (showAll) allFound else allFound.filter { it.name.contains("632") })
            .sortedByDescending { it.rssi }
        if (list.isEmpty()) {
            val hidden = allFound.size - list.size
            Text(
                when {
                    ble.scanning -> "Looking for 632 lights…"
                    hidden > 0 -> "No 632 lights found ($hidden other device${if (hidden == 1) "" else "s"} hidden — tap \"Show all\" to see them). Make sure the light is powered on and not still connected in WeChat."
                    else -> "No devices found. Make sure the lamp is powered on and not still connected in WeChat, then tap Scan again."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.address }) { d ->
                val connected = ble.connections.containsKey(d.address)
                val fav = model.isFavorite(d.address)
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            val existed = model.isFavorite(d.address)
                            model.toggleFavorite(d.address, d.name)
                            if (!existed) {
                                // Just starred: ask for a friendly name right away.
                                renameTarget = model.findFavorite(d.address)
                                renameText = d.name
                            }
                        }) {
                            Text(
                                if (fav) "★" else "☆",
                                fontSize = 22.sp,
                                color = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(if (fav) model.displayName(d.address, d.name) else d.name.ifBlank { "Unnamed device" }, fontWeight = FontWeight.SemiBold)
                            Text("${d.address}  ·  RSSI ${d.rssi}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (fav && d.name.isNotBlank() && d.name != model.displayName(d.address, d.name)) {
                                Text(d.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Button(
                            onClick = { connectDevice(d.address, model.displayName(d.address, d.name)) },
                            enabled = !connected
                        ) { Text(if (connected) "Connected" else "Connect") }
                    }
                }
            }
        }
    }

    val rt = renameTarget
    if (rt != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Name this device") },
            text = {
                Column {
                    Text(rt.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        label = { Text("Name (e.g. Base / Body)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    model.renameFavorite(rt.address, renameText)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}

// ------------------------------------------------------------------ control screen

@Composable
fun ControlScreen(model: AppModel, onGoDevices: () -> Unit) {
    val ble = model.ble
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("LED Control", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                val status = when {
                    ble.readyCount > 0 -> buildString {
                        append(
                            ble.connections.values.filter { it.status == BleManager.ConnStatus.READY }
                                .joinToString(" + ") { model.displayName(it.address, it.name) }
                        )
                        model.battery?.let { append(" · Battery $it%") }
                    }
                    ble.connections.isNotEmpty() -> "Connecting…"
                    else -> "Not connected"
                }
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ble.readyCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text("Power", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(6.dp))
            Switch(checked = model.power, onCheckedChange = { model.changePower(it) })
        }

        if (ble.readyCount == 0) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clickable { onGoDevices() }
            ) {
                Text("No light connected — tap here to scan and connect.", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Single", "Two color", "Colorful", "Custom").forEachIndexed { i, label ->
                val sel = model.tab == i
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.weight(1f).clickable { model.selectTab(i) }
                ) {
                    Text(
                        label,
                        Modifier.padding(vertical = 10.dp, horizontal = 2.dp),
                        textAlign = TextAlign.Center,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        fontSize = 12.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        when (model.tab) {
            0 -> SingleTab(model)
            1 -> TwoColorTab(model)
            2 -> ColorfulTab(model)
            else -> CustomTab(model)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun SingleTab(model: AppModel) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ColorWheel(color = model.color1, modifier = Modifier.size(220.dp)) { model.pickColor1(it) }
        Spacer(Modifier.height(8.dp))
        Swatches(PRESET_COLORS, model.color1) { model.pickColor1(it) }
        SectionTitle("Mode")
        ModeGrid(SINGLE_MODES, model.singleIdx, cols = 3, height = 46.dp) { model.selectSingle(it) }
        Sliders(model)
    }
}

@Composable
fun TwoColorTab(model: AppModel) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ColorSlot("Color 1", model.color1, model.twoSlot == 0) { model.twoSlot = 0 }
            ColorSlot("Color 2", model.color2, model.twoSlot == 1) { model.twoSlot = 1 }
        }
        Spacer(Modifier.height(8.dp))
        val current = if (model.twoSlot == 0) model.color1 else model.color2
        ColorWheel(color = current, modifier = Modifier.size(220.dp)) { c ->
            if (model.twoSlot == 0) model.pickColor1(c) else model.pickColor2(c)
        }
        Spacer(Modifier.height(8.dp))
        Swatches(PRESET_COLORS, current) { c ->
            if (model.twoSlot == 0) model.pickColor1(c) else model.pickColor2(c)
        }
        SectionTitle("Mode")
        ModeGrid(TWO_MODES, model.twoIdx, cols = 3, height = 46.dp) { model.selectTwo(it) }
        Sliders(model)
    }
}

@Composable
fun ColorfulTab(model: AppModel) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(10.dp)).background(
                Brush.horizontalGradient(
                    listOf(
                        Color(0xFFFF0000), Color(0xFFFF8000), Color(0xFFFFFF00), Color(0xFF00FF00),
                        Color(0xFF00FFFF), Color(0xFF0040FF), Color(0xFFB000FF), Color(0xFFFF0000)
                    )
                )
            )
        )
        Spacer(Modifier.height(10.dp))
        ModeGrid(COLORFUL_MODES, model.colorfulIdx, cols = 2, height = 48.dp) { model.selectColorful(it) }
        Sliders(model)
    }
}

@Composable
fun CustomTab(model: AppModel) {
    Column(Modifier.fillMaxWidth()) {
        Button(onClick = { model.openNewPattern() }, modifier = Modifier.fillMaxWidth()) {
            Text("+ New custom pattern")
        }
        Spacer(Modifier.height(10.dp))
        if (model.patterns.isEmpty()) {
            Text(
                "No custom patterns yet. Create one to set the color of each LED individually.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        model.patterns.forEachIndexed { i, p ->
            val selected = model.activePattern == i
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Mode ${p.model} · ${p.colors.count { it.uppercase() != "#000000" }} LEDs on",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { model.openEditPattern(i) }) { Text("Edit") }
                        TextButton(onClick = { model.deletePattern(i) }) { Text("Delete") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        p.colors.forEach { c ->
                            Box(Modifier.size(14.dp).clip(CircleShape).background(parseColor(c)).border(1.dp, Color(0x44FFFFFF), CircleShape))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { model.selectPattern(i) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        )
                    ) { Text(if (selected) "Playing" else "Play on device") }
                }
            }
        }
    }
}

@Composable
fun Sliders(model: AppModel) {
    Column(Modifier.fillMaxWidth()) {
        LabeledSlider("Brightness", model.brightness) { model.changeBrightness(it) }
        LabeledSlider("Speed", model.speed) { model.changeSpeed(it) }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Direction", Modifier.weight(1f))
            OutlinedButton(onClick = { model.toggleDirection() }) {
                Text(if (model.direction == 1) "Forward  →" else "Reverse  ←")
            }
        }
    }
}

@Composable
fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = 0f..1f, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun Swatches(colors: List<String>, selected: String?, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        colors.chunked(6).forEach { row ->
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { c ->
                    val sel = selected?.equals(c, ignoreCase = true) == true
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(parseColor(c))
                            .border(
                                if (sel) 2.5.dp else 1.dp,
                                if (sel) MaterialTheme.colorScheme.primary else Color(0x55FFFFFF),
                                CircleShape
                            )
                            .clickable { onPick(c) }
                    )
                }
            }
        }
    }
}

@Composable
fun ColorSlot(label: String, color: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).clip(CircleShape).background(parseColor(color)))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(color, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ModeGrid(modes: List<Mode>, selected: Int, cols: Int = 3, height: Dp = 50.dp, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        modes.chunked(cols).forEachIndexed { rowIdx, row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { colIdx, mode ->
                    val i = rowIdx * cols + colIdx
                    val sel = i == selected
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = if (sel) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.weight(1f).height(height).clickable { onSelect(i) }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                            Text(
                                mode.label,
                                textAlign = TextAlign.Center,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                maxLines = 2,
                                color = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ------------------------------------------------------------------ custom LED editor

@Composable
fun CustomEditorScreen(model: AppModel, draft: CustomDraft) {
    BackHandler { model.draftClose() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { model.draftClose() }) { Text("← Back") }
            Text("Custom LED", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Button(onClick = { model.draftSave() }) { Text("Save") }
        }
        OutlinedTextField(
            value = draft.name,
            onValueChange = { model.draftSetName(it) },
            label = { Text("Pattern name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        LedLayout(colors = draft.colors, selected = draft.activeLed) { model.draftSelectLed(it) }
        Spacer(Modifier.height(8.dp))

        val active = draft.activeLed
        if (active in 0..16) {
            val cur = draft.colors.getOrElse(active) { "#000000" }
            Text(
                "LED ${"%02X".format(active + 1)}  ·  $cur",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            ColorWheel(color = cur, modifier = Modifier.size(210.dp).align(Alignment.CenterHorizontally)) {
                model.draftSetLedColor(it)
            }
            Spacer(Modifier.height(6.dp))
            Swatches(CUSTOM_SUGGESTIONS, cur) { model.draftSetLedColor(it) }
        } else {
            Text(
                "Tap an LED above to change its color. Black means off.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionTitle("Animation mode")
        ModeGrid(CUSTOM_MODES, draft.modelIdx, cols = 3, height = 44.dp) { model.draftSetModel(it) }
        LabeledSlider("Brightness", draft.brightness) { model.draftSetBrightness(it) }
        LabeledSlider("Speed", draft.speed) { model.draftSetSpeed(it) }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Direction", Modifier.weight(1f))
            OutlinedButton(onClick = { model.draftToggleDirection() }) {
                Text(if (draft.direction == 1) "Forward  →" else "Reverse  ←")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    }
}

@Composable
fun LedLayout(colors: List<String>, selected: Int, onClick: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(380f / 640f)) {
        val scale = maxWidth.value / 380f
        LED_POSITIONS.forEachIndexed { i, (x, y) ->
            val c = colors.getOrElse(i) { "#000000" }
            val sel = selected == i
            Box(
                Modifier.offset(x = (x * scale).dp, y = (y * scale).dp)
                    .size((44f * scale).dp)
                    .clip(CircleShape)
                    .background(parseColor(c))
                    .border(
                        if (sel) 3.dp else 1.5.dp,
                        if (sel) MaterialTheme.colorScheme.primary else Color(0xFF4A5160),
                        CircleShape
                    )
                    .clickable { onClick(i) }
            )
        }
    }
}
