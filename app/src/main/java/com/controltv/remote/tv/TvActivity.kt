package com.controltv.remote.tv

import android.content.Intent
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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.controltv.remote.BuildConfig
import com.controltv.remote.Update
import com.controltv.remote.Updater
import com.controltv.remote.link.LinkNode
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.ui.Ambient
import com.controltv.remote.ui.Bouncy
import com.controltv.remote.ui.ControlTvTheme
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

    private class Announcement : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvState.load(this)
        TvService.start(this)
        setContent { ControlTvTheme { TvScreen(LinkNode.deviceName(this), id) } }
    }

    override fun onStart() {
        super.onStart()
        TvState.screenOpen = true
        Updater.onShown(this)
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
    Box(Modifier.fillMaxSize().background(Tone.Room).roomLight(Ambient.Idle, Ambient.Idle, 0f, 0.6f).padding(horizontal = 58.dp, vertical = 40.dp)) {
        AnimatedContent(request, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(150)) }, label = "tv") { r ->
            if (r != null) Approve(r) else Row(Modifier.fillMaxSize(), Arrangement.spacedBy(56.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(20.dp)) {
                    Text(if (phones.isEmpty()) "Connect your phone" else "Ready for your phone", color = Tone.Text, style = MaterialTheme.typography.displaySmall)
                    Step(1, "Open Control TV on your phone, on the same Wi-Fi as this TV.")
                    Step(2, "Tap “$name” when it appears.")
                    Step(3, "Check that both screens show the same number, then choose Allow here.")
                    Spacer(Modifier.weight(1f))
                    problem?.let { Text(it, color = Tone.Danger, style = MaterialTheme.typography.bodyMedium) }
                    if (id != null) Text("TV ID  ${id.chunked(8).joinToString(" ")}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
                }
                Column(Modifier.width(330.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) { Side(phones) }
            }
        }
    }
}

@Composable
private fun ColumnScope.Side(phones: Map<String, String>) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    TvButton("Open Developer options", Modifier.fillMaxWidth().focusRequester(first)) {
        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            .onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    Text("Your phone tells you when you need this.", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
    if (phones.isNotEmpty()) Text("Phones that can control this TV", Modifier.padding(top = 14.dp), color = Tone.Text, style = MaterialTheme.typography.titleMedium)
    phones.entries.take(4).forEach { (id, phone) ->
        var sure by remember(id) { mutableStateOf(false) }
        TvButton(if (sure) "Press again to remove" else phone, Modifier.fillMaxWidth(), if (sure) Tone.Danger else Tone.Text, trailing = if (sure) null else "Remove") {
            if (sure) TvState.remove(context, id) else sure = true
        }
    }
    Spacer(Modifier.weight(1f))
    when (val u = Updater.state) {
        is Update.Ready -> TvButton("Install version ${u.release.version}", Modifier.fillMaxWidth(), Tone.Lamp) { Updater.install(context) }
        is Update.Downloading -> Text("Getting version ${u.release.version}  ${(u.progress * 100).toInt()}%", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
        else -> Unit
    }
    Text("Version ${BuildConfig.VERSION_NAME}", color = Tone.Muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Approve(request: PairRequest) = Column(
    Modifier.fillMaxSize(), Arrangement.spacedBy(22.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    val allow = remember { FocusRequester() }
    LaunchedEffect(request) { runCatching { allow.requestFocus() } }
    Text("Let “${request.phone}” control this TV?", color = Tone.Text, style = MaterialTheme.typography.headlineMedium)
    Text(request.code, color = Tone.Lamp, style = MaterialTheme.typography.displaySmall.copy(fontSize = 84.sp, lineHeight = 92.sp, letterSpacing = 2.sp))
    Text("Allow it only if your phone shows this same number.", color = Tone.Muted, style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TvButton("Allow", Modifier.width(200.dp).focusRequester(allow)) { request.answer.complete(true) }
        TvButton("Don't allow", Modifier.width(200.dp)) { request.answer.complete(false) }
    }
}

@Composable
private fun Step(number: Int, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(Tone.Raised), Alignment.Center) { Text("$number", color = Tone.Lamp, style = MaterialTheme.typography.labelLarge) }
    Text(text, color = Tone.Text, style = MaterialTheme.typography.bodyLarge)
}

/** A button made for a D-pad: whatever has focus fills with light and lifts, readable from the sofa. */
@Composable
private fun TvButton(text: String, modifier: Modifier = Modifier, color: Color = Tone.Text, trailing: String? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, Bouncy, label = "focus")
    val fill by animateColorAsState(if (focused) Tone.Lamp else Tone.Raised, tween(140), label = "fill")
    val ink = if (focused) Tone.OnLamp else color
    Row(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clickable(source, null, onClick = onClick)
            .clip(RoundedCornerShape(18.dp)).background(fill).heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 14.dp),
        if (trailing == null) Arrangement.Center else Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f, fill = false), color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) Text(trailing, color = if (focused) Tone.OnLamp else Tone.Muted, style = MaterialTheme.typography.bodySmall)
    }
}
