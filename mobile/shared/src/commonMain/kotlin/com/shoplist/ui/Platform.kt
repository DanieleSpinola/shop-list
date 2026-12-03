package com.shoplist.ui

import androidx.compose.runtime.Composable

/** System back gesture/button (Android). iOS relies on the in-app back buttons. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)
