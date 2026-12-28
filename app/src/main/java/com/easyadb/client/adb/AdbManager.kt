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
            // Auto-reconnect once on Broken pipe / Software caused connection abort
            val fresh = openConnection(host, lastPort)
            block(fresh)
        }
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

                try {
                    // Always reconnect cleanly before large APK transfer to avoid Broken pipe / abort
                    val host = lastHost ?: throw IOException("Not connected")
                    val remoteTmp = "/data/local/tmp/$safeName"
                    try {
                        val client = openConnection(host, lastPort)
                        client.push(tempFile, remoteTmp)
                        val out = client.shell("pm install -r -t \"$remoteTmp\"").let {
                            (it.output + it.errorOutput).trim()
                        }
                        runCatching { client.shell("rm -f \"$remoteTmp\"") }
                        if (!out.contains("Success", ignoreCase = true)) {
                            error(out.ifBlank { "Install failed" })
                        }
                    } catch (e: IOException) {
                        val fresh = openConnection(host, lastPort)
                        fresh.push(tempFile, remoteTmp)
                        val out = fresh.shell("pm install -r -t \"$remoteTmp\"").let {
                            (it.output + it.errorOutput).trim()
                        }
                        runCatching { fresh.shell("rm -f \"$remoteTmp\"") }
                        if (!out.contains("Success", ignoreCase = true)) {
                            error(out.ifBlank { "Install failed" })
                        }
                    }
                    fileName
                } finally {
                    tempFile.delete()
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
                val tempFile = File(context.cacheDir, fileName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Cannot read selected file")
                val target = if (remoteDir.endsWith("/")) "$remoteDir$fileName" else "$remoteDir/$fileName"
                try {
                    withReconnect { client ->
                        client.push(tempFile, target)
                    }
                    target
                } finally {
                    tempFile.delete()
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
