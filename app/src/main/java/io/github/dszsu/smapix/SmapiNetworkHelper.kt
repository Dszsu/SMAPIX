package io.github.dszsu.smapix

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

sealed interface ReleaseCheckResult {
    data class Available(
        val latestVersion: String,
        val tagName: String,
        val releaseUrl: String
    ) : ReleaseCheckResult

    data class NoPublishedRelease(val releasesUrl: String) : ReleaseCheckResult

    data class Failed(val message: String) : ReleaseCheckResult
}

data class LogUploadResult(
    val url: String,
    val reused: Boolean
)

object SmapiNetworkHelper {
    const val URL_NEXUS_SMAPI = "https://www.nexusmods.com/stardewvalley/mods/44436"
    const val URL_SMAPIX_REPO = "https://github.com/Dszsu/SMAPIX"

    private const val SMAPI_IO_LOG_URL = "https://smapi.io/log"
    private const val PREFS_NAME = "smapix_network_prefs"
    private const val KEY_SHARED_LOG_HASH = "smapi_log_share_hash"
    private const val KEY_SHARED_LOG_URL = "smapi_log_share_url"
    private const val KEY_CACHE_SMAPI_VER = "cache_latest_smapi_ver"
    private const val KEY_CACHE_SMAPI_URL = "cache_latest_smapi_url"
    private const val KEY_CACHE_SMAPIX_VER = "cache_latest_smapix_ver"
    private const val KEY_CACHE_SMAPIX_URL = "cache_latest_smapix_url"

    private val versionRegex = Regex("""\d+(?:\.\d+)+""")

    fun extractDottedVersion(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return versionRegex.find(raw)?.value
    }

    fun compareDottedVersions(a: String?, b: String?): Int {
        val verA = extractDottedVersion(a)?.split('.')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
        val verB = extractDottedVersion(b)?.split('.')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
        val maxLen = maxOf(verA.size, verB.size)
        for (i in 0 until maxLen) {
            val partA = verA.getOrElse(i) { 0L }
            val partB = verB.getOrElse(i) { 0L }
            if (partA != partB) return partA.compareTo(partB)
        }
        return 0
    }

