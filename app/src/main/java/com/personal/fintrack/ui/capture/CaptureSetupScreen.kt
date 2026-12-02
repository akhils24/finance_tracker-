package com.personal.fintrack.ui.capture

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.personal.fintrack.capture.CaptureStatus
import com.personal.fintrack.capture.IngestOutcome
import com.personal.fintrack.capture.TxnNotificationListener
import com.personal.fintrack.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSetupScreen(onBack: () -> Unit, onReview: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var smsOk by remember { mutableStateOf(CaptureStatus.smsAllowed(context)) }
    var notifOk by remember { mutableStateOf(CaptureStatus.notificationsAllowed(context)) }
    var smsDenied by remember { mutableStateOf(false) }

    // Re-check when coming back from system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        smsOk = CaptureStatus.smsAllowed(context)
        notifOk = CaptureStatus.notificationsAllowed(context)
    }

    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        smsOk = result.values.all { it }
        smsDenied = !smsOk
        if (smsOk) scope.launch(Dispatchers.IO) { c.smsSweeper.sweep() } // sets the starting point
    }

    fun openAppSettings() = context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )

    fun openNotificationAccess() {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(context, TxnNotificationListener::class.java).flattenToString(),
            )
        runCatching { context.startActivity(detail) }
            .onFailure { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Automatic capture") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "FinTrack reads bank SMS and payment notifications on this phone to record your spends. " +
                    "It has no internet access, so nothing it reads can leave your phone. " +
                    "Personal SMS and other apps' notifications are never stored.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Step(
                done = smsOk,
                title = "1. Bank SMS",
                body = "HDFC, SBI and slice SMS alerts. Works even when the app is closed.",
            ) {
                if (!smsOk) {
                    Button(onClick = {
                        smsPermission.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
                    }) { Text("Allow SMS") }
                }
                if (smsDenied) RestrictedHelp(onOpen = ::openAppSettings)
            }

            Step(
                done = notifOk,
                title = "2. Payment notifications",
                body = "Google Pay, PayZapp, BHIM, slice, and HDFC emails in Gmail. Catches payments that don't send an SMS (e.g. HDFC UPI under ₹100).",
            ) {
                if (!notifOk) {
                    Button(onClick = ::openNotificationAccess) { Text("Allow notification access") }
                    RestrictedHelp(onOpen = ::openAppSettings)
                }
            }

            Step(
                done = true,
                title = "3. Battery",
                body = "Nothing to change — keep FinTrack on \"Optimized\". It sleeps until a bank message arrives, " +
                    "and its daily check runs only while charging. If the status on Home ever shows notifications stopped, " +
                    "open App info → Battery and turn on \"Allow auto-launch\" — that only lets Android restart it, it doesn't use more battery.",
            ) {}

            if (smsOk) HistoryImport(onReview)
        }
    }
}

@Composable
private fun Step(done: Boolean, title: String, body: String, actions: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(if (done) "✅ On" else "⚠️ Off", fontWeight = FontWeight.SemiBold)
            }
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    }
}

@Composable
private fun RestrictedHelp(onOpen: () -> Unit) {
    Text(
        "Android blocks this for apps installed from an APK until you allow it once: open App info → ⋮ menu (top right) → " +
            "\"Allow restricted settings\", confirm, then come back and try again.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(onClick = onOpen) { Text("Open App info") }
}

@Composable
private fun HistoryImport(onReview: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var months by remember { mutableIntStateOf(3) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var result by remember { mutableStateOf<String?>(null) }
    var available by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(months) {
        available = withContext(Dispatchers.IO) {
            c.smsSweeper.readInbox(java.time.ZonedDateTime.now().minusMonths(months.toLong()).toInstant().toEpochMilli()).size
        }
    }

    Step(done = result != null, title = "4. Import past SMS (optional)", body = "Adds your earlier bank transactions. Safe to run again — nothing is added twice.") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 6, 12).forEach { m ->
                FilterChip(selected = months == m, onClick = { months = m }, label = { Text(if (m == 1) "1 month" else "$m months") })
            }
        }
        available?.let { Text("$it bank messages found in that period", style = MaterialTheme.typography.bodySmall) }
        if (running) {
            val (done, total) = progress
            LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            Text("Reading $done of $total…", style = MaterialTheme.typography.bodySmall)
        } else {
            Button(enabled = (available ?: 0) > 0, onClick = {
                running = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        c.smsSweeper.importHistory(months.toLong()) { d, t -> progress = d to t }
                    }
                    val o = r.outcomes
                    val added = (o[IngestOutcome.CONFIRMED] ?: 0) + (o[IngestOutcome.NEEDS_REVIEW] ?: 0) + (o[IngestOutcome.TRANSFER] ?: 0)
                    result = "Added $added transactions (${o[IngestOutcome.NEEDS_REVIEW] ?: 0} to review), " +
                        "merged ${o[IngestOutcome.MERGED] ?: 0} duplicates, skipped ${(o[IngestOutcome.IGNORED] ?: 0) + (o[IngestOutcome.DUPLICATE_MESSAGE] ?: 0)} " +
                        "non-payments and already-imported messages."
                    running = false
                }
            }) { Text("Import") }
        }
        result?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onReview) { Text("Open review inbox") }
        }
    }
}
