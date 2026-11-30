package com.personal.fintrack.ui.categories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fintrack.container
import com.personal.fintrack.data.PALETTE
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.CategoryType
import com.personal.fintrack.ui.accounts.ColorPicker
import com.personal.fintrack.ui.components.IconBadge
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(onBack: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val categories by repo.categories().collectAsStateWithLifecycle(initialValue = emptyList())
    var editing by remember { mutableStateOf<Category?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Categories") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editing = Category(name = "", icon = "🏷️", color = PALETTE[0])
            }) { Icon(Icons.Filled.Add, "Add category") }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            CategoryType.entries.forEach { type ->
                item {
                    Text(
                        if (type == CategoryType.EXPENSE) "Spending" else "Income",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(categories.filter { it.type == type }, key = { it.id }) { c ->
                    ListItem(
                        modifier = Modifier.clickable { editing = c },
                        leadingContent = { IconBadge(c.icon, c.color) },
                        headlineContent = { Text(c.name) },
                        supportingContent = {
                            val notes = listOfNotNull(
                                "Not counted as spending".takeIf { c.excludedFromSpend },
                                "Archived".takeIf { c.archived },
                            )
                            if (notes.isNotEmpty()) Text(notes.joinToString(" · "))
                        },
                    )
                }
            }
        }
    }

    editing?.let { c ->
        CategoryDialog(
            initial = c,
            onDismiss = { editing = null },
            onSave = { scope.launch { repo.saveCategory(it); editing = null } },
        )
    }
}

@Composable
private fun CategoryDialog(initial: Category, onDismiss: () -> Unit, onSave: (Category) -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var icon by remember { mutableStateOf(initial.icon) }
    var color by remember { mutableStateOf(initial.color) }
    var type by remember { mutableStateOf(initial.type) }
    var excluded by remember { mutableStateOf(initial.excludedFromSpend) }
    var archived by remember { mutableStateOf(initial.archived) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "New category" else "Edit category") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = icon,
                        onValueChange = { if (it.codePointCount(0, it.length) <= 2) icon = it },
                        label = { Text("Emoji") },
                        singleLine = true,
                        modifier = Modifier.weight(0.35f),
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.weight(0.65f),
                    )
                }
                if (initial.id == 0L) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        CategoryType.entries.forEachIndexed { i, t ->
                            SegmentedButton(
                                selected = type == t,
                                onClick = { type = t },
                                shape = SegmentedButtonDefaults.itemShape(i, CategoryType.entries.size),
                            ) { Text(if (t == CategoryType.EXPENSE) "Spending" else "Income") }
                        }
                    }
                }
                ColorPicker(color) { color = it }
                if (type == CategoryType.EXPENSE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Don't count as spending (e.g. investments)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = excluded, onCheckedChange = { excluded = it })
                    }
                }
                if (initial.id != 0L) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Archived (hide from pickers)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = archived, onCheckedChange = { archived = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && icon.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(), icon = icon.trim(), color = color, type = type,
                            excludedFromSpend = type == CategoryType.EXPENSE && excluded, archived = archived,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
