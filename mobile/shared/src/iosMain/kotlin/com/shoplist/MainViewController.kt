package com.shoplist

import androidx.compose.ui.window.ComposeUIViewController
import com.shoplist.data.KeyValueStore
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIViewController

/** Entry point used by the SwiftUI app (iosApp/iosApp/ContentView.swift). */
fun MainViewController(): UIViewController = ComposeUIViewController { App(IosKeyValueStore()) }

/** Called from Swift's onOpenURL for `shoplist://join/<code>` links. */
fun handleDeepLink(url: String) = DeepLinks.handle(url)

/**
 * NSUserDefaults-backed store. Fine for a first version; consider moving the refresh token to
 * the Keychain before publishing on the App Store.
 */
class IosKeyValueStore : KeyValueStore {
    private val defaults = NSUserDefaults.standardUserDefaults

    override fun get(key: String): String? = defaults.stringForKey(key)

    override fun put(key: String, value: String?) {
        if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, forKey = key)
    }
}
