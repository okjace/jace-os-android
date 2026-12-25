package dev.jacedeb.jaceos

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: JaceViewModel,
    openSignIn: (String) -> Unit,
    openWeb: (String) -> Unit,
    openApp: (String) -> Unit,
    allowInstalls: () -> Unit,
    uninstall: (String) -> Unit,
    notificationsOn: () -> Boolean,
    turnOnNotifications: () -> Unit,
    toast: (String) -> Unit,
) {
    var canInstall by remember { mutableStateOf(vm.installer.allowed()) }
    var notify by remember { mutableStateOf(notificationsOn()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canInstall = vm.installer.allowed()
        notify = notificationsOn()
        vm.refreshIfStale()
    }
    LaunchedEffect(vm.message) {
        vm.message?.let { toast(it); vm.message = null }
    }

    val android = vm.apps.filter { it.release != null }
    val soon = vm.apps.filter { it.release == null }
    val updates = android.count { it.updateAvailable }
    val insets = WindowInsets.safeDrawing.asPaddingValues()

    PullToRefreshBox(isRefreshing = vm.loading, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Jace.bg)
            .background(Brush.radialGradient(listOf(Jace.wallA.copy(alpha = .55f), Color.Transparent), Offset(0f, 0f), 1100f))
    ) {
        LazyColumn(
            contentPadding = PaddingValues(
                start = 18.dp, end = 18.dp,
                top = insets.calculateTopPadding() + 18.dp,
                bottom = insets.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Jace",
                            fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = Jace.text, letterSpacing = (-0.6).sp,
                        )
                        Text("Your Jace account and Jace's apps on this phone.", color = Jace.soft, fontSize = 14.5.sp)
                    }
                    IconButton(onClick = vm::refresh, enabled = !vm.loading) {
                        if (vm.loading) CircularProgressIndicator(Modifier.size(20.dp), color = Jace.accent, strokeWidth = 2.5.dp)
                        else Icon(Icons.Rounded.Refresh, "Check for updates", tint = Jace.soft)
                    }
                }
                Spacer(Modifier.height(20.dp))
                AccountCard(vm, openSignIn)
                if (!canInstall) {
                    Spacer(Modifier.height(12.dp))
                    AllowInstallsCard(allowInstalls)
                }
                if (!notify) {
                    Spacer(Modifier.height(12.dp))
                    NotificationsCard(turnOnNotifications)
                }
            }

            if (vm.loadError != null && vm.apps.isEmpty()) {
                item {
                    Label("JACE APPS")
                    Card { Text(vm.loadError!!, color = Jace.soft, modifier = Modifier.padding(16.dp), fontSize = 14.5.sp) }
                }
            }

            if (android.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Box(Modifier.weight(1f)) { Label(if (updates > 0) "ON ANDROID · $updates UPDATE${if (updates > 1) "S" else ""}" else "ON ANDROID") }
                        if (updates > 0) {
                            Box(Modifier.padding(bottom = 6.dp)) {
                                if (vm.updatingAll) Text("Updating…", color = Jace.dim, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                                else PillButton("Update all", primary = true, onClick = { if (canInstall) vm.updateAll() else allowInstalls() })
                            }
                        }
                    }
                }
                item {
                    Card {
                        android.forEachIndexed { i, app ->
                            if (i > 0) Divider()
                            AppRow(app, vm.tasks[app.name], canInstall,
                                onInstall = { if (canInstall) vm.install(app) else allowInstalls() },
                                onOpen = { app.packageName?.let(openApp) },
                                onUninstall = { app.packageName?.let(uninstall) },
                                onDismiss = { vm.dismiss(app) })
                        }
                    }
                }
            }

            if (soon.isNotEmpty()) {
                item {
                    Label("COMING SOON TO ANDROID")
                    Text(
                        "These don't have an Android app yet. You can use them on the web.",
                        color = Jace.dim, fontSize = 12.5.sp, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                    )
                }
                item {
                    Card {
                        soon.forEachIndexed { i, app ->
                            if (i > 0) Divider()
                            SoonRow(app, onOpen = { app.webUrl?.let(openWeb) })
                        }
                    }
                }
            }

            item {
                Text(
                    "Jace for Android ${BuildConfig.VERSION_NAME}. Apps come from their GitHub releases and are " +
                        "installed by Android's own installer.",
                    color = Jace.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 22.dp, start = 4.dp, end = 4.dp),
                )
            }
        }
    }
    }
}

