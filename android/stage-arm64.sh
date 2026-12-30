#!/bin/sh
# The SDK worktree is read only. Inputs are copied to a fresh staging directory.
set -eu
: "${HARW_SDK:?Directory holding deps and harw-app-adapter from the verified SDK build}"
: "${HARW_INPUTS:?Fresh absolute output directory}"
case "$HARW_INPUTS" in /*) ;; *) echo "Use an absolute path" >&2; exit 2;; esac
mkdir "$HARW_INPUTS"
mkdir -p "$HARW_INPUTS/java" "$HARW_INPUTS/jni/arm64-v8a" "$HARW_INPUTS/assets/licenses"
bundle="$HARW_SDK/android-preview-2990f91f/arm64-local-preview-16k.zip"
[ "$(sha256sum "$bundle" | cut -d' ' -f1)" = cc066a2e12df913866846f7c18426ce4d3cfc1aea20cc7760e940f8c1cafce61 ] || exit 3
unzip -p "$bundle" src/main/kotlin/uniffi/harw_app_adapter/harw_app_adapter_ffi.kt > "$HARW_INPUTS/java/harw_app_adapter_ffi.kt"
unzip -p "$bundle" src/main/jniLibs/arm64-v8a/libharw_app_adapter_ffi.so > "$HARW_INPUTS/jni/arm64-v8a/libharw_app_adapter_ffi.so"
cp "$HARW_SDK/deps/jna-5.17.0.aar" "$HARW_INPUTS/"
cp "$HARW_SDK/sdk-kotlin.jar" "$HARW_INPUTS/"
cd "$HARW_INPUTS"
sha256sum -c <<'PINS'
e8055a2de282a8d7fc22faca3fdd83e5c476673a9c6af2815df6fe22b22f93a2  sdk-kotlin.jar
4dbeffffa665d97ad5aa7eee297531d3c841a86716ab7f774fd6956422b3cf38  jna-5.17.0.aar
9e2c0a3a765c823fc9dd989556ff5b26abd4fcb777282b9f251f9a762e3d6e77  jni/arm64-v8a/libharw_app_adapter_ffi.so
1d1483cdbe39d2fc0fcb381e416d0da8888f38ce4b735031aa34040cb5a162e1  java/harw_app_adapter_ffi.kt
PINS
unzip -p jna-5.17.0.aar classes.jar > classes.jar
unzip -p classes.jar META-INF/LICENSE > assets/licenses/JNA-5.17.0.txt
cp /usr/share/common-licenses/Apache-2.0 assets/licenses/Apache-2.0.txt
