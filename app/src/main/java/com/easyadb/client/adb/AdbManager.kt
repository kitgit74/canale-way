package com.easyadb.client.adb

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.easyadb.client.model.RemoteApp
import com.easyadb.client.model.RemoteFile
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class AdbManager(private val context: Context) {

    private var dadb: Dadb? = null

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

    suspend fun connect(rawAddress: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            disconnect()
            val cleaned = rawAddress.trim()
            val parts = cleaned.split(":")
            val host = parts[0].trim()
            val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 5555
            require(host.isNotBlank()) { "IP address is empty" }

            val keyPair = loadOrCreateKeyPair()
            val client = Dadb.create(host, port, keyPair)
            val model = client.shell("getprop ro.product.model").output.trim().ifBlank { host }
            dadb = client
            model
        }
    }

    fun disconnect() {
        runCatching { dadb?.close() }
        dadb = null
    }

    suspend fun shell(command: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val client = requireNotNull(dadb) { "Not connected" }
            val resp = client.shell(command)
            (resp.output + resp.errorOutput).trim()
        }
    }

    suspend fun listPackages(userOnly: Boolean): Result<List<RemoteApp>> = withContext(Dispatchers.IO) {
        runCatching {
            val client = requireNotNull(dadb) { "Not connected" }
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

    suspend fun forceStop(packageName: String): Result<String> =
        shell("am force-stop $packageName")

    suspend fun uninstall(packageName: String): Result<String> =
        shell("pm uninstall $packageName")

    suspend fun installApk(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val client = requireNotNull(dadb) { "Not connected" }
            val fileName = resolveFileName(uri) ?: "app.apk"
            val tempFile = File(context.cacheDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Cannot read selected APK")
            client.install(tempFile)
            tempFile.delete()
            fileName
        }
    }

    suspend fun listFiles(dirPath: String): Result<List<RemoteFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val client = requireNotNull(dadb) { "Not connected" }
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

    suspend fun pushFile(uri: Uri, remoteDir: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val client = requireNotNull(dadb) { "Not connected" }
            val fileName = resolveFileName(uri) ?: "upload.bin"
            val tempFile = File(context.cacheDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Cannot read selected file")
            val target = if (remoteDir.endsWith("/")) "$remoteDir$fileName" else "$remoteDir/$fileName"
            client.push(tempFile, target)
            tempFile.delete()
            target
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }
}
