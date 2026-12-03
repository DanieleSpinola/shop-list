package com.shoplist.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.shoplist.data.ApiClient
import com.shoplist.data.InvitePreview
import com.shoplist.resources.*
import com.shoplist.ui.Navigator
import com.shoplist.ui.Screen
import com.shoplist.ui.components.BackButton
import com.shoplist.ui.components.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JoinScreen(api: ApiClient, initialCode: String?, nav: Navigator) {
    var code by remember { mutableStateOf(initialCode.orEmpty()) }
    var preview by remember { mutableStateOf<InvitePreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun runAction(block: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = e.userMessage()
            } finally {
                busy = false
            }
        }
    }

    fun check() = runAction { preview = api.previewInvite(code) }

    LaunchedEffect(Unit) { if (code.isNotBlank()) check() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.join_group)) },
                navigationIcon = { BackButton { nav.pop() } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(32); preview = null },
                label = { Text(stringResource(Res.string.invite_code)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val p = preview
            if (p == null) {
                Button(onClick = ::check, enabled = code.length >= 4 && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.check_code))
                }
            } else {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            if (p.invitedBy != null) {
                                stringResource(Res.string.invite_preview, p.invitedBy, p.groupName, p.memberCount)
                            } else {
                                stringResource(Res.string.invite_preview_anon, p.groupName, p.memberCount)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (p.alreadyMember) {
                            Text(stringResource(Res.string.already_member), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedButton(onClick = { nav.replace(Screen.Group(p.groupId)) }) {
                                Text(stringResource(Res.string.open_group))
                            }
                        } else {
                            Button(
                                onClick = {
                                    runAction {
                                        val group = api.acceptInvite(p.code)
                                        nav.replace(Screen.Group(group.id))
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(Res.string.join)) }
                        }
                    }
                }
            }
        }
    }
}
