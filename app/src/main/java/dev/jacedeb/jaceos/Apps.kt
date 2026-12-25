package dev.jacedeb.jaceos

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** An Android build of a Jace app: one .apk on a GitHub release. */
data class ApkRelease(
    val version: String,
    val tag: String,
    val assetName: String,
    val url: String,
    val size: Long,
    val sha256: String?,
    val notes: String,
)

data class JaceApp(
    val name: String,
    val description: String,
    val webUrl: String?,
    val iconUrl: String?,
    val repo: String?,                 // okjace/<repo> on GitHub, if there is one
    val release: ApkRelease?,          // null: no Android APK yet ("coming soon")
    val packageName: String?,          // known once it's installed or downloaded once
    val installedVersion: String?,
) {
    val updateAvailable: Boolean
        get() = release != null && installedVersion != null && Versions.newer(release.version, installedVersion)
}

object Versions {
    fun parse(v: String): List<Int> = Regex("""\d+(\.\d+)*""").find(v)?.value?.split(".")?.map { it.toInt() } ?: emptyList()

    /** Is [a] newer than [b]? */
    fun newer(a: String, b: String): Boolean {
        val x = parse(a)
        val y = parse(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
}

/**
 * Jace's apps: names, descriptions and icons from Jace's own list (https://jace.company/api/apps,
 * the same list Jace for iPhone shows), and their Android builds from the newest GitHub release
 * of each app's repo that has an .apk attached. Apps without one are "coming soon".
 *
 * GitHub allows 60 unauthenticated requests an hour, so every answer is cached with its ETag:
 * asking again gets "304 Not Modified", which doesn't count.
 */
class AppCatalog(private val context: Context) {
    private val cache = File(context.cacheDir, "http").apply { mkdirs() }
    private val packages = context.getSharedPreferences("packages", Context.MODE_PRIVATE)

    /** Apps that must be listed even if Jace's app list can't be loaded. */
    private val builtIn = listOf(
        Triple("Jace Social", "jace-social", "Friends, direct messages, group chats, servers and voice calls."),
        Triple("Jace Store", "jace-store", "Jace's app store."),
        // Its desktop releases come from okjace/jace-browser too: the newest one with an .apk is used.
        Triple("Jace Browser", "jace-browser", "A browser based off of Firefox."),
    )

    /** Package names of apps we know, so "installed" shows before the first download. */
    private val knownPackages = mapOf(
        "jace-social" to "dev.jacedeb.jacesocial",
        "jace-browser" to "dev.jacedeb.jacebrowser",
    )

    suspend fun load(): List<JaceApp> = withContext(Dispatchers.IO) {
        testFeed()?.let { return@withContext loadFeed(it) }
        val listed = runCatching { getCached("${Config.JACE_URL}/api/apps", github = false) }.getOrNull()
            ?.let { JSONObject(it).optJSONArray("apps") }
        val repos = runCatching { getCached("https://api.github.com/users/${Config.GITHUB_OWNER}/repos?per_page=100", github = true) }
            .getOrNull()?.let { arr -> JSONArray(arr).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("name").lowercase() } } }
            ?.toSet()

        data class Entry(val name: String, val description: String, val url: String?, val icon: String?)
        val entries = mutableListOf<Entry>()
        if (listed != null) {
            for (i in 0 until listed.length()) {
                val a = listed.getJSONObject(i)
                if (a.optString("name") == "Jace OS") continue          // a desktop OS, not something to install on a phone
                entries += Entry(a.optString("name"), a.optString("description"), a.optString("url").ifEmpty { null },
                    a.optString("iconUrl").ifEmpty { null })
            }
        }
        for ((name, _, desc) in builtIn) if (entries.none { it.name == name }) entries += Entry(name, desc, null, null)

        coroutineScope {
            entries.map { e ->
                async {
                    val repo = repoFor(e.name, e.url, repos)
                    val release = repo?.let { runCatching { latestApk(it) }.getOrNull() }
                    val pkg = repo?.let { packages.getString(it, null) ?: knownPackages[it] }
                    JaceApp(e.name, e.description, e.url, e.icon, repo, release, pkg, pkg?.let { installedVersion(it) })
                }
            }.awaitAll()
        }.sortedWith(compareBy({ it.release == null }, { it.name }))
    }

