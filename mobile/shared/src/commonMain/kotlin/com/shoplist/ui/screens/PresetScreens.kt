package com.shoplist.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.shoplist.data.ApiClient
import com.shoplist.data.Preset
import com.shoplist.data.PresetBody
import com.shoplist.data.PresetItem
import com.shoplist.resources.*
import com.shoplist.ui.Navigator
import com.shoplist.ui.Screen
import com.shoplist.ui.components.BackButton
import com.shoplist.ui.components.ConfirmDialog
import com.shoplist.ui.components.EmptyState
import com.shoplist.ui.components.ErrorBox
import com.shoplist.ui.components.LoadingBox
import com.shoplist.ui.components.launchAction
import com.shoplist.ui.components.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// ---------------------------------------------------------------------------------------------
// "My presets": list
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetsScreen(api: ApiClient, nav: Navigator) {
    var presets by remember { mutableStateOf<List<Preset>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        try {
            presets = api.presets()
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.userMessage()
        }
    }
    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.presets_title)) },
                navigationIcon = { BackButton { nav.pop() } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { nav.push(Screen.PresetEdit(null)) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(Res.string.new_preset)) },
            )
        },
    ) { padding ->
        val current = presets
        when {
            current == null && error != null -> ErrorBox(error!!, onRetry = {
                error = null
                scope.launch { load() }
            }, Modifier.padding(padding))
            current == null -> LoadingBox(Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        stringResource(Res.string.presets_explain),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (current.isEmpty()) item { EmptyState(stringResource(Res.string.no_presets)) }
                items(current, key = { it.id }) { preset ->
                    Card(Modifier.fillMaxWidth().clickable { nav.push(Screen.PresetEdit(preset)) }) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(preset.name, style = MaterialTheme.typography.titleMedium)
                            preset.description?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                preset.items.joinToString(" · ") { it.name },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Create / edit a preset
// ---------------------------------------------------------------------------------------------

private class EditableItem(name: String = "", quantity: String = "", note: String = "") {
    var name by mutableStateOf(name)
    var quantity by mutableStateOf(quantity)
    var note by mutableStateOf(note)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetEditScreen(api: ApiClient, preset: Preset?, nav: Navigator) {
    var name by remember { mutableStateOf(preset?.name.orEmpty()) }
    var description by remember { mutableStateOf(preset?.description.orEmpty()) }
    val rows = remember {
        mutableStateListOf<EditableItem>().apply {
            preset?.items?.forEach { add(EditableItem(it.name, it.quantity.orEmpty(), it.note.orEmpty())) }
            if (isEmpty()) add(EditableItem())
        }
    }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun save() {
        if (name.isBlank() || saving) return
        saving = true
        val body = PresetBody(
            name = name.trim(),
            description = description.trim().ifEmpty { null },
            items = rows.filter { it.name.isNotBlank() }.map {
                PresetItem(
                    name = it.name.trim(),
                    quantity = it.quantity.trim().ifEmpty { null },
                    note = it.note.trim().ifEmpty { null },
                )
            },
        )
        scope.launchAction(snackbar, onError = { saving = false }) {
            if (preset == null) api.createPreset(body) else api.updatePreset(preset.id, body)
            nav.pop()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (preset == null) Res.string.new_preset else Res.string.edit_preset)) },
                navigationIcon = { BackButton { nav.pop() } },
                actions = {
                    if (preset != null) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(Res.string.delete))
                        }
                    }
                    TextButton(onClick = ::save, enabled = name.isNotBlank() && !saving) {
                        Text(stringResource(Res.string.save))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(100) },
                    label = { Text(stringResource(Res.string.preset_name)) },
                    isError = name.isBlank(),
                    supportingText = if (name.isBlank()) {
                        { Text(stringResource(Res.string.preset_needs_name)) }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(1000) },
                    label = { Text(stringResource(Res.string.description)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Text(
                    stringResource(Res.string.preset_items),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            itemsIndexed(rows) { index, row ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = row.name,
                        onValueChange = { row.name = it.take(200) },
                        placeholder = { Text(stringResource(Res.string.item_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = row.quantity,
                        onValueChange = { row.quantity = it.take(50) },
                        placeholder = { Text(stringResource(Res.string.quantity)) },
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                    IconButton(onClick = { rows.removeAt(index) }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.delete))
                    }
                }
            }
            item {
                OutlinedButton(onClick = { rows.add(EditableItem()) }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(stringResource(Res.string.add_preset_item), Modifier.padding(start = 8.dp))
                }
            }
        }
    }

    if (confirmDelete && preset != null) {
        ConfirmDialog(
            text = stringResource(Res.string.confirm_delete_preset, preset.name),
            confirmText = stringResource(Res.string.delete),
            onDismiss = { confirmDelete = false },
        ) {
            confirmDelete = false
            scope.launchAction(snackbar) {
                api.deletePreset(preset.id)
                nav.pop()
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Bottom sheet on a list: pick a preset, untick what you already have, add the rest
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApplyPresetSheet(
    api: ApiClient,
    onDismiss: () -> Unit,
    onApply: (preset: Preset, itemIds: List<String>) -> Unit,
) {
    var presets by remember { mutableStateOf<List<Preset>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Preset?>(null) }
    val selected = remember { mutableStateListOf<String>() }

    LaunchedEffect(Unit) {
        try {
            presets = api.presets()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.userMessage()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            val preset = chosen
            if (preset == null) {
                Text(
                    stringResource(Res.string.choose_preset),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                val list = presets
                when {
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(24.dp))
                    list == null -> CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally))
                    list.isEmpty() -> EmptyState(stringResource(Res.string.no_presets))
                    else -> LazyColumn(Modifier.heightIn(max = 480.dp)) {
                        items(list, key = { it.id }) { p ->
                            ListItem(
                                headlineContent = { Text(p.name) },
                                supportingContent = { Text(stringResource(Res.string.preset_items_count, p.items.size)) },
                                leadingContent = { Icon(Icons.Filled.Bookmark, contentDescription = null) },
                                modifier = Modifier.clickable {
                                    chosen = p
                                    selected.clear()
                                    selected.addAll(p.items.mapNotNull { it.id })
                                },
                            )
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BackButton { chosen = null }
                    Text(preset.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    val all = preset.items.mapNotNull { it.id }
                    TextButton(onClick = {
                        if (selected.size == all.size) selected.clear() else {
                            selected.clear()
                            selected.addAll(all)
                        }
                    }) { Text(stringResource(Res.string.select_all)) }
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(preset.items, key = { it.id ?: it.name }) { item ->
                        val id = item.id ?: return@items
                        val isSelected = id in selected
                        val details = listOfNotNull(item.quantity, item.note).joinToString(" · ")
                        ListItem(
                            headlineContent = { Text(item.name) },
                            supportingContent = if (details.isNotEmpty()) {
                                { Text(details) }
                            } else null,
                            leadingContent = {
                                Checkbox(checked = isSelected, onCheckedChange = { if (it) selected.add(id) else selected.remove(id) })
                            },
                            modifier = Modifier.clickable { if (isSelected) selected.remove(id) else selected.add(id) },
                        )
                    }
                }
                Button(
                    onClick = { onApply(preset, selected.toList()) },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                ) { Text(stringResource(Res.string.add_selected, selected.size)) }
            }
        }
    }
}
