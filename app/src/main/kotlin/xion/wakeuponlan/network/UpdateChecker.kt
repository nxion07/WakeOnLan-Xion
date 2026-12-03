package xion.wakeuponlan.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateResult(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val downloadUrl: String
)

object UpdateChecker {
    const val CURRENT_VERSION = "1.1.0"
    const val GITHUB_REPO = "nxion07/WakeOnLan-Xion"

    val isConfigured: Boolean
        get() = GITHUB_REPO.isNotBlank() && !GITHUB_REPO.startsWith("OWNER/", ignoreCase = true)

    suspend fun checkLatestRelease(): Result<AppUpdateResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(isConfigured) { "GitHub repository is not configured yet." }

            val conn = (URL("https://github.com/$GITHUB_REPO/releases/latest").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                requestMethod = "HEAD"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "WakeUpOnLan-xion-Android/$CURRENT_VERSION")
            }

            try {
                val code = conn.responseCode
                if (code !in 200..399) {
                    error("GitHub returned HTTP $code")
                }

                val finalUrl = conn.url.toString()
                val tagSegment = finalUrl.substringAfterLast('/', "")
                val latestVersion = tagSegment.trimStart('v', 'V')
                if (latestVersion.isBlank() || !latestVersion.first().isDigit()) {
                    error("No published releases found yet.")
                }

                val apkUrl = "https://github.com/$GITHUB_REPO/releases/download/$tagSegment/WakeOnLan-Xion.apk"

                AppUpdateResult(
                    currentVersion = CURRENT_VERSION,
                    latestVersion = latestVersion,
                    hasUpdate = isNewerVersion(latestVersion, CURRENT_VERSION),
                    downloadUrl = apkUrl
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun isNewerVersion(latest: String, current: String): Boolean {
        val l = latest.split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(l.size, c.size)
        for (i in 0 until maxLen) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv > cv) return true
            if (lv < cv) return false
        }
        return false
    }
}
