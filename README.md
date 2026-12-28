# Canale Way

Ad-free Android ADB client built with Kotlin & Jetpack Compose for managing Android TV boxes, TVs, and phones over **Wi‑Fi / ZeroTier** (and USB OTG UI support).

## Features
- Tile-based quick dashboard (Variant 1)
- Direct **IP:port** connection input (local Wi‑Fi or ZeroTier IP)
- Single compact language switcher: **IT (Italiano)** / **MD (Moldovenească)** / **UA (Українська)**
- Install APK files from phone storage
- App manager: list user/all packages, force stop, uninstall
- File manager: browse remote directories and push files
- Built-in ADB Shell with quick command chips
- Powered by [`dadb`](https://github.com/mobile-dev-inc/dadb) (no desktop ADB server required)

## Download
Grab the latest `app-debug.apk` from the **Releases** tab.

## Build
```bash
gradle assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`
