package dev.jacedeb.jaceos

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where one app's install or update is. */
sealed interface Task {
    data class Downloading(val progress: Float) : Task
    data object Installing : Task
    data class Failed(val message: String) : Task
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
    val tasks = mutableStateMapOf<String, Task>()     // by app name
    var message by mutableStateOf<String?>(null)

    private var signInJob: Job? = null
    private val sessions = mutableMapOf<Int, Pair<String, String?>>()   // session id -> app name, repo

    init {
        refresh()
        viewModelScope.launch {
            Installer.results.collect { r ->
                // The answer can beat the session id back (quick updates): then match by package.
                val (name, repo) = sessions.remove(r.sessionId)
                    ?: apps.firstOrNull { it.packageName != null && it.packageName == r.packageName }?.let { it.name to it.repo }
                    ?: return@collect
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
            } catch (e: Exception) {
                loadError = e.message ?: "Couldn't load Jace's apps."
            } finally {
                loading = false
            }
        }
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
        val release = app.release ?: return
        if (tasks[app.name] is Task.Downloading || tasks[app.name] == Task.Installing) return
        tasks[app.name] = Task.Downloading(0f)
        viewModelScope.launch {
            try {
                val apk = installer.download(release) { p ->
                    viewModelScope.launch(Dispatchers.Main) {
                        if (tasks[app.name] is Task.Downloading) tasks[app.name] = Task.Downloading(p)
                    }
                }
                tasks[app.name] = Task.Installing
                val pkg = withContext(Dispatchers.IO) { installer.packageOf(apk) } ?: app.packageName
                if (pkg != null && app.repo != null) catalog.rememberPackage(app.repo, pkg)
                apps = apps.map { if (it.name == app.name) it.copy(packageName = pkg) else it }
                val id = installer.install(apk, pkg)
                sessions[id] = app.name to app.repo
            } catch (e: CancellationException) {
                tasks.remove(app.name)
                throw e
            } catch (e: Exception) {
                tasks[app.name] = Task.Failed(e.message ?: "It didn't install.")
            }
        }
    }

    fun dismiss(app: JaceApp) {
        tasks.remove(app.name)
    }
}