@Composable
private fun AccountCard(vm: JaceViewModel, openSignIn: (String) -> Unit) {
    val user = vm.user
    Card {
        if (user != null) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(vm.avatar, user.name)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(user.name, color = Jace.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull("@${user.username}", user.email).joinToString(" · "),
                        color = Jace.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("Jace account", color = Jace.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                PillButton("Sign out", primary = false, onClick = vm::signOut)
            }
        } else {
            Column(Modifier.padding(18.dp).animateContentSize()) {
                Text("Sign in with Jace", color = Jace.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    "Use the same Jace account as Jace OS on your computer. If you're signed in to Jace in your browser, it's one tap.",
                    color = Jace.soft, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                )
                if (vm.signingIn) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Jace.accent, strokeWidth = 2.5.dp)
                        Text("Finish signing in on Jace's page…", color = Jace.soft, fontSize = 14.sp,
                            modifier = Modifier.weight(1f).padding(start = 10.dp))
                        PillButton("Cancel", primary = false, onClick = vm::cancelSignIn)
                    }
                } else {
                    BigButton("Sign in with Jace") { vm.signIn(openSignIn) }
                }
                vm.signInError?.let {
                    Text(it, color = Jace.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun AllowInstallsCard(onAllow: () -> Unit) {
    Card {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, null, tint = Jace.warn, modifier = Modifier.size(26.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Allow installs", color = Jace.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("To install Jace's apps, turn on \"Allow from this source\" for Jace. Android still asks before each install.",
                    color = Jace.dim, fontSize = 12.5.sp, lineHeight = 17.sp)
            }
            PillButton("Settings", primary = true, onClick = onAllow)
        }
    }
}

@Composable
private fun NotificationsCard(onTurnOn: () -> Unit) {
    Card {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Notifications, null, tint = Jace.accent, modifier = Modifier.size(26.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Update notifications", color = Jace.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Get a notification when one of your Jace apps has a new version (checked about once a day, on Wi-Fi).",
                    color = Jace.dim, fontSize = 12.5.sp, lineHeight = 17.sp)
            }
            PillButton("Turn on", primary = false, onClick = onTurnOn)
        }
    }
}

