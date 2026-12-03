package com.shoplist.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shoplist.data.ApiClient
import com.shoplist.data.GroupSummary
import com.shoplist.data.ListSummary
import com.shoplist.data.Role
import com.shoplist.resources.*
import com.shoplist.ui.Navigator
import com.shoplist.ui.Screen
import com.shoplist.ui.components.EmptyState
import com.shoplist.ui.components.ErrorBox
import com.shoplist.ui.components.LoadingBox
import com.shoplist.ui.components.TextPromptDialog
import com.shoplist.ui.components.launchAction
import com.shoplist.ui.components.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(api: ApiClient, nav: Navigator) {
    var groups by remember { mutableStateOf<List<GroupSummary>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        try {
            groups = api.groups()
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (groups == null) error = e.userMessage() else snackbar.showSnackbar(e.userMessage())
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.my_groups)) },
                actions = {
                    IconButton(onClick = { nav.push(Screen.Presets) }) {
                        Icon(Icons.Filled.Bookmarks, contentDescription = stringResource(Res.string.my_presets))
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.join_group)) },
                            onClick = { menuOpen = false; nav.push(Screen.Join()) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.my_presets)) },
                            onClick = { menuOpen = false; nav.push(Screen.Presets) },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.sign_out)) },
                            onClick = {
                                menuOpen = false
                                scope.launch {
                                    api.logout()
                                    nav.resetTo(Screen.Auth())
                                }
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreate = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(Res.string.create_group)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val current = groups
        when {
            current == null && error != null -> ErrorBox(error!!, onRetry = {
                error = null
                scope.launch { load() }
            }, Modifier.padding(padding))
            current == null -> LoadingBox(Modifier.padding(padding))
            else -> PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    scope.launch { load(); refreshing = false }
                },
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (current.isEmpty()) {
                        item {
                            EmptyState(stringResource(Res.string.no_groups)) {
                                OutlinedButton(onClick = { nav.push(Screen.Join()) }) {
                                    Text(stringResource(Res.string.join_group))
                                }
                            }
                        }
                    }
                    items(current, key = { it.id }) { group ->
                        GroupCard(
                            group = group,
                            onOpenGroup = { nav.push(Screen.Group(group.id)) },
                            onOpenList = { nav.push(Screen.ShoppingList(it.id)) },
                        )
                    }
                }
            }
        }
    }

    if (showCreate) {
        TextPromptDialog(
            title = stringResource(Res.string.create_group),
            label = stringResource(Res.string.group_name),
            confirmText = stringResource(Res.string.create),
            onDismiss = { showCreate = false },
        ) { name ->
            showCreate = false
            scope.launchAction(snackbar) {
                val group = api.createGroup(name)
                load()
                nav.push(Screen.Group(group.id))
            }
        }
    }
}

@Composable
private fun GroupCard(group: GroupSummary, onOpenGroup: () -> Unit, onOpenList: (ListSummary) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.clickable(onClick = onOpenGroup).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    group.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (group.myRole != Role.MEMBER) {
                    AssistChip(onClick = onOpenGroup, label = { Text(roleLabel(group.myRole)) })
                }
            }
            Text(
                stringResource(Res.string.members_count, group.memberCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (group.lists.isEmpty()) {
            Text(
                stringResource(Res.string.no_lists),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
        } else {
            HorizontalDivider()
            group.lists.forEach { list ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenList(list) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(list.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (list.openItems > 0) stringResource(Res.string.open_items, list.openItems)
                        else stringResource(Res.string.all_done),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (list.openItems > 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun roleLabel(role: Role): String = stringResource(
    when (role) {
        Role.OWNER -> Res.string.role_owner
        Role.ADMIN -> Res.string.role_admin
        Role.MEMBER -> Res.string.role_member
    },
)
