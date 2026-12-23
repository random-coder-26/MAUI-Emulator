# Native MediaTek MAUI QEMU Engine (`native-qemu`)

This directory contains the custom QEMU `arm-softmmu` MediaTek feature-phone / smartwatch machine definition (`hw/arm/mt626x.c`) and the Android NDK cross-compilation script (`scripts/build-qemu-android.sh`).

## Supported Machine Targets
| Machine Flag | SoC | Chip ID (`0x80000008`) | Typical Devices |
| :--- | :--- | :--- | :--- |
| `-machine mt6261` | MediaTek MT6261DA / MT6261A | `0x6261` | DZ09 Smartwatch, Nokia S30+ (215/216/222), MAUI 11C |
| `-machine mt6260` | MediaTek MT6260A (Fernvale) | `0x6260` | MAUI 11B feature phones & smartwatches |
| `-machine mt6250` | MediaTek MT6250 / MT6252 | `0x6250` | Compact 2G feature phones |
| `-machine mt6225` | MediaTek MT6225 | `0x6225` | Classic GSM/GPRS MAUI 08A/09A handsets |

## Why `libqemu-system-arm.so` lives in `jniLibs/`
On Android 10+ and API 37 (`targetSdk = 37`), SELinux blocks `execve()` on files stored under `filesDir` (`app_data_file`). By naming the PIE-compiled `qemu-system-arm` binary `libqemu-system-arm.so` inside `app/src/main/jniLibs/<abi>/` and enabling `useLegacyPackaging = true`, Android extracts it into `applicationInfo.nativeLibraryDir` with SELinux execute permissions.

## Building on Windows (via WSL2 Ubuntu)
1. Install WSL2 Ubuntu, `ninja-build`, `meson`, `python3`, `pkg-config`, and Android NDK r26+.
2. Prepare an Android cross-sysroot containing `glib-2.0`, `pixman-1`, and `zlib` (for example from Termux NDK packages) and export `PKG_CONFIG_LIBDIR`.
3. Run:
   ```bash
   export ANDROID_NDK_HOME=/path/to/android-ndk
   cd native-qemu/scripts
   chmod +x build-qemu-android.sh
   ./build-qemu-android.sh arm64-v8a
   ```
4. Sync & run the Android app in Android Studio. The **Settings & Engine** screen will automatically switch to **QEMU ARMv5 Engine Ready**.

## Debugging Real Firmware with Ghidra / IDA Pro
1. Open a VM's **Developer Workbench → Snapshots & GDB** tab.
2. Enable **TCP GDB Server (port 1234)** and **Halt CPU at Reset Vector (`-S`)**.
3. Reboot the VM and forward the port over ADB:
   ```bash
   adb forward tcp:1234 tcp:1234
   arm-none-eabi-gdb -ex "target remote :1234"
   ```
