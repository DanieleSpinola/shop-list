package com.shoplist.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shoplist.data.ApiClient
import com.shoplist.data.Item
import com.shoplist.data.ItemCreate
import com.shoplist.data.ItemUpdate
import com.shoplist.data.ListEvent
import com.shoplist.data.listEvents
import com.shoplist.resources.*
import com.shoplist.ui.Navigator
import com.shoplist.ui.components.BackButton
import com.shoplist.ui.components.ConfirmDialog
import com.shoplist.ui.components.ErrorBox
import com.shoplist.ui.components.LoadingBox
import com.shoplist.ui.components.TextPromptDialog
import com.shoplist.ui.components.launchAction
import com.shoplist.ui.components.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private sealed interface ListDialog {
    data object Rename : ListDialog
    data object Delete : ListDialog
    data object ApplyPreset : ListDialog
    data class Edit(val item: Item) : ListDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(api: ApiClient, listId: String, nav: Navigator) {
    var name by remember { mutableStateOf("") }
    var groupName by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val listItems = remember { mutableStateListOf<Item>() }
    var memberNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var dialog by remember { mutableStateOf<ListDialog?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun upsert(item: Item) {
        val index = listItems.indexOfFirst { it.id == item.id }
        if (index >= 0) listItems[index] = item else listItems.add(item)
    }

    suspend fun load() {
        try {
            val detail = api.list(listId)
            name = detail.name
            groupName = detail.groupName
            listItems.clear()
            listItems.addAll(detail.items)
            loaded = true
            error = null
            if (memberNames.isEmpty()) {
                memberNames = api.group(detail.groupId).members.associate { it.userId to it.displayName }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!loaded) error = e.userMessage() else snackbar.showSnackbar(e.userMessage())
        }
    }

    LaunchedEffect(listId) {
        load()
        // Live updates. Every (re)connect reloads to catch up on changes missed while offline.
        api.listEvents(listId).collect { event ->
            when (event) {
                ListEvent.Connected -> if (loaded) load()
                is ListEvent.ItemUpserted -> upsert(event.item)
                is ListEvent.ItemDeleted -> listItems.removeAll { it.id == event.id }
                is ListEvent.ItemsCleared -> listItems.removeAll { it.id in event.ids }
                is ListEvent.Renamed -> name = event.name
                ListEvent.ListDeleted -> {
                    snackbar.showSnackbar(getString(Res.string.list_gone))
                    nav.pop()
                }
            }
        }
    }

    val open = listItems.filter { !it.isChecked }.sortedBy { it.createdAt }
    val bought = listItems.filter { it.isChecked }.sortedBy { it.createdAt }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (groupName.isNotEmpty()) {
                            Text(
                                groupName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = { BackButton { nav.pop() } },
                actions = {
                    IconButton(onClick = { dialog = ListDialog.ApplyPreset }, enabled = loaded) {
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = stringResource(Res.string.add_from_preset),
                        )
                    }
                    IconButton(onClick = { menuOpen = true }, enabled = loaded) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.add_from_preset)) },
                            onClick = { menuOpen = false; dialog = ListDialog.ApplyPreset },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.clear_bought)) },
                            enabled = bought.isNotEmpty(),
                            onClick = {
                                menuOpen = false
                                scope.launchAction(snackbar) {
                                    val result = api.clearChecked(listId)
                                    listItems.removeAll { it.id in result.deletedIds }
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.rename_list)) },
                            onClick = { menuOpen = false; dialog = ListDialog.Rename },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.delete_list), color = MaterialTheme.colorScheme.error) },
                            onClick = { menuOpen = false; dialog = ListDialog.Delete },
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (loaded) {
                QuickAddBar { itemName, quantity ->
                    scope.launchAction(snackbar) {
                        upsert(api.addItem(listId, ItemCreate(itemName, quantity.ifBlank { null })))
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            !loaded && error != null -> ErrorBox(error!!, onRetry = {
                error = null
                scope.launch { load() }
            }, Modifier.padding(padding))
            !loaded -> LoadingBox(Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                if (open.isEmpty()) {
                    item {
                        Text(
                            stringResource(Res.string.empty_list),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                items(open, key = { it.id }) { item ->
                    ItemRow(item, boughtBy = null, onToggle = { checked ->
                        upsert(item.copy(isChecked = checked)) // optimistic
                        scope.launchAction(snackbar, onError = { upsert(item) }) {
                            upsert(api.updateItem(item.id, ItemUpdate(isChecked = checked)))
                        }
                    }, onClick = { dialog = ListDialog.Edit(item) })
                }
                if (bought.isNotEmpty()) {
                    item(key = "bought-header") {
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(Res.string.bought_section, bought.size),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launchAction(snackbar) {
                                    val result = api.clearChecked(listId)
                                    listItems.removeAll { it.id in result.deletedIds }
                                }
                            }) { Text(stringResource(Res.string.clear_bought)) }
                        }
                    }
                    items(bought, key = { it.id }) { item ->
                        ItemRow(item, boughtBy = item.checkedBy?.let { memberNames[it] }, onToggle = { checked ->
                            upsert(item.copy(isChecked = checked))
                            scope.launchAction(snackbar, onError = { upsert(item) }) {
                                upsert(api.updateItem(item.id, ItemUpdate(isChecked = checked)))
                            }
                        }, onClick = { dialog = ListDialog.Edit(item) })
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        ListDialog.Rename -> TextPromptDialog(
            title = stringResource(Res.string.rename_list),
            label = stringResource(Res.string.list_name),
            confirmText = stringResource(Res.string.save),
            initial = name,
            onDismiss = { dialog = null },
        ) { newName ->
            dialog = null
            scope.launchAction(snackbar) { name = api.renameList(listId, newName).name }
        }
        ListDialog.Delete -> ConfirmDialog(
            text = stringResource(Res.string.confirm_delete_list, name),
            confirmText = stringResource(Res.string.delete),
            onDismiss = { dialog = null },
        ) {
            dialog = null
            scope.launchAction(snackbar) {
                api.deleteList(listId)
                nav.pop()
            }
        }
        is ListDialog.Edit -> ItemEditDialog(
            item = d.item,
            onDismiss = { dialog = null },
            onDelete = {
                dialog = null
                listItems.removeAll { it.id == d.item.id }
                scope.launchAction(snackbar, onError = { upsert(d.item) }) { api.deleteItem(d.item.id) }
            },
            onSave = { update ->
                dialog = null
                scope.launchAction(snackbar) { upsert(api.updateItem(d.item.id, update)) }
            },
        )
        ListDialog.ApplyPreset -> ApplyPresetSheet(
            api = api,
            onDismiss = { dialog = null },
            onApply = { preset, itemIds ->
                dialog = null
                scope.launchAction(snackbar) {
                    val result = api.applyPreset(listId, preset.id, itemIds)
                    (result.added + result.merged).forEach(::upsert)
                    snackbar.showSnackbar(
                        getString(Res.string.preset_applied, result.added.size, result.merged.size),
                    )
                }
            },
        )
    }
}

@Composable
private fun ItemRow(item: Item, boughtBy: String?, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = item.isChecked, onCheckedChange = onToggle)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (item.isChecked) TextDecoration.LineThrough else null,
                    color = if (item.isChecked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                item.quantity?.let {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
            item.note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            boughtBy?.let {
                Text(
                    stringResource(Res.string.bought_by, it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QuickAddBar(onAdd: (name: String, quantity: String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("") }
    fun submit() {
        if (text.isBlank()) return
        onAdd(text.trim(), quantity.trim())
        text = ""
        quantity = ""
    }
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(200) },
                placeholder = { Text(stringResource(Res.string.add_item_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = quantity,
                onValueChange = { quantity = it.take(50) },
                placeholder = { Text(stringResource(Res.string.quantity)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.width(96.dp),
            )
            FilledIconButton(onClick = ::submit, enabled = text.isNotBlank()) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(Res.string.add))
            }
        }
    }
}

@Composable
private fun ItemEditDialog(
    item: Item,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (ItemUpdate) -> Unit,
) {
    var name by remember { mutableStateOf(item.name) }
    var quantity by remember { mutableStateOf(item.quantity.orEmpty()) }
    var note by remember { mutableStateOf(item.note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.edit_item)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(200) },
                    label = { Text(stringResource(Res.string.item_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it.take(50) },
                    label = { Text(stringResource(Res.string.quantity)) },
                    placeholder = { Text(stringResource(Res.string.quantity_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(1000) },
                    label = { Text(stringResource(Res.string.note)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onDelete) {
                    Text(stringResource(Res.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                // Empty strings clear quantity/note on the server.
                onClick = { onSave(ItemUpdate(name = name.trim(), quantity = quantity.trim(), note = note.trim())) },
            ) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
