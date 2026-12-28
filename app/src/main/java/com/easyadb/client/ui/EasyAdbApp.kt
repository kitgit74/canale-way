package com.easyadb.client.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.easyadb.client.drive.DriveItem
import com.easyadb.client.model.*
import com.easyadb.client.ui.theme.AppThemeMode

@Composable
fun EasyAdbApp(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val s = remember(state.language) { stringsFor(state.language) }
    val context = LocalContext.current
    val currentVersion = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.1"
        }.getOrDefault("1.0.1")
    }
    val openUrl: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) vm.requestInstallApks(uris) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.requestUploadFile(uri) }

    if (state.pendingApks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = vm::cancelInstallApk,
            title = {
                Text(
                    text = if (state.pendingApks.size == 1) s.confirmInstallTitle
                    else "${s.confirmInstallTitle} (${state.pendingApks.size})",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.pendingApks.forEach { (_, name) ->
                        Text("• $name", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!state.isConnected) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = s.noDevice,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = vm::confirmInstallApk) {
                    Text(s.confirmYes)
                }
            },
            dismissButton = {
                TextButton(onClick = vm::cancelInstallApk) {
                    Text(s.confirmCancel)
                }
            }
        )
    }

    if (state.pendingDeleteFile != null) {
        val target = state.pendingDeleteFile!!
        AlertDialog(
            onDismissRequest = vm::cancelDeleteFile,
            title = { Text(s.confirmDeleteTitle, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = target.name,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = vm::confirmDeleteFile,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(s.confirmDeleteYes)
                }
            },
            dismissButton = {
                TextButton(onClick = vm::cancelDeleteFile) {
                    Text(s.confirmCancel)
                }
            }
        )
    }

    if (state.pendingUploadUri != null && state.pendingUploadName != null) {
        AlertDialog(
            onDismissRequest = vm::cancelUploadFile,
            title = { Text(s.confirmUploadTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${s.confirmInstallBody} ${state.pendingUploadName}")
                    Text(
                        text = "→ ${state.currentDir}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!state.isConnected) {
                        Text(
                            text = s.noDevice,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = vm::confirmUploadFile) {
                    Text(s.confirmUploadYes)
                }
            },
            dismissButton = {
                TextButton(onClick = vm::cancelUploadFile) {
                    Text(s.confirmCancel)
                }
            }
        )
    }

    if (state.pendingDriveItem != null) {
        val item = state.pendingDriveItem!!
        AlertDialog(
            onDismissRequest = vm::cancelDriveAction,
            title = {
                Text(
                    text = if (item.isApk) s.confirmInstallTitle else s.confirmUploadTitle,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.name, fontSize = 13.sp)
                    if (!item.isApk) {
                        Text(
                            text = "→ ${state.currentDir}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!state.isConnected) {
                        Text(
                            text = s.noDevice,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = vm::confirmDriveAction) {
                    Text(if (item.isApk) s.confirmYes else s.confirmUploadYes)
                }
            },
            dismissButton = {
                TextButton(onClick = vm::cancelDriveAction) {
                    Text(s.confirmCancel)
                }
            }
        )
    }

    if (!state.errorDialogMessage.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = vm::dismissErrorDialog,
            title = { Text(s.errorPrefix.trimEnd(':'), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) },
            text = {
                Text(
                    text = state.errorDialogMessage!!,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                Button(onClick = vm::dismissErrorDialog) {
                    Text("OK")
                }
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                val items = listOf(
                    Triple(AppTab.HOME, s.tabHome, Icons.Rounded.Dashboard),
                    Triple(AppTab.APPS, s.tabApps, Icons.Rounded.Apps),
                    Triple(AppTab.FILES, s.tabFiles, Icons.Rounded.Folder),
                )
                items.forEach { (tab, label, icon) ->
                    NavigationBarItem(
                        selected = state.currentTab == tab,
                        onClick = { vm.setTab(tab) },
                        icon = { Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp)) },
                        label = {
                            Text(
                                label,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 11.sp
                            )
                        }
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .padding(horizontal = 12.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            // Top bar: App title (indented from edge) + single Language Dropdown (IT / MD / UA) + Dark/Papyrus toggle
            TopControlBar(
                title = s.appTitle,
                language = state.language,
                themeMode = state.themeMode,
                s = s,
                onSelectLanguage = vm::setLanguage,
                onSelectTheme = vm::setThemeMode,
            )

            Spacer(Modifier.height(8.dp))

            // Compact Connection Card with IP:port input (Wi-Fi) or OTG info
            ConnectionCard(
                state = state,
                s = s,
                onIpChange = vm::setIpInput,
                onConnect = vm::connect,
                onDisconnect = vm::disconnect,
            )

            if (state.isInstallingApk || state.isUploadingFile) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!state.statusMessage.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.statusMessage!!,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            Spacer(Modifier.height(10.dp))

            // Main Content by Tab
            Box(modifier = Modifier.weight(1f)) {
                when (state.currentTab) {
                    AppTab.HOME -> HomeTilesScreen(
                        state = state,
                        s = s,
                        currentVersion = currentVersion,
                        onInstallApk = { apkPicker.launch(arrayOf("*/*")) },
                        onOpenTab = vm::setTab,
                        onCheckUpdate = { vm.checkForUpdates(currentVersion, openUrl) },
                    )
                    AppTab.APPS -> AppsScreen(
                        state = state,
                        s = s,
                        onToggleUserOnly = vm::toggleUserAppsOnly,
                        onRefresh = vm::refreshApps,
                        onStop = vm::stopApp,
                        onUninstall = vm::uninstallApp,
                    )
                    AppTab.FILES -> FilesScreen(
                        state = state,
                        s = s,
                        onOpenDir = vm::loadFiles,
                        onNavigateUp = vm::navigateUp,
                        onPushFile = { filePicker.launch(arrayOf("*/*")) },
                        onDeleteFile = vm::requestDeleteFile,
                    )
                    AppTab.DRIVE -> DriveScreen(
                        state = state,
                        s = s,
                        onBack = vm::navigateDriveUp,
                        onRefresh = { vm.loadDriveFolder() },
                        onItemClick = vm::requestDriveAction,
                    )
                    AppTab.SHELL -> Unit
                }
            }
        }
        }
    }
}

@Composable
private fun TopControlBar(
    title: String,
    language: AppLanguage,
    themeMode: AppThemeMode,
    s: UiStrings,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
) {
    var langExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 18.dp)
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Single compact language switcher button -> dropdown with IT, MD, UA
            Box {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                        .clip(RoundedCornerShape(50))
                        .clickable { langExpanded = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Language,
                            contentDescription = s.languageMenuTitle,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = language.badge,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Icon(
                            Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                DropdownMenu(
                    expanded = langExpanded,
                    onDismissRequest = { langExpanded = false }
                ) {
                    AppLanguage.entries.forEach { lang ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "${lang.badge} — ${lang.fullName}",
                                    fontWeight = if (lang == language) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            leadingIcon = {
                                if (lang == language) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            onClick = {
                                onSelectLanguage(lang)
                                langExpanded = false
                            }
                        )
                    }
                }
            }

            // Single button theme toggle: tap once for Dark / Papyrus (sun/moon icon)
            val isDark = themeMode == AppThemeMode.DARK
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .size(34.dp)
                    .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                    .clip(CircleShape)
                    .clickable {
                        onSelectTheme(if (isDark) AppThemeMode.PAPYRUS else AppThemeMode.DARK)
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = if (isDark) "Papyrus" else "Dark",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeChip(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(15.dp),
            tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ConnectionCard(
    state: MainUiState,
    s: UiStrings,
    onIpChange: (String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val dotColor = when {
        state.isConnected -> Color(0xFF16A34A)
        state.isConnecting -> Color(0xFFF59E0B)
        else -> Color(0xFF9CA3AF)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                    Text(
                        text = when {
                            state.isConnecting -> s.statusConnecting
                            state.isConnected -> "${state.deviceModel} • ${s.statusConnected}"
                            else -> "${s.noDevice} • ${s.statusDisconnected}"
                        },
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (state.isConnected) {
                    Text(
                        text = s.disconnectBtn,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDisconnect)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = state.ipInput,
                    onValueChange = onIpChange,
                    placeholder = { Text(s.ipHint, fontSize = 11.sp, maxLines = 1) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = LocalTextStyle.current.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                )
                Button(
                    onClick = onConnect,
                    enabled = !state.isConnecting,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(s.connectBtn, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun HomeTilesScreen(
    state: MainUiState,
    s: UiStrings,
    currentVersion: String,
    onInstallApk: () -> Unit,
    onOpenTab: (AppTab) -> Unit,
    onCheckUpdate: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 2x2 Quick Action Tiles (Variant 1)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.InstallMobile,
                title = s.tileInstall,
                subtitle = s.tileInstallSub,
                highlighted = true,
                onClick = onInstallApk
            )
            ActionTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Apps,
                title = s.tileApps,
                subtitle = s.tileAppsSub,
                onClick = { onOpenTab(AppTab.APPS) }
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Folder,
                title = s.tileFiles,
                subtitle = s.tileFilesSub,
                onClick = { onOpenTab(AppTab.FILES) }
            )
            ActionTile(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.DeleteOutline,
                title = s.tileUninstall,
                subtitle = s.tileUninstallSub,
                isDestructive = true,
                onClick = { onOpenTab(AppTab.APPS) }
            )
        }

        // Two compact bottom buttons: "Оновити" and "Must have" (no links shown)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = !state.isCheckingUpdate, onClick = onCheckUpdate)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Rounded.SystemUpdate,
                        contentDescription = s.updateBtn,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = s.updateBtn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onOpenTab(AppTab.DRIVE) }
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Rounded.CloudDownload,
                        contentDescription = s.mustHaveBtn,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = s.mustHaveBtn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Last APK info card
        if (!state.lastApkName.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(s.lastApkLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        state.lastApkName,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean = false,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = when {
        highlighted -> MaterialTheme.colorScheme.onPrimary
        isDestructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bg,
        tonalElevation = 0.dp,
        modifier = modifier
            .height(106.dp)
            .border(width = 1.dp, color = borderColor, shape = RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = title, tint = fg, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(10.dp))
            Text(
                title,
                color = fg,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AppsScreen(
    state: MainUiState,
    s: UiStrings,
    onToggleUserOnly: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onStop: (String) -> Unit,
    onUninstall: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.userAppsOnly,
                    onClick = { onToggleUserOnly(true) },
                    label = { Text(s.userAppsOnly, fontSize = 12.sp) }
                )
                FilterChip(
                    selected = !state.userAppsOnly,
                    onClick = { onToggleUserOnly(false) },
                    label = { Text(s.allApps, fontSize = 12.sp) }
                )
            }
            TextButton(onClick = onRefresh) {
                Text(s.btnRefresh, fontSize = 12.sp)
            }
        }

        if (!state.isConnected) {
            Text(s.noDevice, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.apps, key = { it.packageName }) { app ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = app.packageName,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = { onStop(app.packageName) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(s.btnStop, fontSize = 12.sp)
                                }
                                TextButton(
                                    onClick = { onUninstall(app.packageName) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(s.btnRemove, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesScreen(
    state: MainUiState,
    s: UiStrings,
    onOpenDir: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onPushFile: () -> Unit,
    onDeleteFile: (RemoteFile) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = state.currentDir,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onNavigateUp) { Text(s.btnBack, fontSize = 12.sp) }
                Button(
                    onClick = onPushFile,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(s.btnPush, fontSize = 12.sp)
                }
            }
        }

        if (!state.isConnected) {
            Text(s.noDevice, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.files, key = { it.path }) { item ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .clickable(enabled = item.isDirectory) { onOpenDir(item.path) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    if (item.isDirectory) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile,
                                    contentDescription = null,
                                    tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(item.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (item.isDirectory) s.folderLabel else item.sizeLabel,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = { onDeleteFile(item) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = s.confirmDeleteYes,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveScreen(
    state: MainUiState,
    s: UiStrings,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onItemClick: (DriveItem) -> Unit,
) {
    val currentTitle = state.driveStack.lastOrNull()?.second ?: s.mustHaveBtn
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = s.btnBack)
                }
                Text(
                    text = currentTitle,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onRefresh) {
                Text(s.btnRefresh, fontSize = 12.sp)
            }
        }

        if (state.isLoadingDrive) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else if (state.driveItems.isEmpty()) {
            Text(s.driveEmpty, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.driveItems, key = { it.id }) { item ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onItemClick(item) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = when {
                                        item.isFolder -> Icons.Rounded.Folder
                                        item.isApk -> Icons.Rounded.InstallMobile
                                        else -> Icons.Rounded.InsertDriveFile
                                    },
                                    contentDescription = null,
                                    tint = if (item.isFolder || item.isApk) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = item.name,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (item.modified.isNotBlank()) {
                                Text(
                                    text = item.modified,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShellScreen(
    state: MainUiState,
    s: UiStrings,
    onInputChange: (String) -> Unit,
    onRun: () -> Unit,
    onQuickCmd: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("df -h", "getprop ro.product.model", "pm list packages -3 | wc -l", "reboot")) { cmd ->
                AssistChip(
                    onClick = { onQuickCmd(cmd) },
                    label = { Text(cmd, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
        ) {
            LazyColumn(modifier = Modifier.padding(12.dp)) {
                item {
                    Text(
                        text = state.shellOutput,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.shellInput,
                onValueChange = onInputChange,
                placeholder = { Text(s.shellHint, fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onRun,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(s.btnSend, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
