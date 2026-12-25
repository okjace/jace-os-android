package dev.jacedeb.jaceos

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where one app's install or update is. */
sealed interface Task {
    data class Downloading(val progress: Float) : Task
    data object Installing : Task
    data class Failed(val message: String) : Task
    /** The download is signed with another key than the installed copy: Android won't update it. */
    data class SignedDifferently(val packageName: String) : Task
}

class JaceViewModel(app: Application) : AndroidViewModel(app) {
    private val account = Account(app)
    private val catalog = AppCatalog(app)
    val installer = Installer(app)

    var user by mutableStateOf(account.user)
        private set
    var avatar by mutableStateOf(account.avatar)
        private set
    var signingIn by mutableStateOf(false)
        private set
    var signInError by mutableStateOf<String?>(null)
        private set

    var apps by mutableStateOf<List<JaceApp>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var updatingAll by mutableStateOf(false)
        private set
    private var loadedAt = 0L
    val tasks = mutableStateMapOf<String, Task>()     // by app name
    var message by mutableStateOf<String?>(null)

    private var signInJob: Job? = null
    private val sessions = mutableMapOf<Int, Pair<String, String?>>()   // session id -> app name, repo
    private val waiting = mutableMapOf<String, CompletableDeferred<Boolean>>()   // app name -> its install's answer

    init {
        refresh()
        viewModelScope.launch {
            Installer.results.collect { r ->
                // The answer can beat the session id back (quick updates): then match by package.
                val (name, repo) = sessions.remove(r.sessionId)
                    ?: apps.firstOrNull { it.packageName != null && it.packageName == r.packageName }?.let { it.name to it.repo }
                    ?: return@collect
                waiting.remove(name)?.complete(r.ok)
                if (r.ok) {
                    tasks.remove(name)
                    if (repo != null && r.packageName != null) catalog.rememberPackage(repo, r.packageName)
                    message = "$name is installed."
                    refreshInstalled()
                } else {
                    tasks[name] = Task.Failed(r.message)
                }
            }
        }
        if (user != null) viewModelScope.launch { updateUser(account.refresh()) }
    }

    fun refresh() {
        if (loading) return
        loading = true
        viewModelScope.launch {
            try {
                apps = catalog.load()
                loadError = null
                loadedAt = System.currentTimeMillis()
                // Seen here, so a notification about updates that are gone now goes away too.
                if (apps.none { it.updateAvailable }) UpdateCheck.notify(getApplication(), emptyList())
            } catch (e: Exception) {
                loadError = e.message ?: "Couldn't load Jace's apps."
            } finally {
                loading = false
            }
        }
    }

    /** Coming back to the app: check for updates again if the last check is over 10 minutes old. */
    fun refreshIfStale() {
        if (System.currentTimeMillis() - loadedAt > 10 * 60_000) refresh() else refreshInstalled()
    }

    /** After coming back to the app: something may have been installed or uninstalled. */
    fun refreshInstalled() {
        apps = apps.map { a -> a.copy(installedVersion = a.packageName?.let { catalog.installedVersion(it) }) }
    }

    // --- your Jace account ---------------------------------------------------------------------

    /** Starts signing in; [open] shows Jace's page (a Custom Tab). */
    fun signIn(open: (String) -> Unit) {
        signInJob?.cancel()
        signInError = null
        signingIn = true
        signInJob = viewModelScope.launch {
            try {
                val pending = account.begin()
                val server = withContext(Dispatchers.IO) { account.listen() }
                open(pending.url)
                updateUser(account.finish(pending, server))
                message = "Signed in as ${user?.name}."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if ((e as? JaceError)?.code != "access_denied") signInError = e.message
            } finally {
                signingIn = false
            }
        }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        signingIn = false
    }

    fun signOut() {
        account.signOut()
        updateUser(null)
    }

    private fun updateUser(u: JaceUser?) {
        user = u
        avatar = if (u != null) account.avatar else null
    }

    // --- installing ------------------------------------------------------------------------------

    fun install(app: JaceApp) {
        if (busy(app)) return
        viewModelScope.launch { installNow(app) }
    }

    /** Updates every app that has an update, one after another (Android may ask about each). */
    fun updateAll() {
        if (updatingAll) return
        updatingAll = true
        viewModelScope.launch {
            try {
                for (app in apps.filter { it.updateAvailable && !busy(it) }) installNow(app)
            } finally {
                updatingAll = false
            }
        }
    }

    private fun busy(app: JaceApp) = tasks[app.name] is Task.Downloading || tasks[app.name] == Task.Installing

    /** Downloads and installs [app]; true once Android says it's installed. */
    private suspend fun installNow(app: JaceApp): Boolean {
        val release = app.release ?: return false
        tasks[app.name] = Task.Downloading(0f)
        try {
            val apk = installer.download(release) { p ->
                viewModelScope.launch(Dispatchers.Main) {
                    if (tasks[app.name] is Task.Downloading) tasks[app.name] = Task.Downloading(p)
                }
            }
            val pkg = withContext(Dispatchers.IO) { installer.packageOf(apk) } ?: app.packageName
            if (pkg != null && app.repo != null) catalog.rememberPackage(app.repo, pkg)
            apps = apps.map { if (it.name == app.name) it.copy(packageName = pkg) else it }
            if (pkg != null && withContext(Dispatchers.IO) { installer.signedDifferently(apk, pkg) }) {
                apk.delete()
                tasks[app.name] = Task.SignedDifferently(pkg)
                return false
            }
            tasks[app.name] = Task.Installing
            val answer = CompletableDeferred<Boolean>()
            waiting[app.name] = answer
            val id = installer.install(apk, pkg)
            sessions[id] = app.name to app.repo
            return answer.await()
        } catch (e: CancellationException) {
            tasks.remove(app.name)
            throw e
        } catch (e: Exception) {
            waiting.remove(app.name)
            tasks[app.name] = Task.Failed(e.message ?: "It didn't install.")
            return false
        }
    }

    fun dismiss(app: JaceApp) {
        tasks.remove(app.name)
    }
}
