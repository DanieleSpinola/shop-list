package com.shoplist

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Invite links look like `shoplist://join/ABCDEFGHJK`. The platform layers (Android intent,
 * iOS onOpenURL) call [handle]; the app consumes the pending code once the user is signed in.
 */
object DeepLinks {
    const val SCHEME = "shoplist"
    private val _pendingInvite = MutableStateFlow<String?>(null)
    val pendingInvite: StateFlow<String?> = _pendingInvite.asStateFlow()

    fun inviteLink(code: String) = "$SCHEME://join/$code"

    fun handle(url: String?) {
        parseInviteCode(url)?.let { _pendingInvite.value = it }
    }

    fun consume() {
        _pendingInvite.value = null
    }

    fun parseInviteCode(url: String?): String? {
        if (url == null) return null
        val prefix = "$SCHEME://join/"
        if (!url.startsWith(prefix, ignoreCase = true)) return null
        return url.substring(prefix.length).substringBefore('?').trim('/').uppercase().ifBlank { null }
    }
}
