package dev.jacedeb.jaceos

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** What the system installer said about an install we started. */
data class InstallResult(val sessionId: Int, val packageName: String?, val ok: Boolean, val message: String)

/**
 * Downloads an app's APK from its GitHub release (checking its size and, when GitHub lists it,
 * its SHA-256), then hands it to Android's own installer (PackageInstaller). Android shows its
 * usual "Do you want to install this app?" screen; you confirm every install. Updates of apps
 * this app installed may go through without asking again on Android 12+.
 */
class Installer(private val context: Context) {

    /** Can this app install apps? If not, Settings has to allow it ("Install unknown apps"). */
    fun allowed(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Downloads [release]; [progress] gets 0..1. Returns the APK file. */
    suspend fun download(release: ApkRelease, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "apk").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }          // one at a time is plenty: no piles of old APKs
        val out = File(dir, release.assetName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val c = Http.open(release.url)
            c.setRequestProperty("Accept", "application/octet-stream")
            c.readTimeout = 60_000
            try {
                if (c.responseCode >= 400) throw JaceError("GitHub said ${c.responseCode}. Try again in a bit.")
                val total = c.contentLengthLong.takeIf { it > 0 } ?: release.size
                var done = 0L
                c.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var last = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            done += n
                            if (total > 0 && done - last > 256 * 1024) {
                                last = done
                                progress(done.toFloat() / total)
                            }
                        }
                    }
                }
                progress(1f)
                if (release.size > 0 && done != release.size) throw JaceError("The download didn't finish. Try again.")
            } finally {
                c.disconnect()
            }
        } catch (e: IOException) {
            out.delete()
            throw JaceError("The download stopped. Check your connection and try again.")
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && !sha.equals(release.sha256, ignoreCase = true)) {
            out.delete()
            throw JaceError("The download doesn't match what GitHub published, so it wasn't installed.")
        }
        out
    }

    /** The package name inside an APK file (read before installing). */
    fun packageOf(apk: File): String? {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(0))
                   else @Suppress("DEPRECATION") pm.getPackageArchiveInfo(apk.path, 0)
        return info?.packageName
    }

    /**
     * Would Android refuse [apk] as an update of the installed [pkg] because it's signed with a
     * different key? (An update must be signed like the installed app, or Android won't keep its
     * data and install over it.) false if the app isn't installed or the keys can't be read.
     */
    fun signedDifferently(apk: File, pkg: String): Boolean {
        val installed = signers(installedInfo(pkg) ?: return false)
        val incoming = signers(archiveInfo(apk) ?: return false)
        if (installed.isEmpty() || incoming.isEmpty()) return false
        return installed.intersect(incoming).isEmpty()
    }

    private fun installedInfo(pkg: String): android.content.pm.PackageInfo? = try {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        when {
            Build.VERSION.SDK_INT >= 33 -> pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            Build.VERSION.SDK_INT >= 28 -> pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            else -> pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
        }
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(apk: File): android.content.pm.PackageInfo? {
        val pm = context.packageManager
        val info = when {
            Build.VERSION.SDK_INT >= 33 -> pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            Build.VERSION.SDK_INT >= 28 -> pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            else -> null
        }
        // Some Android versions leave signingInfo empty for a file: the older flag still reads it.
        if (info?.signingInfo != null) return info
        return pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES)
    }

    /** SHA-256 of every certificate the package is (or, after key rotation, was) signed with. */
    @Suppress("DEPRECATION")
    private fun signers(info: android.content.pm.PackageInfo): Set<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            val si = info.signingInfo!!
            (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory)?.toList().orEmpty()
        } else {
            info.signatures?.toList().orEmpty()
        }
        return certs.map { cert ->
            MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    /** Hands [apk] to Android's installer. The answer arrives on [results]. Returns the session id. */
    suspend fun install(apk: File, packageName: String?): Int = withContext(Dispatchers.IO) {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (packageName != null) setAppPackageName(packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= 26) setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        }
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, InstallReceiver::class.java)
                    .setAction(ACTION)
                    .putExtra(EXTRA_PACKAGE, packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val sender = PendingIntent.getBroadcast(context, id, intent, flags)
                session.commit(sender.intentSender)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw JaceError("Android's installer couldn't take the app: ${e.message}")
        }
        id
    }

    companion object {
        const val ACTION = "dev.jacedeb.jaceos.INSTALL_STATUS"
        const val EXTRA_PACKAGE = "jace_package"

        private val _results = MutableSharedFlow<InstallResult>(extraBufferCapacity = 8)
        val results = _results.asSharedFlow()
        internal fun post(r: InstallResult) { _results.tryEmit(r) }
    }
}

/** Android's installer reports here: ask you to confirm, or done, or what went wrong. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) ?: intent.getStringExtra(Installer.EXTRA_PACKAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                              else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Installer.post(InstallResult(id, pkg, true, "Installed."))
            else -> {
                val raw = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val msg = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Install cancelled."
                    PackageInstaller.STATUS_FAILURE_CONFLICT ->
                        if (raw.contains("signature", true) || raw.contains("UPDATE_INCOMPATIBLE"))
                            "The installed copy was signed differently, so Android won't update it. Uninstall it first, then install it here."
                        else "It conflicts with an app that's already installed."
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This app doesn't work on this phone."
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough space on the phone."
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the install."
                    PackageInstaller.STATUS_FAILURE_INVALID -> "The download isn't a valid app."
                    else -> "It didn't install."
                } + if (raw.isNotEmpty() && status != PackageInstaller.STATUS_FAILURE_ABORTED) " ($raw)" else ""
                Installer.post(InstallResult(id, pkg, false, msg))
            }
        }
    }
}
