package com.easyadb.client.adb

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.easyadb.client.model.RemoteApp
import com.easyadb.client.model.RemoteFile
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException

class AdbManager(private val context: Context) {

    private val mutex = Mutex()
    private var dadb: Dadb? = null
    private var lastHost: String? = null
    private var lastPort: Int = 5555

    val isConnected: Boolean
        get() = dadb != null

    private fun loadOrCreateKeyPair(): AdbKeyPair {
        val dir = File(context.filesDir, "adb").apply { mkdirs() }
        val priv = File(dir, "adbkey")
        val pub = File(dir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) {
            AdbKeyPair.generate(priv, pub)
        }
        return AdbKeyPair.read(priv, pub)
    }

    private fun openConnection(host: String, port: Int): Dadb {
        runCatching { dadb?.close() }
        val client = Dadb.create(host, port, loadOrCreateKeyPair())
        dadb = client
        lastHost = host
        lastPort = port
        return client
    }

    private fun <T> withReconnect(block: (Dadb) -> T): T {
        val host = lastHost ?: throw IOException("Not connected")
        val current = dadb ?: openConnection(host, lastPort)
        return try {
            block(current)
        } catch (e: IOException) {
            val fresh = openConnection(host, lastPort)
            block(fresh)
        }
    }

    /**
     * Pushes a local file with 2 reliable strategies:
     * 1) Native ADB sync push (fresh connection).
     * 2) Single-stream raw shell write (`cat > path` via open("shell:...")),
     *    avoiding both Broken pipe in sync: and slow per-chunk shell round-trips.
     */
    private fun pushFileReliable(localFile: File, remotePath: String) {
        val host = lastHost ?: throw IOException("Not connected")
        var syncError: Throwable? = null
        try {
            val client = openConnection(host, lastPort)
            client.push(localFile, remotePath)
            return
        } catch (e: Throwable) {
            syncError = e
        }

        // Strategy 2: single streaming shell write (64 KB buffer)
        try {
            val client = openConnection(host, lastPort)
            client.shell("rm -f \"$remotePath\"")
            client.open("shell:cat > \"$remotePath\"").use { stream ->
                val sink = stream.sink
                val buffer = ByteArray(64 * 1024)
                FileInputStream(localFile).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                    }
                    sink.flush()
                }
            }
            val remoteSize = withReconnect { c ->
                c.shell("wc -c < \"$remotePath\"").output.trim().toLongOrNull() ?: -1L
            }
            if (remoteSize != localFile.length()) {
                throw IOException("Size mismatch ($remoteSize / ${localFile.length()}). sync: ${syncError?.message}")
            }
        } catch (e: Throwable) {
            throw IOException("Push failed: ${e.message} (sync: ${syncError?.message})", e)
        }
    }

    /**
     * Installs an APK with 3 reliable strategies:
     * 1) Push to /data/local/tmp + pm install -r -t
     * 2) Native dadb.install(file) (cmd package install -S)
     * 3) Push to /sdcard/Download + pm install -r -t
     */
    private fun installApkReliable(localFile: File, displayName: String): String {
        val host = lastHost ?: throw IOException("Not connected")
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val errors = mutableListOf<String>()

        // Strategy 1: Native dadb.install (fastest streaming install)
        try {
            val client = openConnection(host, lastPort)
            client.install(localFile)
            return displayName
        } catch (e: Throwable) {
            errors.add("S1: ${e.message}")
        }

        // Strategy 2: Push to /data/local/tmp and pm install -r -t
        val remoteTmp = "/data/local/tmp/$safeName"
        try {
            pushFileReliable(localFile, remoteTmp)
            val out = withReconnect { client ->
                val r = client.shell("pm install -r -t \"$remoteTmp\"")
                (r.output + r.errorOutput).trim()
            }
            runCatching { withReconnect { it.shell("rm -f \"$remoteTmp\"") } }
            if (out.contains("Success", ignoreCase = true)) {
                return displayName
            }
            errors.add("S2: ${out.ifBlank { "no output" }}")
        } catch (e: Throwable) {
            runCatching { withReconnect { it.shell("rm -f \"$remoteTmp\"") } }
            errors.add("S2: ${e.message}")
        }

        // Strategy 3: Push to /sdcard/Download and pm install -r -t
        val remoteSd = "/sdcard/Download/$safeName"
        try {
            pushFileReliable(localFile, remoteSd)
            val out = withReconnect { client ->
                val r = client.shell("pm install -r -t \"$remoteSd\"")
                (r.output + r.errorOutput).trim()
            }
            if (out.contains("Success", ignoreCase = true)) {
                return displayName
            }
            errors.add("S3: ${out.ifBlank { "no output" }}")
        } catch (e: Throwable) {
            errors.add("S3: ${e.message}")
        }

        error(errors.joinToString(" | "))
    }

    suspend fun connect(rawAddress: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val cleaned = rawAddress.trim()
                val parts = cleaned.split(":")
                val host = parts[0].trim()
                val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 5555
                require(host.isNotBlank()) { "IP address is empty" }

                val client = openConnection(host, port)
                client.shell("getprop ro.product.model").output.trim().ifBlank { host }
            }
        }
    }

    fun disconnect() {
        runCatching { dadb?.close() }
        dadb = null
        lastHost = null
    }

    suspend fun shell(command: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                withReconnect { client ->
                    val resp = client.shell(command)
                    (resp.output + resp.errorOutput).trim()
                }
            }
        }
    }

    suspend fun listPackages(userOnly: Boolean): Result<List<RemoteApp>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                withReconnect { client ->
                    val cmd = if (userOnly) "pm list packages -3" else "pm list packages"
                    client.shell(cmd).output
                        .lineSequence()
                        .map { it.removePrefix("package:").trim() }
                        .filter { it.isNotBlank() }
                        .sorted()
                        .map { RemoteApp(it) }
                        .toList()
                }
            }
        }
    }

    suspend fun forceStop(packageName: String): Result<String> =
        shell("am force-stop $packageName")

    suspend fun uninstall(packageName: String): Result<String> =
        shell("pm uninstall $packageName")

    suspend fun installApk(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val fileName = resolveFileName(uri) ?: "app.apk"
                val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val tempFile = File(context.cacheDir, safeName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Cannot read selected APK")
                if (tempFile.length() == 0L) error("Selected APK is empty")
                try {
                    installApkReliable(tempFile, fileName)
                } finally {
                    tempFile.delete()
                }
            }
        }
    }

    suspend fun installApkFile(localFile: File, displayName: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (!localFile.exists() || localFile.length() == 0L) {
                    error("Downloaded APK file is empty")
                }
                try {
                    installApkReliable(localFile, displayName)
                } finally {
                    localFile.delete()
                }
            }
        }
    }

    suspend fun listFiles(dirPath: String): Result<List<RemoteFile>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                withReconnect { client ->
                    val safePath = dirPath.ifBlank { "/sdcard" }
                    val out = client.shell("ls -la \"$safePath\"").output
                    val items = mutableListOf<RemoteFile>()
                    out.lineSequence().forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith("total ")) return@forEach
                        val isDir = trimmed.startsWith("d")
                        val tokens = trimmed.split(Regex("\\s+"))
                        if (tokens.size < 6) return@forEach
                        val name = tokens.last()
                        if (name == "." || name == "..") return@forEach
                        val size = if (isDir) "" else tokens.getOrNull(4).orEmpty()
                        val fullPath = if (safePath.endsWith("/")) "$safePath$name" else "$safePath/$name"
                        items.add(RemoteFile(name = name, path = fullPath, isDirectory = isDir, sizeLabel = size))
                    }
                    items.sortedWith(compareByDescending<RemoteFile> { it.isDirectory }.thenBy { it.name.lowercase() })
                }
            }
        }
    }

    suspend fun pushFile(uri: Uri, remoteDir: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val fileName = resolveFileName(uri) ?: "upload.bin"
                val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val tempFile = File(context.cacheDir, safeName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Cannot read selected file")
                val target = if (remoteDir.endsWith("/")) "$remoteDir$safeName" else "$remoteDir/$safeName"
                try {
                    pushFileReliable(tempFile, target)
                    target
                } finally {
                    tempFile.delete()
                }
            }
        }
    }

    suspend fun pushLocalFile(localFile: File, remoteDir: String, displayName: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val target = if (remoteDir.endsWith("/")) "$remoteDir$safeName" else "$remoteDir/$safeName"
                try {
                    pushFileReliable(localFile, target)
                    target
                } finally {
                    localFile.delete()
                }
            }
        }
    }

    suspend fun deleteFile(remotePath: String, isDirectory: Boolean): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val flag = if (isDirectory) "-rf" else "-f"
                withReconnect { client ->
                    val r = client.shell("rm $flag \"$remotePath\"")
                    (r.output + r.errorOutput).trim()
                }
            }
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }
}