@Composable
private fun AppRow(app: JaceApp, task: Task?, canInstall: Boolean, onInstall: () -> Unit, onOpen: () -> Unit,
                   onUninstall: () -> Unit, onDismiss: () -> Unit) {
    val r = app.release!!
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp).animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(app)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(app.name, color = Jace.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                val status = when {
                    app.installedVersion == null -> "${r.version} · ${size(r.size)}"
                    app.updateAvailable -> "${app.installedVersion} installed · ${r.version} available"
                    else -> "${app.installedVersion} · Up to date"
                }
                Text(status, color = if (app.updateAvailable) Jace.accent else Jace.dim, fontSize = 12.5.sp,
                    fontWeight = if (app.updateAvailable) FontWeight.Bold else FontWeight.Normal)
            }
            when {
                task is Task.Downloading || task == Task.Installing -> {}
                app.installedVersion == null -> PillButton("Install", primary = true, onClick = onInstall)
                app.updateAvailable -> PillButton("Update", primary = true, onClick = onInstall)
                else -> PillButton("Open", primary = false, onClick = onOpen)
            }
        }
        when (task) {
            is Task.Downloading -> Progress("Downloading… ${(task.progress * 100).toInt()}%", task.progress)
            Task.Installing -> Progress("Installing… confirm on Android's screen", null)
            is Task.Failed -> Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(task.message, color = Jace.danger, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("OK", color = Jace.soft, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss).padding(8.dp))
            }
            is Task.SignedDifferently -> Column(Modifier.padding(top = 10.dp)) {
                Text(
                    "The ${app.name} on this phone was installed from somewhere else and is signed with a different key, " +
                        "so Android won't update it from here. To switch to this one, uninstall it first (that deletes its data " +
                        "on this phone; your Jace account and chats stay online), then install it here.",
                    color = Jace.warn, fontSize = 13.sp, lineHeight = 18.sp,
                )
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton("Uninstall", primary = false, onClick = { onDismiss(); onUninstall() })
                    Spacer(Modifier.width(8.dp))
                    PillButton("Not now", primary = false, onClick = onDismiss)
                }
            }
            null -> {}
        }
        if (!canInstall && task == null && (app.installedVersion == null || app.updateAvailable)) {
            Text("Allow installs first (above).", color = Jace.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun Progress(text: String, value: Float?) {
    Column(Modifier.padding(top = 12.dp)) {
        if (value != null) {
            LinearProgressIndicator(progress = { value }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                color = Jace.accent, trackColor = Jace.card2, drawStopIndicator = {})
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = Jace.accent, trackColor = Jace.card2)
        }
        Text(text, color = Jace.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun SoonRow(app: JaceApp, onOpen: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app, small = true)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(app.name, color = Jace.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(app.description.ifEmpty { "Coming soon" }, color = Jace.dim, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (app.webUrl != null) PillButton("Web", primary = false, onClick = onOpen)
        else Tag("Soon")
    }
}

@Composable
private fun AppIcon(app: JaceApp, small: Boolean = false) {
    val s = if (small) 42.dp else 50.dp
    val img = Images.load(app.iconUrl)
    Box(
        Modifier.size(s).clip(RoundedCornerShape(if (small) 12.dp else 14.dp))
            .background(Brush.linearGradient(listOf(Jace.wallA, Jace.wallB))),
        contentAlignment = Alignment.Center,
    ) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(app.name.removePrefix("Jace ").take(1), color = Jace.accent, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
    }
}

@Composable
private fun Avatar(bytes: ByteArray?, name: String) {
    val img = remember(bytes) { Images.decode(bytes) }
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFFA77BFF), Color(0xFF6A3DF0)))),
        contentAlignment = Alignment.Center,
    ) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Jace.card)
            .border(1.dp, Jace.line, RoundedCornerShape(22.dp))
    ) { content() }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Jace.line))

@Composable
private fun Label(text: String) = Text(
    text, color = Jace.dim, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
    modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp),
)

@Composable
private fun Tag(text: String) = Text(
    text, color = Jace.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Jace.accent.copy(alpha = .15f)).padding(horizontal = 8.dp, vertical = 3.dp),
)

@Composable
private fun PillButton(text: String, primary: Boolean, onClick: () -> Unit) = Box(
    Modifier.height(36.dp).clip(CircleShape)
        .background(if (primary) Jace.accent else Color.White.copy(alpha = .08f))
        .clickable(onClick = onClick).padding(horizontal = 18.dp),
    contentAlignment = Alignment.Center,
) {
    Text(text, color = if (primary) Jace.onAccent else Jace.text, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
}

@Composable
private fun BigButton(text: String, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(Jace.accent).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("J", color = Jace.onAccent, fontWeight = FontWeight.Black, fontSize = 18.sp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = Jace.onAccent, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
    }
}

private fun size(bytes: Long): String = when {
    bytes <= 0 -> "APK"
    bytes >= 1_000_000 -> "${(bytes / 100_000) / 10.0} MB".replace(".0 MB", " MB")
    else -> "${bytes / 1000} KB"
}
