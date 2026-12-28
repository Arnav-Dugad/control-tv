package com.controltv.remote.ui

import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.controltv.remote.R
import com.controltv.remote.TvViewModel
import com.controltv.remote.data.Quality
import com.controltv.remote.data.Sound
import com.controltv.remote.data.Tv
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

@Composable
fun TypeSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("Type on the TV", onClose) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(250); focus.requestFocus() }
    Text("Select a text box on the TV. What you type here appears there as you go.", color = Tone.Muted, style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        text, { vm.typed(text, it); text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
        shape = RoundedCornerShape(18.dp), textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { vm.press(KeyEvent.KEYCODE_ENTER); onClose() }),
    )
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        KeyButton(vm, R.drawable.ic_delete, "Delete on the TV", KeyEvent.KEYCODE_DEL, Modifier.weight(1f).height(54.dp), color = Tone.Raised)
        PrimaryButton("Enter", Modifier.weight(2f)) { vm.press(KeyEvent.KEYCODE_ENTER); onClose() }
    }
}

@Composable
fun AppsSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("Apps", onClose) {
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.loadApps() }
    Field(query, { query = it }, "Search apps")
    if (vm.loadingApps) LinearProgressIndicator(Modifier.fillMaxWidth(), trackColor = Tone.Raised)
    val pinned = vm.shortcuts.map { it.packageName }.toSet()
    val shown = vm.apps.filter { it.name.contains(query.trim(), ignoreCase = true) }
    Text(
        when {
            shown.isNotEmpty() -> "Hold an app to add or remove it from your shortcuts."
            vm.loadingApps -> "Asking the TV for its apps…"
            query.isNotBlank() -> "No app matches “${query.trim()}”."
            else -> "No apps yet. Connect to the TV and open this again."
        },
        color = Tone.Muted, style = MaterialTheme.typography.bodySmall,
    )
    LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(shown, key = { it.packageName }) { app ->
            AppTile(app, Modifier.animateItem(), app.packageName in pinned, { vm.togglePin(app) }) { vm.launchApp(app); onClose() }
        }
    }
}

@Composable
fun TimerSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("Sleep timer", onClose) {
    val timer = vm.sleepTimer
    val context = LocalContext.current
    Text(
        if (timer == null) "The TV goes to sleep by itself, even if this phone is closed or offline."
        else "The TV goes to sleep at ${DateFormat.getTimeFormat(context).format(Date(timer.endsAt))}.",
        color = Tone.Muted, style = MaterialTheme.typography.bodyMedium,
    )
    listOf(listOf(15 to "15 min", 30 to "30 min", 45 to "45 min"), listOf(60 to "1 hour", 90 to "1½ hours", 120 to "2 hours")).forEach { row ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            row.forEach { (minutes, label) -> QuietButton(label, Modifier.weight(1f)) { vm.startSleepTimer(minutes); onClose() } }
        }
    }
    if (timer != null) QuietButton("Cancel timer", Modifier.fillMaxWidth(), Tone.Danger) { vm.cancelSleepTimer(); onClose() }
}

