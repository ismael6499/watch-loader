# WatchLoader ⌚📦

[![Android Phone SDK](https://img.shields.io/badge/Phone-Android%208.0%2B%20(API%2026%2B)-3DDC84.svg?style=flat&logo=android)](https://developer.android.com)
[![Wear OS SDK](https://img.shields.io/badge/Wear%20OS-3.0%2B%20(API%2030%2B)-4285F4.svg?style=flat&logo=wearos)](https://developer.android.com/wear)
[![Java 17](https://img.shields.io/badge/Java-17-ED8B00.svg?style=flat&logo=openjdk)](https://www.oracle.com/java/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**WatchLoader** is a dual-module **Android Phone (`:app`) + Wear OS (`:wear`)** companion utility built in **Java 17** to sideload, install, and update APKs and split-APK bundles on **Samsung Galaxy Watch** and Wear OS 3+ smartwatches directly from your phone — over **high-speed Wi-Fi TCP** (with automatic watch Wi-Fi wake via Bluetooth) or optional **Bluetooth Wearable Data Layer** fallback, without needing a PC or ADB Wi-Fi for everyday installs.

---

## ✨ Key Features

### ⚡ Fast Wi-Fi Upload + Bluetooth Fallback (`:app` + `:wear`)
- **On-Demand Wi-Fi Direct Transfer (Primary)**: Phone signals the watch over Bluetooth (`MessageClient` `/watchloader/wifi/prepare`); the watch wakes its Wi-Fi radio via `ConnectivityManager.requestNetwork(TRANSPORT_WIFI)` and opens an authenticated ephemeral TCP socket (`128-bit` token + `SHA-256` verification) for multi-MB/s transfers.
- **Bluetooth Fallback (`ChannelClient`)**: Secondary Wearable Data Layer streaming option when both devices are not on the same Wi-Fi network.
- **Full Two-Way Cancellation**: Cancel active Wi-Fi or Bluetooth uploads, active `PackageInstaller` sessions (`abandonSession`), and pending confirmation prompts from either the phone or the watch, automatically purging partial files.

### 📡 Remote Watch & Phone Wi-Fi / ADB Wi-Fi Controls
- **Watch Wi-Fi & ADB Wi-Fi Toggles**: Turn Watch Wi-Fi (`4s` off → `Auto` sleep cycle to save battery) and Watch ADB Wi-Fi (`adb_enabled` / `adb_wifi_enabled`) on or off directly from the phone.
- **Live mDNS Endpoint Discovery**: Host-filtered `_adb-tls-connect._tcp` discovery on both watch and phone (`NsdManager`) displays live `adb connect <ip>:<port>` commands with one-tap copy.
- **Phone ADB Wi-Fi Card, Shortcuts & Developer Shortcuts**: Local phone ADB Wi-Fi toggle, shortcuts to Developer Options on both devices, **Home Screen & Launcher Shortcuts** to toggle Phone and/or Watch ADB Wi-Fi silently in one tap (with optional open-app toggle, off by default), and an **Agent Watch Control** switch for automated ADB workflows.
- **Synchronous ADB Agent Endpoint (`content://com.nitsutech.watchloader.agent`)**: When Phone ADB Wi-Fi and Agent Control are enabled, external tools/agents connected via `adb` can synchronously query watch status, wake Watch Wi-Fi + enable Watch ADB Wi-Fi and wait for the live `ip:port` endpoint, renew the lease, and release it afterwards (only disabling Watch ADB Wi-Fi if the agent was the one that activated it, with a 5-minute safety auto-off timeout).

### 📱 Phone Companion (`:app`)
- **File Picker & Share Target**: Select `.apk`, `.apks`, or `.zip` split bundles, or share directly via **Share → WatchLoader** (`ACTION_SEND` / `ACTION_VIEW`).
- **Pre-Install Inspection & Version Diff**: Extracts app icon, label, `packageName`, `versionName`, `versionCode`, and split count locally, comparing against the version currently installed on the watch (*New install* vs. *Update vX → vY*).
- **Material 3 Dynamic UI & History**: System-adaptive light/dark Material 3 theme, persistent installation history with detailed `PackageInstaller` error diagnostics, and full English/Spanish localization.

### ⌚ Wear OS Companion (`:wear`)
- **Dark OLED UI**: Round/square-safe Wear OS layout with live permission checks, transfer progress, pending confirmation prompt, and a **Phone ADB Wi-Fi** remote card to check and toggle ADB Wi-Fi on the phone directly from the watch.
- **Smart Split Filtering & `PackageInstaller.Session`**: Filters `.apks`/`.zip` splits by watch ABI (`Build.SUPPORTED_ABIS`) and display density, launches the native confirmation dialog in foreground (or a high-priority notification in background), reports results back to the phone, and wipes temporary APK files immediately after install, failure, or cancellation.

---

## 🏗️ Project Architecture

```text
watch-loader/
├── common/                      # Shared Android library (Wearable protocol & DTOs)
│   └── com/nitsutech/watchloader/common/
│       ├── WatchProtocol.java   # Paths, commands, stream framing & auth tokens
│       ├── TransferMetadata.java
│       ├── WatchStatus.java
│       ├── WatchControlResult.java
│       ├── PhoneAdbStatus.java
│       ├── WifiPrepareResponse.java
│       └── InstallProgress.java / InstallResult.java
├── app/                         # Android Phone module (API 26+)
│   ├── agent/                   # WatchAgentProvider, WatchAgentController, WatchAgentLeaseStore, WatchAgentTimeoutReceiver
│   ├── data/                    # ApkInspector, StagedPackage, TransferHistoryRepository
│   ├── wearable/                # PhoneWearBridge, PhoneTransferService, PhoneNsdDiscovery, PhoneControlHelper
│   └── ui/                      # MainActivity, HistoryAdapter, StatusStringResolver
├── wear/                        # Wear OS Watch module (API 30+)
│   ├── installer/               # WearPackageInstaller, SplitFilter, InstallResultReceiver, WearStorageCleanup
│   ├── wearable/                # WatchWearListenerService, WatchTransferService, WatchWifiHelper, WatchControlHandler
│   └── ui/                      # WatchMainActivity (OLED UI & ADB setup screen)
└── scripts/test-ui-audit.js     # Automated XML layout & EN/ES i18n parity audit
```

---

## 🚀 Building & Setup

### Prerequisites
- JDK 17
- Android SDK 34 (`compileSdk 34`)
- Node.js (optional, for the UI & i18n parity audit)

### Run UI & i18n Parity Audit
```bash
node scripts/test-ui-audit.js
```

### Build APKs
Both `:app` and `:wear` must share the exact same `applicationId` (`com.nitsutech.watchloader`) and signing certificate for Google Play Services Wearable Data Layer communication.

- Optionally place a shared keystore at `signing/watchloader.jks` with `signing/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Without `signing/keystore.properties`, Gradle falls back to the standard Android debug keystore.

```bash
./gradlew :app:assembleRelease :wear:assembleRelease
```

### One-Time Watch Setup
After installing both APKs on your phone and Wear OS watch, enable Developer Options & Wireless Debugging on the watch once and run:

```bash
adb shell appops set com.nitsutech.watchloader REQUEST_INSTALL_PACKAGES allow
adb shell pm grant com.nitsutech.watchloader android.permission.WRITE_SECURE_SETTINGS
```

*(Optional, to also enable the local phone ADB Wi-Fi toggle)*:
```bash
adb shell pm grant com.nitsutech.watchloader android.permission.WRITE_SECURE_SETTINGS
```

Afterwards, you can disable ADB Wi-Fi on the watch and sideload APKs wirelessly anytime.

### 🤖 Agent Watch ADB Control (via Phone ADB Wi-Fi)
When Phone ADB Wi-Fi (`adb_wifi_enabled`) and the **Agent watch control** switch are enabled on the phone, an agent connected to the phone via `adb` can control the watch synchronously using `content call`:

```bash
# Query current watch Wi-Fi & ADB status (does not alter watch state or lease)
adb shell content call --uri content://com.nitsutech.watchloader.agent --method status

# Wake watch Wi-Fi, enable Watch ADB Wi-Fi if needed, and block until ip:port is ready
adb shell content call --uri content://com.nitsutech.watchloader.agent --method enable

# Optional: renew the 5-minute safety auto-off lease
adb shell content call --uri content://com.nitsutech.watchloader.agent --method renew

# Release: turns Watch ADB Wi-Fi off ONLY if the agent activated it (pass --extra force:b:true to force)
adb shell content call --uri content://com.nitsutech.watchloader.agent --method release
```

---

## 📄 License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details.