    fun readCachedSmapiRelease(context: Context): ReleaseCheckResult.Available? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ver = prefs.getString(KEY_CACHE_SMAPI_VER, null).orEmpty()
        val url = prefs.getString(KEY_CACHE_SMAPI_URL, null).orEmpty()
        return if (ver.isNotEmpty() && url.isNotEmpty()) {
            ReleaseCheckResult.Available(latestVersion = ver, tagName = ver, releaseUrl = url)
        } else {
            null
        }
    }

    fun readCachedSmapixRelease(context: Context): ReleaseCheckResult.Available? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ver = prefs.getString(KEY_CACHE_SMAPIX_VER, null).orEmpty()
        val url = prefs.getString(KEY_CACHE_SMAPIX_URL, null).orEmpty()
        return if (ver.isNotEmpty() && url.isNotEmpty()) {
            ReleaseCheckResult.Available(latestVersion = ver, tagName = ver, releaseUrl = url)
        } else {
            null
        }
    }

    /**
     * Checks latest GitHub release tag via `/releases/latest` HTTP redirect first so it does not
     * hit GitHub's anonymous REST API rate limit, falling back to REST API if needed.
     */
    fun fetchLatestGitHubRelease(
        context: Context,
        owner: String,
        repo: String,
        cacheKeyPrefix: String? = null
    ): ReleaseCheckResult = runCatching {
        val releasesBase = "https://github.com/$owner/$repo/releases"
        val latestUrl = "$releasesBase/latest"

        val redirectResult = checkRedirectRelease(latestUrl, releasesBase)
        if (redirectResult != null) {
            if (redirectResult is ReleaseCheckResult.Available && cacheKeyPrefix != null) {
                cacheRelease(context, cacheKeyPrefix, redirectResult)
            }
            return@runCatching redirectResult
        }

        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val apiResult = checkApiRelease(apiUrl, releasesBase)
        if (apiResult is ReleaseCheckResult.Available && cacheKeyPrefix != null) {
            cacheRelease(context, cacheKeyPrefix, apiResult)
        }
        apiResult
    }.getOrElse { err ->
        ReleaseCheckResult.Failed(err.message ?: err.javaClass.simpleName)
    }

    private fun checkRedirectRelease(latestUrl: String, releasesBase: String): ReleaseCheckResult? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(latestUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = false
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "SMAPIX-Android")
            }
            val code = conn.responseCode
            val location = conn.getHeaderField("Location").orEmpty()
            when (code) {
                in 300..399 if location.contains("/releases/tag/") -> {
                    val tag = location.substringAfterLast("/releases/tag/").substringBefore('?').substringBefore('#')
                    val version = extractDottedVersion(tag) ?: tag
                    val resolvedUrl = if (location.startsWith("http")) location else "https://github.com$location"
                    ReleaseCheckResult.Available(version, tag, resolvedUrl)
                }
                in 300..399 if (location.endsWith("/releases") || location.endsWith("/releases/")) -> {
                    ReleaseCheckResult.NoPublishedRelease(releasesBase)
                }
                404 -> ReleaseCheckResult.NoPublishedRelease(releasesBase)
                else -> null
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun checkApiRelease(apiUrl: String, releasesBase: String): ReleaseCheckResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "SMAPIX-Android")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            if (code == 404) return ReleaseCheckResult.NoPublishedRelease(releasesBase)
            if (code !in 200..299) {
                return ReleaseCheckResult.Failed("HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            val htmlUrl = json.optString("html_url", releasesBase).trim().ifEmpty { releasesBase }
            val ver = extractDottedVersion(tag) ?: tag
            if (ver.isEmpty()) {
                ReleaseCheckResult.NoPublishedRelease(releasesBase)
            } else {
                ReleaseCheckResult.Available(ver, tag, htmlUrl)
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun cacheRelease(
        context: Context,
        cacheKeyPrefix: String,
        result: ReleaseCheckResult.Available
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            when (cacheKeyPrefix) {
                "smapi" -> {
                    putString(KEY_CACHE_SMAPI_VER, result.latestVersion)
                    putString(KEY_CACHE_SMAPI_URL, result.releaseUrl)
                }
                "smapix" -> {
                    putString(KEY_CACHE_SMAPIX_VER, result.latestVersion)
                    putString(KEY_CACHE_SMAPIX_URL, result.releaseUrl)
                }
            }
        }
    }

    fun uploadLogToSmapiIo(context: Context, fullLog: String): Result<LogUploadResult> = runCatching {
        require(fullLog.isNotBlank()) { context.getString(R.string.err_log_empty_upload) }

        val hash = sha256Hex(fullLog)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedHash = prefs.getString(KEY_SHARED_LOG_HASH, "").orEmpty()
        val cachedUrl = prefs.getString(KEY_SHARED_LOG_URL, "").orEmpty()
        if (cachedUrl.isNotEmpty() && cachedHash == hash) {
            return@runCatching LogUploadResult(url = cachedUrl, reused = true)
        }

        val formBytes = ("input=" + URLEncoder.encode(fullLog, "UTF-8")).toByteArray(Charsets.UTF_8)
        var currentUrl = SMAPI_IO_LOG_URL
        var method = "POST"
        var redirects = 0

        while (true) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "SMAPIX-Android")
                    if (method == "POST") {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                        setFixedLengthStreamingMode(formBytes.size)
                        outputStream.use { it.write(formBytes) }
                    }
                }
                val code = conn.responseCode
                if (code in 300..399 && redirects < 6) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    if (loc.isNotEmpty()) {
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        if (code == 301 || code == 302 || code == 303) {
                            method = "GET"
                        }
                        redirects++
                        continue
                    }
                }
                check(code in 200..299) { "HTTP $code" }
                conn.inputStream.use { it.readBytes() }
                val finalUrl = conn.url.toString()
                check(finalUrl.startsWith("https://smapi.io/") && finalUrl != SMAPI_IO_LOG_URL) {
                    "Unexpected response URL: $finalUrl"
                }
                prefs.edit {
                    putString(KEY_SHARED_LOG_HASH, hash)
                    putString(KEY_SHARED_LOG_URL, finalUrl)
                }
                return@runCatching LogUploadResult(url = finalUrl, reused = false)
            } finally {
                conn?.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable")
    }

    private fun sha256Hex(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
