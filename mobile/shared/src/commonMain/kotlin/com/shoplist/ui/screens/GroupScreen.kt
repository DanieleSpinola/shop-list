package com.shoplist.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shoplist.DeepLinks
import com.shoplist.data.ApiClient
import com.shoplist.data.GroupDetail
import com.shoplist.data.Invite
import com.shoplist.data.Member
import com.shoplist.data.Role
import com.shoplist.resources.*
import com.shoplist.ui.Navigator
import com.shoplist.ui.Screen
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

private sealed interface GroupDialog {
    data object NewList : GroupDialog
    data object Rename : GroupDialog
    data object Leave : GroupDialog
    data object Delete : GroupDialog
    data class RemoveMember(val member: Member) : GroupDialog
    data class MakeOwner(val member: Member) : GroupDialog
    data class ShowInvite(val invite: Invite) : GroupDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupScreen(api: ApiClient, groupId: String, nav: Navigator) {
    var group by remember { mutableStateOf<GroupDetail?>(null) }
    var invites by remember { mutableStateOf<List<Invite>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<GroupDialog?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val myId = api.currentUser?.id

    suspend fun load() {
        try {
            val g = api.group(groupId)
            group = g
            invites = if (g.myRole.canManage) api.invites(groupId) else emptyList()
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (group == null) error = e.userMessage() else snackbar.showSnackbar(e.userMessage())
        }
    }

    LaunchedEffect(groupId) { load() }

    val g = group
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(g?.name.orEmpty()) },
                navigationIcon = { BackButton { nav.pop() } },
                actions = {
                    if (g != null) {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (g.myRole.canManage) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.rename_group)) },
                                    onClick = { menuOpen = false; dialog = GroupDialog.Rename },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.leave_group)) },
                                onClick = { menuOpen = false; dialog = GroupDialog.Leave },
                            )
                            if (g.myRole == Role.OWNER) {
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(Res.string.delete_group), color = MaterialTheme.colorScheme.error)
                                    },
                                    onClick = { menuOpen = false; dialog = GroupDialog.Delete },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            g == null && error != null -> ErrorBox(error!!, onRetry = {
                error = null
                scope.launch { load() }
            }, Modifier.padding(padding))
            g == null -> LoadingBox(Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                // ----- lists -----
                item { SectionHeader(stringResource(Res.string.lists)) }
                items(g.lists, key = { "list-${it.id}" }) { list ->
                    ListItem(
                        headlineContent = { Text(list.name) },
                        supportingContent = {
                            Text(
                                if (list.openItems > 0) stringResource(Res.string.open_items, list.openItems)
                                else stringResource(Res.string.all_done),
                            )
                        },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = null) },
                        modifier = Modifier.clickable { nav.push(Screen.ShoppingList(list.id)) },
                    )
                }
                item {
                    TextButton(onClick = { dialog = GroupDialog.NewList }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text(stringResource(Res.string.new_list), Modifier.padding(start = 8.dp))
                    }
                }

                // ----- members -----
                item {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(
                        Modifier.fillMaxWidth().padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            SectionHeader("${stringResource(Res.string.members)} (${g.members.size})")
                        }
                        if (g.myRole.canManage) {
                            FilledTonalButton(onClick = {
                                scope.launchAction(snackbar) {
                                    val invite = api.createInvite(groupId)
                                    invites = listOf(invite) + invites
                                    dialog = GroupDialog.ShowInvite(invite)
                                }
                            }) {
                                Icon(Icons.Filled.PersonAdd, contentDescription = null)
                                Text(stringResource(Res.string.invite_members), Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
                items(g.members, key = { "member-${it.userId}" }) { member ->
                    MemberRow(
                        member = member,
                        isMe = member.userId == myId,
                        myRole = g.myRole,
                        onMakeAdmin = {
                            scope.launchAction(snackbar) { api.setRole(groupId, member.userId, Role.ADMIN); load() }
                        },
                        onRemoveAdmin = {
                            scope.launchAction(snackbar) { api.setRole(groupId, member.userId, Role.MEMBER); load() }
                        },
                        onMakeOwner = { dialog = GroupDialog.MakeOwner(member) },
                        onRemove = { dialog = GroupDialog.RemoveMember(member) },
                    )
                }

                // ----- invites (managers only) -----
                if (g.myRole.canManage && invites.isNotEmpty()) {
                    item {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        SectionHeader(stringResource(Res.string.active_invites))
                    }
                    items(invites, key = { "invite-${it.id}" }) { invite ->
                        ListItem(
                            headlineContent = { Text(invite.code, fontFamily = FontFamily.Monospace) },
                            supportingContent = {
                                Text(stringResource(Res.string.invite_details, invite.expiresAt.take(10), invite.useCount))
                            },
                            trailingContent = {
                                TextButton(onClick = {
                                    scope.launchAction(snackbar) {
                                        api.revokeInvite(invite.id)
                                        invites = invites.filterNot { it.id == invite.id }
                                    }
                                }) { Text(stringResource(Res.string.revoke)) }
                            },
                            modifier = Modifier.clickable { dialog = GroupDialog.ShowInvite(invite) },
                        )
                    }
                }
            }
        }
    }

    // ----- dialogs -----
    val current = g ?: return
    when (val d = dialog) {
        null -> Unit
        GroupDialog.NewList -> TextPromptDialog(
            title = stringResource(Res.string.new_list),
            label = stringResource(Res.string.list_name),
            confirmText = stringResource(Res.string.create),
            onDismiss = { dialog = null },
        ) { name ->
            dialog = null
            scope.launchAction(snackbar) {
                val list = api.createList(groupId, name)
                load()
                nav.push(Screen.ShoppingList(list.id))
            }
        }
        GroupDialog.Rename -> TextPromptDialog(
            title = stringResource(Res.string.rename_group),
            label = stringResource(Res.string.group_name),
            confirmText = stringResource(Res.string.save),
            initial = current.name,
            onDismiss = { dialog = null },
        ) { name ->
            dialog = null
            scope.launchAction(snackbar) { group = api.renameGroup(groupId, name) }
        }
        GroupDialog.Leave -> if (current.myRole == Role.OWNER) {
            AlertDialog(
                onDismissRequest = { dialog = null },
                text = { Text(stringResource(Res.string.owner_must_transfer)) },
                confirmButton = { TextButton(onClick = { dialog = null }) { Text("OK") } },
            )
        } else {
            ConfirmDialog(
                text = stringResource(Res.string.confirm_leave_group, current.name),
                confirmText = stringResource(Res.string.leave_group),
                onDismiss = { dialog = null },
            ) {
                dialog = null
                scope.launchAction(snackbar) {
                    api.leaveGroup(groupId)
                    nav.resetTo(Screen.Home)
                }
            }
        }
        GroupDialog.Delete -> ConfirmDialog(
            text = stringResource(Res.string.confirm_delete_group, current.name),
            confirmText = stringResource(Res.string.delete),
            onDismiss = { dialog = null },
        ) {
            dialog = null
            scope.launchAction(snackbar) {
                api.deleteGroup(groupId)
                nav.resetTo(Screen.Home)
            }
        }
        is GroupDialog.RemoveMember -> ConfirmDialog(
            text = stringResource(Res.string.confirm_remove_member, d.member.displayName),
            confirmText = stringResource(Res.string.remove_member),
            onDismiss = { dialog = null },
        ) {
            dialog = null
            scope.launchAction(snackbar) {
                api.removeMember(groupId, d.member.userId)
                load()
            }
        }
        is GroupDialog.MakeOwner -> ConfirmDialog(
            text = stringResource(Res.string.confirm_make_owner, d.member.displayName),
            confirmText = stringResource(Res.string.make_owner),
            destructive = false,
            onDismiss = { dialog = null },
        ) {
            dialog = null
            scope.launchAction(snackbar) {
                group = api.transferOwnership(groupId, d.member.userId)
                load()
            }
        }
        is GroupDialog.ShowInvite -> InviteDialog(
            groupName = current.name,
            invite = d.invite,
            onCopied = { scope.launch { snackbar.showSnackbar(getString(Res.string.copied)) } },
            onDismiss = { dialog = null },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun MemberRow(
    member: Member,
    isMe: Boolean,
    myRole: Role,
    onMakeAdmin: () -> Unit,
    onRemoveAdmin: () -> Unit,
    onMakeOwner: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // Mirrors the server rules (backend/app/routers/groups.py).
    val canPromote = !isMe && myRole.canManage && member.role == Role.MEMBER
    val canDemote = !isMe && myRole == Role.OWNER && member.role == Role.ADMIN
    val canTransfer = !isMe && myRole == Role.OWNER
    val canRemove = !isMe && member.role != Role.OWNER &&
        (myRole == Role.OWNER || (myRole == Role.ADMIN && member.role == Role.MEMBER))
    val hasActions = canPromote || canDemote || canTransfer || canRemove

    ListItem(
        headlineContent = {
            Text(if (isMe) "${member.displayName} ${stringResource(Res.string.you)}" else member.displayName)
        },
        supportingContent = { Text(member.email) },
        leadingContent = { Icon(Icons.Filled.Person, contentDescription = null) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    roleLabel(member.role),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (member.role == Role.MEMBER) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
                    fontWeight = if (member.role == Role.OWNER) FontWeight.Bold else FontWeight.Normal,
                )
                if (hasActions) {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (canPromote) DropdownMenuItem(
                                text = { Text(stringResource(Res.string.make_admin)) },
                                onClick = { menuOpen = false; onMakeAdmin() },
                            )
                            if (canDemote) DropdownMenuItem(
                                text = { Text(stringResource(Res.string.remove_admin)) },
                                onClick = { menuOpen = false; onRemoveAdmin() },
                            )
                            if (canTransfer) DropdownMenuItem(
                                text = { Text(stringResource(Res.string.make_owner)) },
                                onClick = { menuOpen = false; onMakeOwner() },
                            )
                            if (canRemove) DropdownMenuItem(
                                text = { Text(stringResource(Res.string.remove_member), color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; onRemove() },
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun InviteDialog(groupName: String, invite: Invite, onCopied: () -> Unit, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val link = DeepLinks.inviteLink(invite.code)
    val shareText = stringResource(Res.string.invite_share_text, groupName, link, invite.code)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.invite_title, groupName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.invite_explain))
                Text(
                    invite.code,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(link, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(shareText))
                onDismiss()
                onCopied()
            }) { Text(stringResource(Res.string.copy_link)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
