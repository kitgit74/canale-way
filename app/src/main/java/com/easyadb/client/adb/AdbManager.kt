package com.easyadb.client.adb

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.easyadb.client.model.RemoteApp
import com.easyadb.client.model.RemoteFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Native Google AOSP `adb` binary wrapper (exact same engine as adbLink).
 * Executes `libadb.so` extracted into applicationInfo.nativeLibraryDir.
 */
class AdbManager(private val context: Context) {

    private val mutex = Mutex()
    private var targetSerial: String? = null

    val isConnected: Boolean
        get() = targetSerial != null

    private val adbBinary: File by lazy {
        File(context.applicationInfo.nativeLibraryDir, "libadb.so")
    }

    private fun runAdb(vararg args: String, timeoutSec: Long = 180): Pair<Int, String> {
        if (!adbBinary.exists()) {
            throw IOException("Native ADB binary missing at ${adbBinary.absolutePath}")
        }
        val cmd = listOf(adbBinary.absolutePath) + args
        val pb = ProcessBuilder(cmd)
            .redirectErrorStream(true)
        val env = pb.environment()
        env["HOME"] = context.filesDir.absolutePath
        env["TMPDIR"] = context.cacheDir.absolutePath
        env["ADB_VENDOR_KEYS"] = File(context.filesDir, ".android").absolutePath

        File(context.filesDir, ".android").mkdirs()

        val process = pb.start()
        val outputBuf = StringBuilder()
        val readerThread = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (outputBuf.length < 32_000) {
                            outputBuf.appendLine(line)
                        }
                    }
                }
            }
        }
        readerThread.start()

        val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            readerThread.join(1000)
            throw IOException("ADB timeout after ${timeoutSec}s")
        }
        readerThread.join(2000)
        return process.exitValue() to outputBuf.toString().trim()
    }

    private fun runForTarget(vararg args: String, timeoutSec: Long = 180): Pair<Int, String> {
        val serial = targetSerial ?: throw IOException("Not connected")
        return runAdb("-s", serial, *args, timeoutSec = timeoutSec)
    }

    suspend fun connect(rawAddress: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val cleaned = rawAddress.trim()
                val parts = cleaned.split(":")
                val host = parts[0].trim()
                val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 5555
                require(host.isNotBlank()) { "IP address is empty" }
                val serial = "$host:$port"

                val (_, out) = runAdb("connect", serial, timeoutSec = 25)
                if (out.contains("failed", ignoreCase = true) ||
                    out.contains("cannot connect", ignoreCase = true) ||
                    out.contains("unable to connect", ignoreCase = true)
                ) {
                    error(out)
                }

                targetSerial = serial
                val (code, modelOut) = runForTarget("shell", "getprop ro.product.model", timeoutSec = 15)
                if (code != 0) {
                    targetSerial = null
                    error(modelOut.ifBlank { out.ifBlank { "Device did not respond" } })
                }
                modelOut.trim().ifBlank { host }
            }
        }
    }

    fun disconnect() {
        val serial = targetSerial
        targetSerial = null
        if (serial != null) {
            runCatching { runAdb("disconnect", serial, timeoutSec = 5) }
        }
    }

    suspend fun shell(command: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val (_, out) = runForTarget("shell", command, timeoutSec = 60)
                out
            }
        }
    }

    suspend fun listPackages(userOnly: Boolean): Result<List<RemoteApp>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val cmd = if (userOnly) "pm list packages -3" else "pm list packages"
                val (_, out) = runForTarget("shell", cmd, timeoutSec = 30)
                out.lineSequence()
                    .map { it.removePrefix("package:").trim() }
                    .filter { it.isNotBlank() && !it.startsWith("*") }
                    .sorted()
                    .map { RemoteApp(it) }
                    .toList()
            }
        }
    }

    suspend fun forceStop(packageName: String): Result<String> =
        shell("am force-stop $packageName")

    suspend fun uninstall(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val (_, out) = runForTarget("shell", "pm uninstall $packageName", timeoutSec = 30)
                out.ifBlank { "OK" }
            }
        }
    }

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
                    installWithNativeAdb(tempFile, fileName)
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
                    installWithNativeAdb(localFile, displayName)
                } finally {
                    localFile.delete()
                }
            }
        }
    }

    private fun installWithNativeAdb(localFile: File, displayName: String): String {
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val remoteTmp = "/data/local/tmp/$safeName"

        val (pushCode, pushOut) = runForTarget("push", localFile.absolutePath, remoteTmp, timeoutSec = 300)
        if (pushCode != 0) {
            error("Push failed: ${pushOut.ifBlank { "exit $pushCode" }}")
        }

        val (installCode, installOut) = runForTarget("shell", "pm install -r -t \"$remoteTmp\"", timeoutSec = 180)
        runCatching { runForTarget("shell", "rm -f \"$remoteTmp\"", timeoutSec = 15) }

        if (installCode == 0 && installOut.contains("Success", ignoreCase = true)) {
            return displayName
        }
        error(installOut.ifBlank { "Install failed (exit $installCode)" })
    }

    suspend fun listFiles(dirPath: String): Result<List<RemoteFile>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val safePath = dirPath.ifBlank { "/sdcard" }
                val (_, out) = runForTarget("shell", "ls -la \"$safePath\"", timeoutSec = 25)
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
                    val (code, out) = runForTarget("push", tempFile.absolutePath, target, timeoutSec = 300)
                    if (code != 0) error(out.ifBlank { "Push failed (exit $code)" })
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
                    val (code, out) = runForTarget("push", localFile.absolutePath, target, timeoutSec = 300)
                    if (code != 0) error(out.ifBlank { "Push failed (exit $code)" })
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
                val (_, out) = runForTarget("shell", "rm $flag \"$remotePath\"", timeoutSec = 30)
                out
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
