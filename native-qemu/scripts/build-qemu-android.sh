#!/usr/bin/env bash
# Cross-compiles qemu-system-arm with the MediaTek MT626x (MAUI OS) machine patchset
# for Android (arm64-v8a or x86_64) and installs libqemu-system-arm.so into app/src/main/jniLibs/.
#
# Run inside WSL2 (Ubuntu 22.04+/24.04+) or Linux with Android NDK r26+ installed:
#   export ANDROID_NDK_HOME=/path/to/android-ndk-r27c
#   ./build-qemu-android.sh arm64-v8a

set -euo pipefail

ABI="${1:-arm64-v8a}"
API_LEVEL=26
QEMU_VERSION="9.2.0"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
WORK_DIR="${SCRIPT_DIR}/../.build-${ABI}"
JNI_OUT="${REPO_ROOT}/app/src/main/jniLibs/${ABI}"

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
    echo "ERROR: Set ANDROID_NDK_HOME to your Android NDK directory (e.g. /opt/android-ndk-r27c)."
    exit 1
fi

case "${ABI}" in
    arm64-v8a)
        TARGET_TRIPLE="aarch64-linux-android"
        MESON_CPU="aarch64"
        MESON_FAMILY="aarch64"
        ;;
    x86_64)
        TARGET_TRIPLE="x86_64-linux-android"
        MESON_CPU="x86_64"
        MESON_FAMILY="x86_64"
        ;;
    *)
        echo "ERROR: Unsupported ABI '${ABI}'. Use arm64-v8a or x86_64."
        exit 1
        ;;
esac

TOOLCHAIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64"
CC="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${API_LEVEL}-clang"
CXX="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${API_LEVEL}-clang++"
AR="${TOOLCHAIN}/bin/llvm-ar"
STRIP="${TOOLCHAIN}/bin/llvm-strip"

mkdir -p "${WORK_DIR}" "${JNI_OUT}"
cd "${WORK_DIR}"

echo "==> [1/4] Fetching QEMU ${QEMU_VERSION} source..."
if [[ ! -d "qemu-${QEMU_VERSION}" ]]; then
    curl -fLO "https://download.qemu.org/qemu-${QEMU_VERSION}.tar.xz"
    tar -xf "qemu-${QEMU_VERSION}.tar.xz"
fi

QEMU_SRC="${WORK_DIR}/qemu-${QEMU_VERSION}"

echo "==> [2/4] Installing MediaTek MT626x MAUI machine into hw/arm/..."
cp "${REPO_ROOT}/native-qemu/hw/arm/mt626x.c" "${QEMU_SRC}/hw/arm/mt626x.c"
if ! grep -q "mt626x.c" "${QEMU_SRC}/hw/arm/meson.build"; then
    echo "arm_ss.add(files('mt626x.c'))" >> "${QEMU_SRC}/hw/arm/meson.build"
fi

echo "==> [3/4] Configuring QEMU arm-softmmu for Android ${ABI} (API ${API_LEVEL})..."
# Note: Requires cross-compiled pkg-config sysroot for glib-2.0, pixman-1, and zlib
# (e.g. via Termux Android NDK sysroot or vcpkg android-arm64).
# Set PKG_CONFIG_SYSROOT_DIR and PKG_CONFIG_LIBDIR if your cross-sysroot is in a custom path.
BUILD_DIR="${WORK_DIR}/build-qemu"
rm -rf "${BUILD_DIR}"
mkdir -p "${BUILD_DIR}"
cd "${BUILD_DIR}"

"${QEMU_SRC}/configure" \
    --cross-prefix="${TARGET_TRIPLE}-" \
    --cc="${CC}" \
    --cxx="${CXX}" \
    --ar="${AR}" \
    --host-cc="gcc" \
    --target-list="arm-softmmu" \
    --enable-tcg \
    --enable-vnc \
    --disable-kvm \
    --disable-gtk \
    --disable-sdl \
    --disable-curses \
    --disable-docs \
    --disable-guest-agent \
    --disable-tools \
    --disable-werror \
    --extra-cflags="-fPIE -O2" \
    --extra-ldflags="-pie"

echo "==> [4/4] Building and packaging libqemu-system-arm.so..."
ninja -j"$(nproc)" qemu-system-arm

cp "${BUILD_DIR}/qemu-system-arm" "${JNI_OUT}/libqemu-system-arm.so"
"${STRIP}" "${JNI_OUT}/libqemu-system-arm.so"

echo ""
echo "SUCCESS! Bundled executable written to:"
echo "  ${JNI_OUT}/libqemu-system-arm.so"
echo "Rebuild the APK in Android Studio to package the native QEMU engine."
