#!/usr/bin/env bash
# Makes the Android SDK platform the version catalog asks for available to a CI job.
#
# Every module configures an `androidLibrary { compileSdk = … }` target, so configuring the project
# at all — even for `jvmTest` or a Kotlin/Native link — needs that platform on the machine. The
# runner images ship the SDK, the licences and (usually) the platform; this installs it when they
# do not. AGP downloads whatever is still missing when a licence is accepted, so a failure here is
# a warning, not an error: the Gradle step is the one that decides.
set -uo pipefail

compile_sdk=$(sed -n 's/^android-compileSdk = "\([0-9]*\)"/\1/p' gradle/libs.versions.toml)
if [ -z "${compile_sdk:-}" ]; then
    echo "::warning::android-compileSdk not found in gradle/libs.versions.toml; leaving the SDK alone"
    exit 0
fi

sdkmanager_bin=$(command -v sdkmanager || true)
if [ -z "$sdkmanager_bin" ]; then
    for home in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" /usr/local/lib/android/sdk "$HOME/Library/Android/sdk"; do
        [ -n "$home" ] || continue
        if [ -x "$home/cmdline-tools/latest/bin/sdkmanager" ]; then
            sdkmanager_bin="$home/cmdline-tools/latest/bin/sdkmanager"
            break
        fi
    done
fi

if [ -z "$sdkmanager_bin" ]; then
    echo "::warning::sdkmanager not found; assuming the image already has platforms;android-$compile_sdk"
    exit 0
fi

platform_dir="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}/platforms/android-$compile_sdk"
if [ -d "$platform_dir" ]; then
    echo "platforms;android-$compile_sdk is already installed"
    exit 0
fi

yes | "$sdkmanager_bin" --licenses > /dev/null 2>&1 || true
if "$sdkmanager_bin" --install "platforms;android-$compile_sdk" > /dev/null 2>&1; then
    echo "Installed platforms;android-$compile_sdk"
else
    echo "::warning::platforms;android-$compile_sdk is not in the SDK channel; AGP will fetch it"
fi