    /**
     * Debug builds only: a test feed instead of Jace and GitHub, to try installs and updates without
     * publishing anything. Its URL is in files/test-feed (see README.md, "Testing updates").
     */
    private fun testFeed(): String? {
        if (!BuildConfig.DEBUG) return null
        return File(context.filesDir, "test-feed").takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }
    }

    /** {"apps": [{"name", "description", "repo", "packageName", "version", "url", "size", "sha256"}]} */
    private fun loadFeed(url: String): List<JaceApp> {
        val c = Http.open(url)
        val text = try {
            c.inputStream.use { it.readBytes().decodeToString() }
        } catch (e: IOException) {
            throw JaceError("Couldn't load the test feed at $url.")
        } finally {
            c.disconnect()
        }
        val arr = JSONObject(text).getJSONArray("apps")
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { a ->
            val repo = a.optString("repo").ifEmpty { null }
            val pkg = a.optString("packageName").ifEmpty { null } ?: repo?.let { packages.getString(it, null) ?: knownPackages[it] }
            val release = a.optString("url").ifEmpty { null }?.let { apk ->
                ApkRelease(
                    version = a.optString("version"), tag = "test-" + a.optString("version"),
                    assetName = apk.substringAfterLast('/'), url = apk, size = a.optLong("size"),
                    sha256 = a.optString("sha256").ifEmpty { null }, notes = "",
                )
            }
            JaceApp(a.optString("name"), a.optString("description"), null, a.optString("iconUrl").ifEmpty { null },
                repo, release, pkg, pkg?.let { installedVersion(it) })
        }.sortedWith(compareBy({ it.release == null }, { it.name }))
    }

    /** The GitHub repo for an app: its name as a slug ("Jace Store" -> jace-store), or its website's. */
    private fun repoFor(name: String, url: String?, repos: Set<String>?): String? {
        val candidates = buildList {
            add(name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'))
            builtIn.firstOrNull { it.first == name }?.let { add(it.second) }
            if (url != null) {
                val u = android.net.Uri.parse(url)
                val host = u.host.orEmpty()
                if (host.endsWith(".github.io")) u.pathSegments.firstOrNull()?.let { add(it.lowercase()) }
                if (host.endsWith(".vercel.app")) add(host.removeSuffix(".vercel.app"))
            }
        }
        if (repos == null) return candidates.firstOrNull { c -> builtIn.any { it.second == c } }
        return candidates.firstOrNull { it in repos }
    }

    private fun latestApk(repo: String): ApkRelease? {
        val body = getCached("https://api.github.com/repos/${Config.GITHUB_OWNER}/$repo/releases?per_page=30", github = true)
        val releases = JSONArray(body)
        val candidates = (0 until releases.length()).map { releases.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
            .sortedByDescending { it.optString("published_at") }
        for (r in candidates) {
            val assets = r.optJSONArray("assets") ?: continue
            val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
                .sortedBy { if (it.optString("name").contains("debug", ignoreCase = true)) 1 else 0 }
            val a = apks.firstOrNull() ?: continue
            val tag = r.optString("tag_name")
            val version = Versions.parse(a.optString("name")).takeIf { it.size >= 2 }?.joinToString(".")
                ?: Versions.parse(tag).joinToString(".").ifEmpty { tag }
            return ApkRelease(
                version = version,
                tag = tag,
                assetName = a.optString("name"),
                url = a.optString("browser_download_url"),
                size = a.optLong("size"),
                sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
                notes = r.optString("body"),
            )
        }
        return null
    }

    fun installedVersion(pkg: String): String? = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                   else @Suppress("DEPRECATION") pm.getPackageInfo(pkg, 0)
        info.versionName ?: "?"
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun rememberPackage(repo: String, pkg: String) = packages.edit().putString(repo, pkg).apply()

    /** GET with an ETag cache; falls back to the cached copy if GitHub is busy or we're offline. */
    private fun getCached(url: String, github: Boolean): String {
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        val bodyFile = File(cache, "$key.json")
        val etagFile = File(cache, "$key.etag")
        try {
            val c = Http.open(url)
            if (github) {
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
            if (bodyFile.exists() && etagFile.exists()) c.setRequestProperty("If-None-Match", etagFile.readText())
            try {
                when (val status = c.responseCode) {
                    304 -> return bodyFile.readText()
                    in 200..299 -> {
                        val text = c.inputStream.use { it.readBytes().decodeToString() }
                        bodyFile.writeText(text)
                        c.getHeaderField("ETag")?.let { etagFile.writeText(it) } ?: etagFile.delete()
                        return text
                    }
                    404 -> throw JaceError("Not found", "not_found")
                    else -> {
                        if (bodyFile.exists()) return bodyFile.readText()
                        throw JaceError(if (status == 403 || status == 429) "GitHub is busy. Try again in a few minutes." else "GitHub said $status.")
                    }
                }
            } finally {
                c.disconnect()
            }
        } catch (e: IOException) {
            if (bodyFile.exists()) return bodyFile.readText()
            throw JaceError("Couldn't reach the internet. Check your connection.")
        }
    }
}
