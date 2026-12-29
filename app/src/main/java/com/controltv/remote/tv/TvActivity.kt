package com.controltv.remote.tv

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.controltv.remote.BuildConfig
import com.controltv.remote.R
import com.controltv.remote.Update
import com.controltv.remote.Updater
import com.controltv.remote.link.LinkNode
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.ui.Ambient
import com.controltv.remote.ui.Bouncy
import com.controltv.remote.ui.ControlTvTheme
import com.controltv.remote.ui.QrCode
import com.controltv.remote.ui.Tone
import com.controltv.remote.ui.roomLight
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the TV shows: how to connect a phone, the request to approve, and the phones it trusts. */
class TvActivity : ComponentActivity() {
    private var announcing: Job? = null
    private var id by mutableStateOf<String?>(null)
    private var announcement: Announcement? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvState.load(this)
        TvService.start(this)
        setContent { ControlTvTheme { TvScreen(LinkNode.deviceName(this), id) } }
    }

    override fun onStart() {
        super.onStart()
        TvState.screenOpen = true
        Updater.onShown(this, checkEveryMs = 60_000)
        // Announce this TV at home only while its screen is open.
        announcing = lifecycleScope.launch {
            val endpoint = generateSequence { Unit }.firstNotNullOf { runCatching { LinkNode.get(this@TvActivity) }.getOrNull() ?: run { delay(3000); null } }
            id = endpoint.id().toString()
            val info = NsdServiceInfo().apply {
                serviceName = "Control TV ${id!!.take(6)}"
                serviceType = PhoneLink.SERVICE
                port = endpoint.boundSockets().firstOrNull { !it.startsWith("[") }?.substringAfterLast(':')?.toIntOrNull() ?: 1
                setAttribute("id", id)
                setAttribute("name", LinkNode.deviceName(this@TvActivity))
            }
            getSystemService(NsdManager::class.java).registerService(info, NsdManager.PROTOCOL_DNS_SD, Announcement().also { announcement = it })
        }
    }

    override fun onStop() {
        super.onStop()
        TvState.screenOpen = false
        TvState.request.value?.answer?.complete(false)
        announcing?.cancel()
        announcement?.let { runCatching { getSystemService(NsdManager::class.java).unregisterService(it) } }
        announcement = null
        Updater.onHidden(this, idle = true)
    }
}

