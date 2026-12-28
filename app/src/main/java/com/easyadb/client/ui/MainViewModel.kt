package com.easyadb.client.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.easyadb.client.adb.AdbManager
import com.easyadb.client.drive.DriveItem
import com.easyadb.client.drive.GoogleDriveClient
import com.easyadb.client.model.*
import com.easyadb.client.ui.theme.AppThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class MainUiState(
    val language: AppLanguage = AppLanguage.IT,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val mode: ConnectionMode = ConnectionMode.WIFI,
    val currentTab: AppTab = AppTab.HOME,
    val ipInput: String = "192.168.1.45:5555",
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val deviceModel: String = "—",
    val statusMessage: String? = null,
    val lastApkName: String? = null,
    val savedDevices: List<SavedDevice> = listOf(
        SavedDevice("Mi Box S", "192.168.1.45:5555"),
        SavedDevice("TV Cucina", "192.168.1.60:5555"),
    ),
    val apps: List<RemoteApp> = emptyList(),
    val userAppsOnly: Boolean = true,
    val currentDir: String = "/sdcard/Download",
    val files: List<RemoteFile> = emptyList(),
    val shellInput: String = "",
    val shellOutput: String = "$ adb ready",
    val isCheckingUpdate: Boolean = false,
    val latestVersion: String? = null,
    val latestApkUrl: String = "https://github.com/kitgit74/canale-way/releases/latest/download/Vladuska_v1.0.0.apk",
    val pendingApks: List<Pair<Uri, String>> = emptyList(),
    val isInstallingApk: Boolean = false,
    val pendingUploadUri: Uri? = null,
    val pendingUploadName: String? = null,
    val isUploadingFile: Boolean = false,
    val pendingDeleteFile: RemoteFile? = null,
    val driveStack: List<Pair<String, String>> = listOf(GoogleDriveClient.DEFAULT_FOLDER_ID to "Must have"),
    val driveItems: List<DriveItem> = emptyList(),
    val isLoadingDrive: Boolean = false,
    val pendingDriveItem: DriveItem? = null,
    val errorDialogMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("easyadb_prefs", Context.MODE_PRIVATE)
    private val adb = AdbManager(application)

    private val _state = MutableStateFlow(
        MainUiState(
            language = AppLanguage.fromCode(prefs.getString("lang", AppLanguage.IT.code)),
            themeMode = AppThemeMode.fromCode(prefs.getString("theme_mode", AppThemeMode.DARK.code)),
            ipInput = prefs.getString("last_ip", "192.168.1.45:5555") ?: "192.168.1.45:5555",
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    fun setLanguage(lang: AppLanguage) {
        prefs.edit().putString("lang", lang.code).apply()
        _state.update { it.copy(language = lang) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString("theme_mode", mode.code).apply()
        _state.update { it.copy(themeMode = mode) }
    }

    fun setMode(mode: ConnectionMode) {
        _state.update { it.copy(mode = mode) }
    }

    fun setTab(tab: AppTab) {
        _state.update { it.copy(currentTab = tab) }
        if (tab == AppTab.APPS && _state.value.isConnected && _state.value.apps.isEmpty()) {
            refreshApps()
        } else if (tab == AppTab.FILES && _state.value.isConnected && _state.value.files.isEmpty()) {
            loadFiles(_state.value.currentDir)
        } else if (tab == AppTab.DRIVE && _state.value.driveItems.isEmpty()) {
            loadDriveFolder()
        }
    }

    fun setIpInput(value: String) {
        _state.update { it.copy(ipInput = value) }
    }

    fun selectSavedDevice(device: SavedDevice) {
        _state.update { it.copy(ipInput = device.address, mode = ConnectionMode.WIFI) }
        connect()
    }

    fun connect() {
        val address = _state.value.ipInput.trim()
        if (address.isEmpty()) return
        prefs.edit().putString("last_ip", address).apply()
        _state.update { it.copy(isConnecting = true, statusMessage = null) }

        viewModelScope.launch {
            adb.connect(address)
                .onSuccess { model ->
                    val updatedList = (_state.value.savedDevices + SavedDevice(model, address))
                        .distinctBy { it.address }
                    _state.update {
                        it.copy(
                            isConnected = true,
                            isConnecting = false,
                            deviceModel = model,
                            savedDevices = updatedList,
                            statusMessage = "$model ($address)"
                        )
                    }
                    refreshApps()
                    loadFiles(_state.value.currentDir)
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            isConnected = false,
                            isConnecting = false,
                            statusMessage = err.message ?: "Connection failed"
                        )
                    }
                }
        }
    }

    fun disconnect() {
        adb.disconnect()
        _state.update {
            it.copy(isConnected = false, deviceModel = "—", apps = emptyList(), files = emptyList())
        }
    }

    fun toggleUserAppsOnly(userOnly: Boolean) {
        _state.update { it.copy(userAppsOnly = userOnly) }
        refreshApps()
    }

    fun refreshApps() {
        if (!_state.value.isConnected) return
        viewModelScope.launch {
            adb.listPackages(_state.value.userAppsOnly)
                .onSuccess { list -> _state.update { it.copy(apps = list) } }
                .onFailure { err -> _state.update { it.copy(statusMessage = err.message) } }
        }
    }

    fun stopApp(pkg: String) {
        viewModelScope.launch {
            adb.forceStop(pkg)
                .onSuccess { _state.update { it.copy(statusMessage = "force-stop $pkg ✓") } }
                .onFailure { err -> _state.update { it.copy(statusMessage = err.message) } }
        }
    }

    fun uninstallApp(pkg: String) {
        viewModelScope.launch {
            adb.uninstall(pkg)
                .onSuccess { out ->
                    _state.update { it.copy(statusMessage = "$pkg: $out") }
                    refreshApps()
                }
                .onFailure { err -> _state.update { it.copy(statusMessage = err.message) } }
        }
    }

    private fun resolveDisplayName(uri: Uri): String =
        getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) cursor.getString(idx) else null
        } ?: uri.lastPathSegment ?: "app.apk"

    fun requestInstallApks(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val items = uris.map { it to resolveDisplayName(it) }
        _state.update { it.copy(pendingApks = items) }
    }

    fun cancelInstallApk() {
        _state.update { it.copy(pendingApks = emptyList()) }
    }

    fun confirmInstallApk() {
        val queue = _state.value.pendingApks
        if (queue.isEmpty()) return
        val s = stringsFor(_state.value.language)
        if (!_state.value.isConnected) {
            _state.update { it.copy(pendingApks = emptyList(), statusMessage = s.noDevice) }
            return
        }
        _state.update {
            it.copy(
                pendingApks = emptyList(),
                isInstallingApk = true,
                statusMessage = "${s.installingApk} (0/${queue.size})"
            )
        }
        viewModelScope.launch {
            var okCount = 0
            val errors = mutableListOf<String>()
            var lastName: String? = null
            queue.forEachIndexed { idx, (uri, displayName) ->
                _state.update {
                    it.copy(statusMessage = "${s.installingApk} ${idx + 1}/${queue.size}: $displayName")
                }
                adb.installApk(uri)
                    .onSuccess { name ->
                        okCount++
                        lastName = name
                    }
                    .onFailure { err ->
                        errors.add("$displayName: ${err.message}")
                    }
            }
            val summary = if (errors.isEmpty()) {
                "${s.installBatchSummary} $okCount/${queue.size} ✓"
            } else {
                "${s.installBatchSummary} $okCount/${queue.size} • ${errors.first()}"
            }
            _state.update {
                it.copy(
                    isInstallingApk = false,
                    lastApkName = lastName ?: it.lastApkName,
                    statusMessage = summary,
                    errorDialogMessage = if (errors.isNotEmpty()) errors.joinToString("\n\n") else null
                )
            }
            refreshApps()
        }
    }

    fun loadFiles(path: String) {
        if (!_state.value.isConnected) return
        viewModelScope.launch {
            adb.listFiles(path)
                .onSuccess { list -> _state.update { it.copy(currentDir = path, files = list) } }
                .onFailure { err -> _state.update { it.copy(statusMessage = err.message) } }
        }
    }

    fun navigateUp() {
        val current = _state.value.currentDir.trimEnd('/')
        val parent = current.substringBeforeLast('/', "/sdcard").ifBlank { "/" }
        loadFiles(parent)
    }

    fun requestUploadFile(uri: Uri) {
        val name = getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx != -1 && cursor.moveToFirst()) cursor.getString(idx) else null
        } ?: uri.lastPathSegment ?: "file"
        _state.update { it.copy(pendingUploadUri = uri, pendingUploadName = name) }
    }

    fun cancelUploadFile() {
        _state.update { it.copy(pendingUploadUri = null, pendingUploadName = null) }
    }

    fun confirmUploadFile() {
        val uri = _state.value.pendingUploadUri ?: return
        val s = stringsFor(_state.value.language)
        if (!_state.value.isConnected) {
            _state.update {
                it.copy(pendingUploadUri = null, pendingUploadName = null, statusMessage = s.noDevice)
            }
            return
        }
        _state.update {
            it.copy(
                pendingUploadUri = null,
                pendingUploadName = null,
                isUploadingFile = true,
                statusMessage = s.uploadingFile
            )
        }
        viewModelScope.launch {
            adb.pushFile(uri, _state.value.currentDir)
                .onSuccess { target ->
                    _state.update {
                        it.copy(isUploadingFile = false, statusMessage = "$target — ${s.uploadedOk}")
                    }
                    loadFiles(_state.value.currentDir)
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(isUploadingFile = false, statusMessage = "${s.errorPrefix} ${err.message}")
                    }
                }
        }
    }

    fun requestDeleteFile(file: RemoteFile) {
        _state.update { it.copy(pendingDeleteFile = file) }
    }

    fun cancelDeleteFile() {
        _state.update { it.copy(pendingDeleteFile = null) }
    }

    fun confirmDeleteFile() {
        val target = _state.value.pendingDeleteFile ?: return
        val s = stringsFor(_state.value.language)
        _state.update { it.copy(pendingDeleteFile = null) }
        viewModelScope.launch {
            adb.deleteFile(target.path, target.isDirectory)
                .onSuccess {
                    _state.update { it.copy(statusMessage = "${target.name} — ${s.deletedOk}") }
                    loadFiles(_state.value.currentDir)
                }
                .onFailure { err ->
                    _state.update { it.copy(statusMessage = "${s.errorPrefix} ${err.message}") }
                }
        }
    }

    fun loadDriveFolder(folderId: String = _state.value.driveStack.last().first) {
        _state.update { it.copy(isLoadingDrive = true) }
        viewModelScope.launch {
            GoogleDriveClient.listFolder(folderId)
                .onSuccess { items ->
                    _state.update { it.copy(driveItems = items, isLoadingDrive = false) }
                }
                .onFailure { err ->
                    val s = stringsFor(_state.value.language)
                    _state.update {
                        it.copy(
                            isLoadingDrive = false,
                            statusMessage = "${s.errorPrefix} ${err.message}"
                        )
                    }
                }
        }
    }

    fun openDriveFolder(item: DriveItem) {
        _state.update { it.copy(driveStack = it.driveStack + (item.id to item.name)) }
        loadDriveFolder(item.id)
    }

    fun navigateDriveUp() {
        val stack = _state.value.driveStack
        if (stack.size <= 1) {
            _state.update { it.copy(currentTab = AppTab.HOME) }
            return
        }
        val next = stack.dropLast(1)
        _state.update { it.copy(driveStack = next) }
        loadDriveFolder(next.last().first)
    }

    fun requestDriveAction(item: DriveItem) {
        if (item.isFolder) {
            openDriveFolder(item)
        } else {
            _state.update { it.copy(pendingDriveItem = item) }
        }
    }

    fun cancelDriveAction() {
        _state.update { it.copy(pendingDriveItem = null) }
    }

    fun confirmDriveAction() {
        val item = _state.value.pendingDriveItem ?: return
        val s = stringsFor(_state.value.language)
        if (!_state.value.isConnected) {
            _state.update { it.copy(pendingDriveItem = null, statusMessage = s.noDevice) }
            return
        }
        _state.update {
            it.copy(
                pendingDriveItem = null,
                isInstallingApk = item.isApk,
                isUploadingFile = !item.isApk,
                statusMessage = "${s.driveDownloading} ${item.name}"
            )
        }
        viewModelScope.launch {
            val dl = GoogleDriveClient.downloadFile(getApplication(), item) { pct ->
                _state.update { it.copy(statusMessage = "${s.driveDownloading} ${item.name} ($pct%)") }
            }
            dl.onFailure { err ->
                _state.update {
                    it.copy(
                        isInstallingApk = false,
                        isUploadingFile = false,
                        statusMessage = "${s.errorPrefix} ${err.message}",
                        errorDialogMessage = "${item.name}\n${err.message}"
                    )
                }
            }.onSuccess { localFile ->
                if (item.isApk) {
                    _state.update { it.copy(statusMessage = "${s.installingApk} ${item.name}") }
                    adb.installApkFile(localFile, item.name)
                        .onSuccess { name ->
                            _state.update {
                                it.copy(
                                    isInstallingApk = false,
                                    lastApkName = name,
                                    statusMessage = "$name — ${s.installedOk}"
                                )
                            }
                            refreshApps()
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    isInstallingApk = false,
                                    statusMessage = "${s.errorPrefix} ${err.message}",
                                    errorDialogMessage = "${item.name}\n${err.message}"
                                )
                            }
                        }
                } else {
                    _state.update { it.copy(statusMessage = "${s.uploadingFile} ${item.name}") }
                    adb.pushLocalFile(localFile, _state.value.currentDir, item.name)
                        .onSuccess { target ->
                            _state.update {
                                it.copy(
                                    isUploadingFile = false,
                                    statusMessage = "$target — ${s.uploadedOk}"
                                )
                            }
                            loadFiles(_state.value.currentDir)
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    isUploadingFile = false,
                                    statusMessage = "${s.errorPrefix} ${err.message}",
                                    errorDialogMessage = "${item.name}\n${err.message}"
                                )
                            }
                        }
                }
            }
        }
    }

    fun dismissErrorDialog() {
        _state.update { it.copy(errorDialogMessage = null) }
    }

    fun setShellInput(value: String) {
        _state.update { it.copy(shellInput = value) }
    }

    fun runShellCommand(command: String = _state.value.shellInput) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        viewModelScope.launch {
            adb.shell(cmd)
                .onSuccess { out ->
                    _state.update {
                        it.copy(
                            shellInput = "",
                            shellOutput = "$ $cmd\n${out.ifBlank { "(ok)" }}\n\n${it.shellOutput}".take(4000)
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(shellOutput = "$ $cmd\nERR: ${err.message}\n\n${it.shellOutput}".take(4000))
                    }
                }
        }
    }

    fun checkForUpdates(currentVersion: String, onOpenUrl: (String) -> Unit) {
        val s = stringsFor(_state.value.language)
        _state.update { it.copy(isCheckingUpdate = true, statusMessage = s.updateChecking) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL("https://api.github.com/repos/kitgit74/canale-way/releases/latest")
                        .openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    try {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val json = JSONObject(body)
                        val tag = json.optString("tag_name").removePrefix("v").trim()
                        var downloadUrl = "https://github.com/kitgit74/canale-way/releases/latest/download/Vladuska_v1.0.0.apk"
                        val assets = json.optJSONArray("assets")
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val asset = assets.getJSONObject(i)
                                if (asset.optString("name").endsWith(".apk")) {
                                    downloadUrl = asset.optString("browser_download_url", downloadUrl)
                                    break
                                }
                            }
                        }
                        Pair(tag, downloadUrl)
                    } finally {
                        conn.disconnect()
                    }
                }
            }

            result.onSuccess { (tag, url) ->
                val isNewer = tag.isNotBlank() && tag != currentVersion
                _state.update {
                    it.copy(
                        isCheckingUpdate = false,
                        latestVersion = tag.ifBlank { null },
                        latestApkUrl = url,
                        statusMessage = if (isNewer) "${s.updateAvailablePrefix} v$tag" else "${s.updateUpToDate} (v$currentVersion)"
                    )
                }
                onOpenUrl(url)
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isCheckingUpdate = false,
                        statusMessage = "${s.errorPrefix} ${err.message}"
                    )
                }
                onOpenUrl(_state.value.latestApkUrl)
            }
        }
    }

    override fun onCleared() {
        adb.disconnect()
        super.onCleared()
    }
}
