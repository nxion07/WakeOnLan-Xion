package xion.wakeuponlan.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateResult(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val downloadUrl: String
)

object UpdateChecker {
    const val CURRENT_VERSION = "1.0.1"

    // Update this to "username/repo" once your GitHub repository is created.
    const val GITHUB_REPO = "nxion07/WakeOnLan-Xion"

    val isConfigured: Boolean
        get() = GITHUB_REPO.isNotBlank() && !GITHUB_REPO.startsWith("OWNER/", ignoreCase = true)

    suspend fun checkLatestRelease(): Result<AppUpdateResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(isConfigured) { "GitHub repository is not configured yet." }

            val conn = (URL("https://api.github.com/repos/$GITHUB_REPO/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "WakeUpOnLan-xion-Android/$CURRENT_VERSION")
            }

            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("GitHub API returned HTTP $code")
                }

                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "0.0.0").trimStart('v', 'V')
                val htmlUrl = json.optString("html_url", "https://github.com/$GITHUB_REPO/releases")

                var apkUrl = htmlUrl
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", htmlUrl)
                            break
                        }
                    }
                }

                AppUpdateResult(
                    currentVersion = CURRENT_VERSION,
                    latestVersion = tag,
                    hasUpdate = isNewerVersion(tag, CURRENT_VERSION),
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
