package com.shoplist.ui

import androidx.compose.runtime.mutableStateListOf
import com.shoplist.data.Preset

sealed interface Screen {
    data class Auth(val sessionExpired: Boolean = false) : Screen
    data object Home : Screen
    data class Group(val groupId: String) : Screen
    data class ShoppingList(val listId: String) : Screen
    data class Join(val code: String? = null) : Screen
    data object Presets : Screen
    /** `preset == null` creates a new one. */
    data class PresetEdit(val preset: Preset?) : Screen
}

/** Minimal back stack; no navigation library needed for a handful of screens. */
class Navigator(start: Screen) {
    private val stack = mutableStateListOf(start)

    val current: Screen get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun push(screen: Screen) {
        stack.add(screen)
    }

    fun pop() {
        if (canGoBack) stack.removeAt(stack.lastIndex)
    }

    fun replace(screen: Screen) {
        stack[stack.lastIndex] = screen
    }

    fun resetTo(screen: Screen) {
        stack.clear()
        stack.add(screen)
    }
}
