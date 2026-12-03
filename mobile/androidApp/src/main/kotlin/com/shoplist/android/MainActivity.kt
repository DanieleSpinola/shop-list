package com.shoplist.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.shoplist.AndroidKeyValueStore
import com.shoplist.App
import com.shoplist.DeepLinks

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) DeepLinks.handle(intent?.dataString)
        val store = AndroidKeyValueStore(this)
        setContent { App(store) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        DeepLinks.handle(intent.dataString)
    }
}