@Composable
fun OptionsSheet(vm: TvViewModel, onClose: () -> Unit) = Sheet("Picture and sound", onClose) {
    val picture: Quality? = vm.quality.takeIf { vm.mirror }
    Text("Picture", style = MaterialTheme.typography.titleMedium)
    Segments(listOf<Pair<Quality?, String>>(null to "Off", Quality.SAVER to "Saver", Quality.BALANCED to "Balanced", Quality.HIGH to "High"), picture) {
        if (it == null) vm.changeMirror(false) else vm.changePicture(it)
    }
    Text(
        when (picture) {
            null -> "Remote only. Uses almost no data."
            else -> "Up to ${"%.1f".format(picture.bitRate * 3600.0 / 8e9)} GB per hour. Some streaming apps block copying, so their video shows black here."
        },
        Modifier.animateContentSize(), color = Tone.Muted, style = MaterialTheme.typography.bodySmall,
    )
    Text("Sound plays on", style = MaterialTheme.typography.titleMedium)
    Segments(Sound.entries.map { it to it.label }, vm.sound, onSelect = vm::changeSound)
    Text(
        if (vm.sound == Sound.OFF) "Your phone's volume buttons control the TV." else "Your phone's volume buttons control this phone.",
        color = Tone.Muted, style = MaterialTheme.typography.bodySmall,
    )
    if (vm.current?.let { it.link == null && it.port != 5555 } == true) {
        Text("Connection", style = MaterialTheme.typography.titleMedium)
        Text("Wireless debugging picks a new port each time. Port 5555 stays the same until the TV restarts.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
        QuietButton("Switch to port 5555", Modifier.fillMaxWidth()) { vm.useFixedPort(); onClose() }
    }
}

@Composable
fun EditSheet(vm: TvViewModel, tv: Tv, onPair: () -> Unit, onClose: () -> Unit) = Sheet("Edit TV", onClose) {
    var name by remember { mutableStateOf(tv.name) }
    var host by remember { mutableStateOf(tv.host) }
    var port by remember { mutableStateOf(tv.port.toString()) }
    var removing by remember { mutableStateOf(false) }
    val validPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
    Field(name, { name = it }, "Name")
    if (tv.link == null) {
        Field(host, { host = it }, "Address", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
        Field(port, { port = it }, "Port", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number), isError = validPort == null)
    }
    PrimaryButton("Save", Modifier.fillMaxWidth(), host.isNotBlank() && validPort != null) {
        vm.save(tv.copy(name = name.trim().ifEmpty { "TV" }, host = host.trim(), port = validPort!!)); onClose()
    }
    QuietButton("Pair with a code", Modifier.fillMaxWidth(), onClick = onPair)
    QuietButton(if (removing) "Tap again to remove" else "Remove this TV", Modifier.fillMaxWidth(), Tone.Danger) {
        if (removing) { vm.remove(tv); onClose() } else removing = true
    }
}

/** Two steps, because the TV shows one port with the code and a different one for connecting. */
@Composable
fun PairSheet(vm: TvViewModel, tv: Tv, onClose: () -> Unit) = Sheet("Pair with a code", onClose) {
    val scope = rememberCoroutineScope()
    var pairPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var paired by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
    val linked = tv.link != null
    var askPort by remember { mutableStateOf(!linked) }
    fun String.asPort() = toIntOrNull()?.takeIf { it in 1..65535 }
    if (!paired) {
        Text(
            "On the TV, open Settings › System › Developer options › Wireless debugging and choose Enabled. If it asks about the network, choose Always allow. Then choose Pair device with pairing code.",
            color = Tone.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "No Developer options? Open Settings › System › About and press OK on Android TV OS build 7 times. If Enabled will not stay on, connect the TV to Wi-Fi instead of a cable.",
            color = Tone.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            if (linked) "Leave the code on the TV and type it here."
            else "The TV shows an address like 192.168.1.5:41234. Type only the number after the colon.",
            color = Tone.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Field(code, { code = it }, "6-digit code", Modifier.weight(1f), keyboard = number)
            if (askPort) Field(pairPort, { pairPort = it }, "Port", Modifier.weight(1f), keyboard = number)
        }
        problem?.let { Text(it, color = Tone.Danger, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton(if (working) "Pairing…" else "Pair", Modifier.fillMaxWidth(), !working && (!askPort || pairPort.asPort() != null) && code.length == 6) {
            working = true
            problem = null
            scope.launch {
                problem = vm.pair(tv, pairPort.asPort(), code)
                if (problem == TvViewModel.PORT_NEEDED) askPort = true
                working = false
                if (problem == null) { if (linked) { vm.open(tv); onClose() } else paired = true }
            }
        }
        if (!linked) QuietButton("Already paired, only the port changed", Modifier.fillMaxWidth()) { paired = true }
    } else {
        Text("Paired. One number left.", style = MaterialTheme.typography.titleMedium)
        Text(
            "The main Wireless debugging screen on the TV shows “IP address & Port”. Type the number after the colon there. It is different from the last one.",
            color = Tone.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        Field(port, { port = it }, "Port", keyboard = number)
        PrimaryButton("Connect", Modifier.fillMaxWidth(), port.asPort() != null) { vm.openAt(tv, port.asPort()!!); onClose() }
    }
}

@Composable
fun SecuritySheet(vm: TvViewModel, onLockChange: (Boolean) -> Unit, onClose: () -> Unit) = Sheet("Security", onClose) {
    var erasing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("App lock", style = MaterialTheme.typography.titleMedium)
            Text("Ask for your fingerprint or PIN each time you open the app.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(
            vm.appLock, onLockChange,
            colors = SwitchDefaults.colors(uncheckedThumbColor = Tone.Text, uncheckedTrackColor = Tone.Raised, uncheckedBorderColor = Tone.Muted),
        )
    }
    QuietButton(if (erasing) "Tap again to erase" else "Erase this phone's TV key", Modifier.fillMaxWidth(), Tone.Danger) {
        if (erasing) { vm.resetIdentity(); onClose() } else erasing = true
    }
    Text("After erasing, each TV must approve this phone again, so you need to be next to it.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
}
