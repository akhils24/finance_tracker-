package com.personal.fintrack.capture

import android.Manifest
import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.personal.fintrack.container
import kotlinx.coroutines.launch

/**
 * Bank SMS, delivered by Android even when the app is closed. Wakes the app for a moment, then it sleeps again.
 * Only commercial sender IDs with an amount in them are stored (see [Parsers.isCandidate]); personal SMS are never kept.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val inputs = messages.groupBy { it.originatingAddress.orEmpty() }.map { (address, parts) ->
            RawInput(Channel.SMS, address, null, parts.joinToString("") { it.messageBody.orEmpty() }, parts.first().timestampMillis)
        }.filter(Parsers::isCandidate)
        if (inputs.isEmpty()) return
        val pending = goAsync()
        val c = context.container
        c.appScope.launch {
            try {
                inputs.forEach { c.capture.ingest(it) }
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Reads notifications only from the payment/bank apps in [Parsers.WATCHED_PACKAGES] (and Gmail, bank senders only).
 * Android keeps this connected; it does no work between notifications.
 */
class TxnNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        // Catch payment notifications that arrived while the listener was disconnected but are still showing.
        runCatching { activeNotifications }.getOrNull()?.forEach(::handle)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn)

    private fun handle(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg !in Parsers.WATCHED_PACKAGES) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
            ?: return
        val channel = if (pkg == Parsers.PKG_GMAIL) Channel.EMAIL else Channel.NOTIFICATION
        val input = RawInput(channel, pkg, title, body, sbn.postTime)
        if (!Parsers.isCandidate(input)) return
        val c = applicationContext.container
        c.appScope.launch { c.capture.ingest(input) }
    }
}

/** Re-reads the SMS inbox since the last check, so nothing is lost if the live receiver missed something. */
class SmsSweeper(private val context: Context, private val pipeline: CapturePipeline) {
    private val prefs = context.getSharedPreferences("capture", Context.MODE_PRIVATE)

    fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Bank messages in the inbox received after [since], oldest first. */
    fun readInbox(since: Long): List<RawInput> {
        if (!canRead()) return emptyList()
        val out = mutableListOf<RawInput>()
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()),
            "${Telephony.Sms.DATE} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val input = RawInput(Channel.SMS, c.getString(0).orEmpty(), null, c.getString(1).orEmpty(), c.getLong(2))
                if (Parsers.isCandidate(input)) out += input
            }
        }
        return out
    }

    /** Incremental sweep. The first call only sets the starting point; history is imported separately on request. */
    suspend fun sweep(): Int {
        if (!canRead()) return 0
        val cursor = prefs.getLong(KEY_CURSOR, 0L)
        if (cursor == 0L) {
            prefs.edit().putLong(KEY_CURSOR, System.currentTimeMillis()).apply()
            return 0
        }
        val inputs = readInbox(cursor)
        inputs.forEach { pipeline.ingest(it) }
        inputs.maxOfOrNull { it.receivedAt }?.let { prefs.edit().putLong(KEY_CURSOR, maxOf(it, cursor)).apply() }
        return inputs.size
    }

    data class ImportResult(val messages: Int, val outcomes: Map<IngestOutcome, Int>)

    /** One-time history import of the last [months] months. Safe to repeat: duplicates are skipped. */
    suspend fun importHistory(months: Long, onProgress: (Int, Int) -> Unit): ImportResult {
        val since = java.time.ZonedDateTime.now().minusMonths(months).toInstant().toEpochMilli()
        val inputs = readInbox(since)
        val counts = mutableMapOf<IngestOutcome, Int>()
        inputs.forEachIndexed { i, input ->
            val outcome = pipeline.ingest(input)
            counts[outcome] = (counts[outcome] ?: 0) + 1
            if (i % 10 == 0 || i == inputs.lastIndex) onProgress(i + 1, inputs.size)
        }
        if (prefs.getLong(KEY_CURSOR, 0L) == 0L) prefs.edit().putLong(KEY_CURSOR, System.currentTimeMillis()).apply()
        return ImportResult(inputs.size, counts)
    }

    private companion object {
        const val KEY_CURSOR = "sms_cursor"
    }
}

/** Daily safety-net sweep. Runs ONLY while the phone is charging, so it costs no battery. */
class SweepJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val c = applicationContext.container
        c.appScope.launch {
            try {
                c.smsSweeper.sweep()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 4201

        fun ensureScheduled(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) != null) return
            js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, SweepJobService::class.java))
                    .setRequiresCharging(true)
                    .setPeriodic(24 * 60 * 60 * 1000L)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}

/** What the capture health indicator shows. */
object CaptureStatus {
    fun smsAllowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun notificationsAllowed(context: Context): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
}
