package com.shoplist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.shoplist.data.ApiClient
import com.shoplist.data.KeyValueStore
import com.shoplist.data.SessionStore
import com.shoplist.ui.Navigator
import com.shoplist.ui.PlatformBackHandler
import com.shoplist.ui.Screen
import com.shoplist.ui.ShopListTheme
import com.shoplist.ui.screens.AuthScreen
import com.shoplist.ui.screens.GroupScreen
import com.shoplist.ui.screens.HomeScreen
import com.shoplist.ui.screens.JoinScreen
import com.shoplist.ui.screens.ListScreen
import com.shoplist.ui.screens.PresetEditScreen
import com.shoplist.ui.screens.PresetsScreen

@Composable
fun App(store: KeyValueStore) {
    val api = remember { ApiClient(SessionStore(store)) }
    val nav = remember { Navigator(if (api.isLoggedIn) Screen.Home else Screen.Auth()) }
    val expired by api.sessionExpired.collectAsState()
    val pendingInvite by DeepLinks.pendingInvite.collectAsState()

    LaunchedEffect(expired) {
        if (expired) nav.resetTo(Screen.Auth(sessionExpired = true))
    }
    // Open invite links once the user is signed in.
    LaunchedEffect(pendingInvite, nav.current) {
        val code = pendingInvite
        if (code != null && nav.current !is Screen.Auth) {
            DeepLinks.consume()
            nav.push(Screen.Join(code))
        }
    }

    ShopListTheme {
        PlatformBackHandler(enabled = nav.canGoBack) { nav.pop() }
        when (val screen = nav.current) {
            is Screen.Auth -> AuthScreen(api, screen.sessionExpired) { nav.resetTo(Screen.Home) }
            Screen.Home -> HomeScreen(api, nav)
            is Screen.Group -> GroupScreen(api, screen.groupId, nav)
            is Screen.ShoppingList -> ListScreen(api, screen.listId, nav)
            is Screen.Join -> JoinScreen(api, screen.code, nav)
            Screen.Presets -> PresetsScreen(api, nav)
            is Screen.PresetEdit -> PresetEditScreen(api, screen.preset, nav)
        }
    }
}
