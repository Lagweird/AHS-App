package org.americanheritageschool.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import io.github.jan.supabase.auth.handleDeeplinks
import org.americanheritageschool.app.core.supabase
import org.americanheritageschool.app.ui.AhsTheme
import org.americanheritageschool.app.ui.LocalSession
import org.americanheritageschool.app.ui.RootScreen

class MainActivity : ComponentActivity() {
    private val session get() = (application as AhsApplication).session

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleAuthRedirect(intent)
        setContent {
            CompositionLocalProvider(LocalSession provides session) {
                AhsTheme(session.theme) { RootScreen() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAuthRedirect(intent)
    }

    /** `ahsapp://auth-callback?code=…` from the Microsoft sign-in Custom Tab. */
    private fun handleAuthRedirect(intent: Intent?) {
        if (intent?.data?.scheme != "ahsapp") return
        supabase.handleDeeplinks(intent) { session.onExternalSignIn() }
    }
}
