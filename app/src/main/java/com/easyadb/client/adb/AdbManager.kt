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
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

    private fun intLe(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun readIntLe(bytes: ByteArray): Int =
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int

    /**
     * Official ADB sync SEND protocol using small 8 KB DATA chunks and
     * explicitly waiting for adbd's 8-byte OKAY/FAIL ack before QUIT.
     * Fixes Broken pipe and Size mismatch on Amazon Fire TV (AFTMM / Fire OS 6).
     */
    private fun adbSyncSend(client: Dadb, localFile: File, remotePath: String, chunkSize: Int) {
        val pathAndMode = "$remotePath,33188".toByteArray(Charsets.UTF_8) // 0100644
        val mtime = (localFile.lastModified() / 1000L).toInt()

        client.open("sync:").use { stream ->
            val sink = stream.sink
            val source = stream.source

            // SEND header + path,mode
            sink.write("SEND".toByteArray(Charsets.US_ASCII))
            sink.write(intLe(pathAndMode.size))
            sink.write(pathAndMode)
            sink.flush()

            // DATA chunks
            val buffer = ByteArray(chunkSize)
            FileInputStream(localFile).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    sink.write("DATA".toByteArray(Charsets.US_ASCII))
                    sink.write(intLe(read))
                    sink.write(buffer, 0, read)
                    sink.flush()
                }
            }

            // DONE + mtime
            sink.write("DONE".toByteArray(Charsets.US_ASCII))
            sink.write(intLe(mtime))
            sink.flush()

            // Wait for adbd's OKAY / FAIL response (ensures 100% flushed to disk!)
            val statusBytes = source.readByteArray(4)
            val status = String(statusBytes, Charsets.US_ASCII)
            val lenBytes = source.readByteArray(4)
            val msgLen = readIntLe(lenBytes)
            if (status != "OKAY") {
                val msg = if (msgLen in 1..4096) {
                    String(source.readByteArray(msgLen.toLong()), Charsets.UTF_8)
                } else ""
                throw IOException("SYNC $status: $msg")
            }

            // Clean QUIT
            runCatching {
                sink.write("QUIT".toByteArray(Charsets.US_ASCII))
                sink.write(intLe(0))
                sink.flush()
            }
        }
    }

    private fun pushFileReliable(localFile: File, remotePath: String) {
        val host = lastHost ?: throw IOException("Not connected")
        val errors = mutableListOf<String>()

        // Strategy 1: Custom ADB sync SEND with 8 KB chunks + OKAY ack
        try {
            val client = openConnection(host, lastPort)
            adbSyncSend(client, localFile, remotePath, chunkSize = 8 * 1024)
            return
        } catch (e: Throwable) {
            errors.add("sync8k: ${e.message}")
        }

        // Strategy 2: Even smaller 4 KB chunks (for very strict Wi-Fi / Fire OS buffers)
        try {
            val client = openConnection(host, lastPort)
            adbSyncSend(client, localFile, remotePath, chunkSize = 4 * 1024)
            return
        } catch (e: Throwable) {
            errors.add("sync4k: ${e.message}")
        }

        // Strategy 3: Native dadb.push
        try {
            val client = openConnection(host, lastPort)
            client.push(localFile, remotePath)
            return
        } catch (e: Throwable) {
            errors.add("dadb: ${e.message}")
        }

        throw IOException("Push failed (${errors.joinToString("; ")})")
    }

    private fun installApkReliable(localFile: File, displayName: String): String {
        val host = lastHost ?: throw IOException("Not connected")
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val errors = mutableListOf<String>()

        // Strategy 1: Upload to /data/local/tmp via 8KB/4KB ADB sync + OKAY ack, then pm install -r -t
        val remoteTmp = "/data/local/tmp/$safeName"
        try {
            pushFileReliable(localFile, remoteTmp)
            val out = withReconnect { client ->
                val r = client.shell("pm install -r -t \"$remoteTmp\"")
                (r.output + r.errorOutput).trim()
            }
            runCatching { withReconnect { it.shell("rm -f \"$remoteTmp\"") } }
            if (out.contains("Success", ignoreCase = true)) return displayName
            errors.add("tmp: ${out.ifBlank { "no output" }}")
        } catch (e: Throwable) {
            runCatching { withReconnect { it.shell("rm -f \"$remoteTmp\"") } }
            errors.add("tmp: ${e.message}")
        }

        // Strategy 2: Upload to /sdcard/Download via 8KB/4KB ADB sync + OKAY ack, then pm install -r -t
        val remoteSd = "/sdcard/Download/$safeName"
        try {
            pushFileReliable(localFile, remoteSd)
            val out = withReconnect { client ->
                val r = client.shell("pm install -r -t \"$remoteSd\"")
                (r.output + r.errorOutput).trim()
            }
            if (out.contains("Success", ignoreCase = true)) return displayName
            errors.add("sd: ${out.ifBlank { "no output" }}")
        } catch (e: Throwable) {
            errors.add("sd: ${e.message}")
        }

        // Strategy 3: Native dadb.install
        try {
            val client = openConnection(host, lastPort)
            client.install(localFile)
            return displayName
        } catch (e: Throwable) {
            errors.add("stream: ${e.message}")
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