@Composable
private fun TvScreen(name: String, id: String?) {
    val request by TvState.request.collectAsState()
    val phones by TvState.phones.collectAsState()
    val problem by TvState.problem.collectAsState()
    val context = LocalContext.current
    val settings by produceState(DebugSettings.read(context)) { while (true) { delay(1000); value = DebugSettings.read(context) } }
    Box(Modifier.fillMaxSize().background(Tone.Room).roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.6f).padding(horizontal = 58.dp, vertical = 40.dp)) {
        AnimatedContent(request, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(150)) }, label = "tv") { r ->
            if (r != null) Approve(r) else Row(Modifier.fillMaxSize(), Arrangement.spacedBy(44.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(18.dp)) {
                    if (phones.isNotEmpty() && !settings.selfManaged) LastStep(settings) else {
                        Text(if (phones.isEmpty()) "Connect your phone" else "Ready for your phone", color = Tone.Text, style = MaterialTheme.typography.displaySmall)
                        if (phones.isNotEmpty()) Text("It works from anywhere now. To add another phone:", color = Tone.Muted, style = MaterialTheme.typography.bodyLarge)
                        Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(228.dp).clip(RoundedCornerShape(18.dp)).background(Tone.Surface)) {
                                androidx.compose.animation.AnimatedVisibility(id != null, enter = fadeIn(tween(500)) + scaleIn(Bouncy, 0.9f)) {
                                    QrCode(PhoneLink.codeFor(id.orEmpty()), "Code to scan with your phone", Modifier.fillMaxSize())
                                }
                            }
                            Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) {
                                Step(1, "Open Control TV on your phone and scan this code.")
                                Step(2, "Check that both screens show the same number.")
                                Step(3, "Choose Allow here.")
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    problem?.let { Text(it, color = Tone.Danger, style = MaterialTheme.typography.bodyMedium) }
                    if (id != null) Text("No camera? On the same Wi-Fi, tap “$name” on the phone. Or type this ID:\n${id.chunked(8).joinToString(" ")}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                }
                Column(Modifier.width(300.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) { Side(phones, settings) }
            }
        }
    }
}

/** How far the TV is with Android's own permission for a phone to control it. */
private data class DebugSettings(val developer: Boolean, val wireless: Boolean, val wifi: Boolean, val selfManaged: Boolean) {
    companion object {
        fun read(context: Context): DebugSettings {
            fun on(name: String) = runCatching { Settings.Global.getInt(context.contentResolver, name, 0) == 1 }.getOrDefault(false)
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            val wifi = connectivity.allNetworks.any { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
            return DebugSettings(on(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), on("adb_wifi_enabled"), wifi, DebuggingPorts(context).selfManaged)
        }
    }
}

/** Shown after a phone is allowed, until it has connected once. Finished steps tick themselves off. */
@Composable
private fun LastStep(settings: DebugSettings) {
    Text("One last step", color = Tone.Text, style = MaterialTheme.typography.displaySmall)
    Step(1, "In Settings › System › About, press OK on “Android TV OS build” 7 times.", done = settings.developer)
    Step(2, "In Developer options, open Wireless debugging and choose Enabled. If it asks about the network, choose Always allow.", done = settings.wireless)
    if (!settings.wifi && !settings.wireless) Text(
        "Step 2 needs Wi-Fi. This TV is not on Wi-Fi, so connect it first.",
        Modifier.padding(start = 52.dp), color = Tone.Danger, style = MaterialTheme.typography.bodyLarge,
    )
    Step(3, "There, choose “Pair device with pairing code” and leave the code on the screen.")
    Step(4, "On your phone, tap “Pair with a code” and type it.")
}

@Composable
private fun ColumnScope.Side(phones: Map<String, String>, settings: DebugSettings) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    TvButton(if (settings.developer) "Open Developer options" else "Open About", Modifier.fillMaxWidth().focusRequester(first)) {
        runCatching { context.startActivity(Intent(if (settings.developer) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS)) }
            .onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    if (phones.isEmpty()) Text("You need this after choosing Allow.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
    if (phones.isNotEmpty()) Text("Phones that can control this TV", Modifier.padding(top = 14.dp), color = Tone.Text, style = MaterialTheme.typography.titleMedium)
    val turn by TvState.turn.collectAsState()
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        phones.forEach { (id, phone) ->
            var sure by remember(id) { mutableStateOf(false) }
            TvButton(
                if (sure) "Press again to remove" else phone, Modifier.fillMaxWidth(), if (sure) Tone.Danger else Tone.Text,
                trailing = if (sure) null else if (turn?.phone == id) "In use" else "Remove",
            ) { if (sure) TvState.remove(context, id) else sure = true }
        }
        if (phones.size > 1) Text("One phone at a time has the remote. Another can take over.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
    }
    when (val u = Updater.state) {
        is Update.Ready -> TvButton("Install version ${u.release.version}", Modifier.fillMaxWidth(), Tone.Light) { Updater.install(context) }
        is Update.Downloading -> Text("Getting version ${u.release.version}  ${(u.progress * 100).toInt()}%", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
        is Update.Available -> TvButton("Download version ${u.release.version}", Modifier.fillMaxWidth(), Tone.Light) { Updater.download(context, u.release) }
        is Update.Installing -> Text("Installing version ${u.release.version}…", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
        Update.None -> TvButton(if (Updater.checking) "Checking…" else "Check for updates", Modifier.fillMaxWidth()) { Updater.check(context, asked = true) }
    }
    LaunchedEffect(Updater.notice) { if (Updater.notice != null) { delay(6000); Updater.notice = null } }
    Text(stringResource(R.string.made_by), color = Tone.Light, style = MaterialTheme.typography.labelLarge)
    Text(Updater.notice ?: "Version ${BuildConfig.VERSION_NAME}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Approve(request: PairRequest) = Column(
    Modifier.fillMaxSize(), Arrangement.spacedBy(22.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    val allow = remember { FocusRequester() }
    LaunchedEffect(request) { runCatching { allow.requestFocus() } }
    Text("Let “${request.phone}” control this TV?", color = Tone.Text, style = MaterialTheme.typography.headlineMedium)
    Text(request.code, color = Tone.Light, style = MaterialTheme.typography.displaySmall.copy(fontSize = 84.sp, lineHeight = 92.sp, letterSpacing = 2.sp))
    Text("Allow it only if your phone shows this same number.", color = Tone.Muted, style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TvButton("Allow", Modifier.width(200.dp).focusRequester(allow)) { request.answer.complete(true) }
        TvButton("Don't allow", Modifier.width(200.dp)) { request.answer.complete(false) }
    }
}

@Composable
private fun Step(number: Int, text: String, done: Boolean = false) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(Tone.Raised), Alignment.Center) {
        if (done) Icon(painterResource(R.drawable.ic_check), "Done", Modifier.size(20.dp), tint = Tone.Good)
        else Text("$number", color = Tone.Light, style = MaterialTheme.typography.labelLarge)
    }
    Text(text, color = if (done) Tone.Muted else Tone.Text, style = MaterialTheme.typography.bodyLarge)
}

/** A button made for a D-pad: whatever has focus, or the phone's pointer on it, fills with light and lifts, readable from the sofa. */
@Composable
private fun TvButton(text: String, modifier: Modifier = Modifier, color: Color = Tone.Text, trailing: String? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val chosen by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val focused = chosen || hovered
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, Bouncy, label = "focus")
    val fill by animateColorAsState(if (focused) Tone.Light else Tone.Raised, tween(140), label = "fill")
    val ink = if (focused) Tone.OnLight else color
    Row(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clickable(source, null, onClick = onClick)
            .clip(RoundedCornerShape(18.dp)).background(fill).heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 14.dp),
        if (trailing == null) Arrangement.Center else Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f, fill = false), color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) Text(trailing, color = if (focused) Tone.OnLight else Tone.Muted, style = MaterialTheme.typography.bodySmall)
    }
}
