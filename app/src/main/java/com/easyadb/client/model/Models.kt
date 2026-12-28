package com.easyadb.client.model

enum class ConnectionMode { WIFI, OTG }

enum class AppTab { HOME, APPS, FILES, DRIVE, SHELL }

data class SavedDevice(
    val name: String,
    val address: String,
)

data class RemoteApp(
    val packageName: String,
)

data class RemoteFile(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeLabel: String,
)
