package com.easyadb.client.drive

import android.content.Context
import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.regex.Pattern

data class DriveItem(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val modified: String = "",
) {
    val isApk: Boolean get() = !isFolder && name.endsWith(".apk", ignoreCase = true)
}

object GoogleDriveClient {
    const val DEFAULT_FOLDER_ID = "1U1Ci0p2GUx-mvTP64SZ3BwEuRtTQVJEW"

    private val ENTRY_REGEX = Pattern.compile(
        """id="entry-([a-zA-Z0-9_-]+)".*?href="https://drive\.google\.com/(drive/folders|file/d)/.*?<div class="flip-entry-title">(.*?)</div>(.*?<div class="flip-entry-last-modified"><div>(.*?)</div>)?""",
        Pattern.DOTALL
    )

    suspend fun listFolder(folderId: String): Result<List<DriveItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("https://drive.google.com/embeddedfolderview?id=$folderId#list")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 12000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val html = try {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }

            val items = mutableListOf<DriveItem>()
            val matcher = ENTRY_REGEX.matcher(html)
            while (matcher.find()) {
                val id = matcher.group(1) ?: continue
                val kind = matcher.group(2) ?: ""
                val rawTitle = matcher.group(3) ?: id
                val rawModified = matcher.group(5) ?: ""
                val title = Html.fromHtml(rawTitle, Html.FROM_HTML_MODE_LEGACY).toString().trim()
                val modified = Html.fromHtml(rawModified, Html.FROM_HTML_MODE_LEGACY).toString().trim()
                items.add(
                    DriveItem(
                        id = id,
                        name = title,
                        isFolder = kind == "drive/folders",
                        modified = modified
                    )
                )
            }
            items.sortedWith(compareByDescending<DriveItem> { it.isFolder }.thenBy { it.name.lowercase() })
        }
    }

    suspend fun downloadFile(context: Context, item: DriveItem): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = item.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(context.cacheDir, "drive_$safeName")
            val downloadUrl = "https://drive.usercontent.google.com/download?id=${item.id}&export=download&confirm=t"
            var conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 60000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            try {
                // Follow manual redirect across hosts if needed
                var redirects = 0
                while (conn.responseCode in 300..399 && redirects < 5) {
                    val loc = conn.getHeaderField("Location") ?: break
                    conn.disconnect()
                    conn = (URL(loc).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15000
                        readTimeout = 60000
                        setRequestProperty("User-Agent", "Mozilla/5.0")
                    }
                    redirects++
                }
                if (conn.responseCode !in 200..299) {
                    error("HTTP ${conn.responseCode}")
                }
                conn.inputStream.use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (target.length() == 0L) error("Downloaded file is empty")
                target
            } finally {
                conn.disconnect()
            }
        }
    }
}
