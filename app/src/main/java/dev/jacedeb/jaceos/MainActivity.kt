package dev.jacedeb.jaceos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent

class MainActivity : ComponentActivity() {
    private val vm: JaceViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        UpdateCheck.schedule(this)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("check_updates_now", false)) UpdateCheck.runNow(this)
        askForNotifications()
        setContent {
            JaceTheme {
                HomeScreen(
                    vm = vm,
                    openSignIn = ::openInTab,
                    openWeb = { url -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
                    openApp = { pkg -> packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } },
                    allowInstalls = {
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    },
                    uninstall = { pkg ->
                        @Suppress("DEPRECATION")
                        startActivity(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:$pkg")))
                    },
                    notificationsOn = {
                        getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
                    },
                    turnOnNotifications = {
                        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                    },
                    toast = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() },
                )
            }
        }
    }

    /** Android 13+: notifications need your OK. Asked once; you can change it in Settings. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** Jace's sign-in page in a Custom Tab: your browser, so an existing Jace sign-in is reused. */
    private fun openInTab(url: String) {
        val colors = CustomTabColorSchemeParams.Builder().setToolbarColor(0xFF0F1114.toInt()).build()
        val tab = CustomTabsIntent.Builder()
            .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
            .setDefaultColorSchemeParams(colors)
            .setShowTitle(true)
            .build()
        try {
            tab.launchUrl(this, Uri.parse(url))
        } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
}
