package com.personal.fintrack.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.net.Uri
import com.personal.fintrack.container
import com.personal.fintrack.data.ThemeMode
import com.personal.fintrack.data.WrongPasswordException
import com.personal.fintrack.ui.components.Dropdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private enum class PasswordMode { EXPORT, RESTORE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onCategories: () -> Unit, onCapture: () -> Unit, onReview: () -> Unit) {
    val c = LocalContext.current.container
    val appLock by c.settings.appLock.collectAsStateWithLifecycle()
    val theme by c.settings.theme.collectAsStateWithLifecycle()
    val demoCount by c.repo.demoCount().collectAsStateWithLifecycle(initialValue = 0)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var passwordMode by remember { mutableStateOf<PasswordMode?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) { pendingUri = uri; passwordMode = PasswordMode.EXPORT }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pendingUri = uri; passwordMode = PasswordMode.RESTORE }
    }

    fun launchTask(block: suspend () -> String) {
        busy = true
        scope.launch {
            val msg = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: WrongPasswordException) {
                "Wrong password, or the file is damaged"
            } catch (e: Exception) {
                "Failed: ${e.message ?: e.javaClass.simpleName}"
            }
            busy = false
            snackbar.showSnackbar(msg)
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Settings") }) },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Header("Security & privacy")
            ListItem(
                headlineContent = { Text("App lock") },
                supportingContent = { Text("Ask for fingerprint or phone PIN when opening the app") },
                trailingContent = { Switch(checked = appLock, onCheckedChange = c.settings::setAppLock) },
            )
            ListItem(
                headlineContent = { Text("Offline only") },
                supportingContent = {
                    Text("This app has no internet permission. Android blocks it from sending any data off your phone.")
                },
                leadingContent = { Text("🛡️") },
            )

            HorizontalDivider()
            Header("Automatic capture")
            ListItem(
                modifier = Modifier.clickable(onClick = onCapture),
                headlineContent = { Text("Bank SMS & payment notifications") },
                supportingContent = { Text("Permissions, status, and importing past SMS") },
            )
            ListItem(
                modifier = Modifier.clickable(onClick = onReview),
                headlineContent = { Text("Review inbox") },
                supportingContent = { Text("Captured payments waiting for a quick check") },
            )

            HorizontalDivider()
            Header("Appearance")
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Dropdown("Theme", ThemeMode.entries, theme, { it.label }, c.settings::setTheme)
            }

            HorizontalDivider()
            Header("Data")
            ListItem(
                modifier = Modifier.clickable(onClick = onCategories),
                headlineContent = { Text("Categories") },
                supportingContent = { Text("Add, rename, recolour or archive categories") },
            )
            ListItem(
                modifier = Modifier.clickable(enabled = !busy) { createDoc.launch("fintrack-backup-${LocalDate.now()}.ftbk") },
                headlineContent = { Text("Back up") },
                supportingContent = { Text("Save an encrypted backup file to your phone or SD card. Keep it somewhere safe — if you clear the app's data or change phones, this is how you get it back.") },
            )
            ListItem(
                modifier = Modifier.clickable(enabled = !busy) { openDoc.launch(arrayOf("*/*")) },
                headlineContent = { Text("Restore from backup") },
                supportingContent = { Text("Replaces everything in the app with the backup's contents") },
            )

            HorizontalDivider()
            Header("Try the app")
            if (demoCount == 0) {
                ListItem(
                    modifier = Modifier.clickable(enabled = !busy) {
                        launchTask { c.repo.loadDemoData(); "Demo data loaded — check the Home tab" }
                    },
                    headlineContent = { Text("Load demo data") },
                    supportingContent = { Text("Adds 3 months of sample transactions so you can preview the dashboard. Remove it any time.") },
                )
            } else {
                ListItem(
                    modifier = Modifier.clickable(enabled = !busy) {
                        launchTask { "Removed ${c.repo.removeDemoData()} demo transactions" }
                    },
                    headlineContent = { Text("Remove demo data") },
                    supportingContent = { Text("$demoCount sample transactions. Your own entries are kept.") },
                )
            }
            ListItem(
                modifier = Modifier.clickable(enabled = !busy) { confirmClear = true },
                headlineContent = { Text("Erase all data", color = MaterialTheme.colorScheme.error) },
                supportingContent = { Text("Deletes every transaction, account and category, then restores the defaults") },
            )

            Text(
                "FinTrack 0.4.0 · Phase 3a",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    passwordMode?.let { mode ->
        PasswordDialog(
            mode = mode,
            onDismiss = { passwordMode = null; pendingUri = null },
            onConfirm = { password ->
                val uri = pendingUri ?: return@PasswordDialog
                passwordMode = null; pendingUri = null
                launchTask {
                    if (mode == PasswordMode.EXPORT) {
                        val s = c.backup.export(uri, password)
                        "Backed up ${s.transactions} transactions"
                    } else {
                        val s = c.backup.restore(uri, password)
                        "Restored ${s.transactions} transactions and ${s.accounts} accounts"
                    }
                }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Erase all data?") },
            text = { Text("Everything in the app will be permanently deleted. Make a backup first if you might need it.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    launchTask { c.repo.clearAllData(); "All data erased" }
                }) { Text("Erase", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun PasswordDialog(mode: PasswordMode, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val export = mode == PasswordMode.EXPORT
    val valid = if (export) pw.length >= 6 && pw == pw2 else pw.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (export) "Protect backup with a password" else "Backup password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (export) {
                    Text(
                        "You'll need this password to restore. It can't be recovered if you forget it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedTextField(
                    value = pw, onValueChange = { pw = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = if (export) ({ Text("At least 6 characters") }) else null,
                )
                if (export) {
                    OutlinedTextField(
                        value = pw2, onValueChange = { pw2 = it }, label = { Text("Repeat password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = pw2.isNotEmpty() && pw2 != pw,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(pw.toCharArray()) }) { Text(if (export) "Back up" else "Restore") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
