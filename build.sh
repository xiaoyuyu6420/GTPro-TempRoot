#!/usr/bin/env bash
# GTPro-TempRoot one-shot build:
#   exploit binary -> pinned third-party artifacts -> ksud patch -> APK -> sign
#
# Requirements: Android SDK (build-tools + platform), NDK r27, JDK (javac,
# keytool), Python 3, curl or aria2c.
#
# Environment (all optional):
#   ANDROID_HOME / ANDROID_SDK_ROOT     SDK location (auto-detected if unset)
#   ANDROID_NDK_HOME                    NDK location (default <SDK>/ndk/27.0.12077973)
#   GTP_BUILD_TOOLS  (34.0.0)           build-tools version
#   GTP_PLATFORM     (android-35)       platform that provides android.jar
#   GTP_KEYSTORE                        signing keystore; default signing/release.jks,
#                                       generated on first use. Never commit it.
#   GTP_STORE_PASS / GTP_KEY_PASS       keystore passwords (default: android)
#   GTP_KEY_ALIAS    (gtpro)
#   GTP_DEPS_DIR     (deps/)            download cache; pre-seed it to build offline
#   GTP_GITHUB_MIRROR / GTP_MAVEN_MIRROR  optional URL prefixes; hashes are still verified
#   GTP_ALLOW_UNVERIFIED_BUILD=1        keep an exploit build that is not byte-identical
#                                       to the verified binary (not recommended)
set -euo pipefail

case "$(uname -s)" in
    Linux*)  OS="linux" ;;
    Darwin*) OS="darwin" ;;
    *)       OS="windows" ;;
esac
EXE=""; SEP=":"
[ "$OS" = "windows" ] && { EXE=".exe"; SEP=";"; }

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"
# Native tools (javac, aapt2, keytool) need Windows-style paths, including
# inside ';'-separated classpath lists, which MSYS does not convert for us.
if [ "$OS" = "windows" ]; then
    ROOT="$(cygpath -m "$ROOT")"
fi

VERSION_NAME="${GTP_VERSION_NAME:-2.3}"
VERSION_CODE="${GTP_VERSION_CODE:-5}"
NDK_VERSION="27.0.12077973"
BUILD_TOOLS="${GTP_BUILD_TOOLS:-34.0.0}"
PLATFORM="${GTP_PLATFORM:-android-35}"
DEPS="${GTP_DEPS_DIR:-$ROOT/deps}"
WORK="$ROOT/build"
DIST="$ROOT/dist"
MIN_SDK=30
TARGET_SDK=35

# ---- pinned third-party artifacts (verified by SHA-256 before use) ----
KSU_TAG="v3.3.1"
KSU_APK="KernelSU_v3.3.1_32680-release.apk"
KSU_APK_SHA256="b4a059ace71de2fa65cc7f12b1c58d55fc23ab25e057ee4230ce779742abe450"
KSU_LKM="lkm-aarch64-android15-6.6_kernelsu.ko"
KSU_LKM_SHA256="e57ce23de951be6b0dee5030f6724322fed126aa4af71828994437bfb0bb61ad"
KSU_URL="https://github.com/tiann/KernelSU/releases/download/$KSU_TAG"
KSUD_PATCHED_SHA256="b96bc1c0e73dec9ca82bfd9d010ad22639c092b35d4aea50e3c78983b897f1c8"
SHIZUKU_VER="13.1.5"
MAVEN="https://repo1.maven.org/maven2"
SHIZUKU_SHA256_api="4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b"
SHIZUKU_SHA256_aidl="33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963"
SHIZUKU_SHA256_provider="b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3"
SHIZUKU_SHA256_shared="4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635"

sha256_of() { sha256sum "$1" | cut -d' ' -f1; }

fetch() { # fetch <url> <dest> <sha256>
    local url="$1" dest="$2" want="$3" got=""
    [ -f "$dest" ] && got="$(sha256_of "$dest")"
    if [ "$got" = "$want" ]; then echo "[deps] cached    $(basename "$dest")"; return; fi
    echo "[deps] download  $(basename "$dest")"
    mkdir -p "$(dirname "$dest")"
    rm -f "$dest"
    if command -v aria2c >/dev/null 2>&1; then
        aria2c -q -x16 -s16 -d "$(dirname "$dest")" -o "$(basename "$dest")" "$url"
    else
        curl -fsSL --retry 3 -o "$dest" "$url"
    fi
    got="$(sha256_of "$dest")"
    if [ "$got" != "$want" ]; then
        echo "[deps] CHECKSUM MISMATCH: $(basename "$dest")" >&2
        echo "        want $want" >&2
        echo "        got  $got" >&2
        rm -f "$dest"
        exit 1
    fi
}

# ---- tools ----
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
    for c in "$HOME/android-sdk" "$HOME/Android/Sdk" "$LOCALAPPDATA/Android/Sdk"; do
        if [ -d "$c/build-tools" ]; then SDK="$c"; break; fi
    done
fi
[ -n "$SDK" ] || { echo "Android SDK not found; set ANDROID_HOME" >&2; exit 1; }
if [ "$OS" = "windows" ]; then
    SDK="$(cygpath -m "$SDK")"
fi
BT="$SDK/build-tools/$BUILD_TOOLS"
AJAR="$SDK/platforms/$PLATFORM/android.jar"
[ -f "$AJAR" ] || { echo "missing $AJAR (install platform $PLATFORM)" >&2; exit 1; }
for j in d8.jar apksigner.jar; do
    [ -f "$BT/lib/$j" ] || { echo "missing $BT/lib/$j" >&2; exit 1; }
done
AAPT2="$BT/aapt2$EXE"
ZIPALIGN="$BT/zipalign$EXE"
for t in "$AAPT2" "$ZIPALIGN" javac java keytool sha256sum; do
    command -v "$t" >/dev/null 2>&1 || { echo "missing tool: $t" >&2; exit 1; }
done
PY="$(command -v python3 || command -v python || true)"
[ -n "$PY" ] || { echo "python3 is required (ksud patch and zip handling)" >&2; exit 1; }

jar_from_aar() { # jar_from_aar <aar> <output jar>
    "$PY" -I -c 'import sys, zipfile; sys.stdout.buffer.write(zipfile.ZipFile(sys.argv[1]).read("classes.jar"))' \
        "$1" > "$2"
}

# ---- 1. exploit ----
echo "== exploit =="
rm -rf "$WORK" "$DIST"
mkdir -p "$WORK/assets" "$WORK/classes" "$WORK/dex" "$WORK/libs" "$DIST"
exploit/build.sh "$WORK/assets/cve99491"

# ---- 2. KernelSU: official LKM + patched ksud ----
echo "== KernelSU $KSU_TAG =="
fetch "${GTP_GITHUB_MIRROR:-}$KSU_URL/$KSU_LKM" "$DEPS/$KSU_LKM" "$KSU_LKM_SHA256"
cp "$DEPS/$KSU_LKM" "$WORK/assets/ks-6.6.ko"
fetch "${GTP_GITHUB_MIRROR:-}$KSU_URL/$KSU_APK" "$DEPS/$KSU_APK" "$KSU_APK_SHA256"
"$PY" -I scripts/patch_ksud.py "$DEPS/$KSU_APK" "$WORK/assets/ksud_patched"
got="$(sha256_of "$WORK/assets/ksud_patched")"
[ "$got" = "$KSUD_PATCHED_SHA256" ] || { echo "ksud_patched hash mismatch: $got" >&2; exit 1; }

# ---- 3. root script ----
cp scripts/root99491.sh "$WORK/assets/root99491.sh"

# ---- 4. Shizuku libraries ----
echo "== Shizuku API $SHIZUKU_VER =="
for a in api aidl provider shared; do
    eval "want=\$SHIZUKU_SHA256_$a"
    fetch "${GTP_MAVEN_MIRROR:-$MAVEN}/dev/rikka/shizuku/$a/$SHIZUKU_VER/$a-$SHIZUKU_VER.aar" \
        "$DEPS/shizuku/$a.aar" "$want"
    jar_from_aar "$DEPS/shizuku/$a.aar" "$WORK/libs/$a.jar"
done

# ---- 5. resources + manifest ----
echo "== APK =="
"$AAPT2" compile --dir app/res -o "$WORK/res.zip"
"$AAPT2" link -o "$WORK/base.apk" -I "$AJAR" \
    --manifest app/AndroidManifest.xml -A "$WORK/assets" "$WORK/res.zip" \
    --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

# ---- 6. java -> dex ----
LIBCP="$WORK/libs/api.jar$SEP$WORK/libs/aidl.jar$SEP$WORK/libs/provider.jar$SEP$WORK/libs/shared.jar"
javac --release 11 -classpath "$AJAR$SEP$LIBCP" -d "$WORK/classes" \
    app/src/com/gtpro/rootshell/MainActivity.java
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api "$MIN_SDK" \
    --lib "$AJAR" --output "$WORK/dex" \
    "$WORK"/classes/com/gtpro/rootshell/*.class \
    "$WORK"/libs/api.jar "$WORK"/libs/aidl.jar "$WORK"/libs/provider.jar "$WORK"/libs/shared.jar

# ---- 7. package + align + sign ----
"$PY" -I - "$WORK" <<'PY'
import shutil, sys, zipfile
work = sys.argv[1]
shutil.copy(work + "/base.apk", work + "/unaligned.apk")
with zipfile.ZipFile(work + "/unaligned.apk", "a", zipfile.ZIP_DEFLATED) as z:
    z.write(work + "/dex/classes.dex", "classes.dex")
PY
"$ZIPALIGN" -f -p 4 "$WORK/unaligned.apk" "$WORK/aligned.apk"

KS="${GTP_KEYSTORE:-$ROOT/signing/release.jks}"
STORE_PASS="${GTP_STORE_PASS:-android}"
KEY_PASS="${GTP_KEY_PASS:-android}"
ALIAS="${GTP_KEY_ALIAS:-gtpro}"
if [ ! -f "$KS" ]; then
    echo "[sign] generating a local keystore: $KS"
    echo "       it identifies your builds - keep it private and back it up"
    mkdir -p "$(dirname "$KS")"
    keytool -genkeypair -keystore "$KS" -alias "$ALIAS" -keyalg RSA -keysize 2048 \
        -validity 10000 -storepass "$STORE_PASS" -keypass "$KEY_PASS" \
        -dname "CN=GTPro-TempRoot, OU=local, O=local, L=local, ST=local, C=CN" >/dev/null 2>&1
fi
APK="$DIST/GTPro-TempRoot-v$VERSION_NAME.apk"
java -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-pass "pass:$STORE_PASS" \
    --key-pass "pass:$KEY_PASS" --ks-key-alias "$ALIAS" --out "$APK" "$WORK/aligned.apk"
# Capture first, then trim: piping apksigner into `head` can SIGPIPE it under pipefail.
certs="$(java -jar "$BT/lib/apksigner.jar" verify --print-certs "$APK")"
printf '%s\n' "$certs" | sed -n '1,3p'

# ---- 8. adb bundle + checksums ----
CLI="$DIST/GTPro-TempRoot-cli-v$VERSION_NAME.zip"
"$PY" -I - "$WORK/assets" "$CLI" <<'PY'
import os, sys, zipfile
src, out = sys.argv[1], sys.argv[2]
names = ["cve99491", "ksud_patched", "ks-6.6.ko", "root99491.sh"]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for n in names:
        z.write(os.path.join(src, n), n)
PY
"$PY" -I - "$DIST" "$WORK/assets" "$VERSION_NAME" <<'PY'
import hashlib, os, sys
dist, assets, ver = sys.argv[1:4]
items = [("GTPro-TempRoot-v%s.apk" % ver, os.path.join(dist, "GTPro-TempRoot-v%s.apk" % ver)),
         ("GTPro-TempRoot-cli-v%s.zip" % ver, os.path.join(dist, "GTPro-TempRoot-cli-v%s.zip" % ver))]
for n in ["cve99491", "ksud_patched", "ks-6.6.ko", "root99491.sh"]:
    items.append((n, os.path.join(assets, n)))
lines = []
for name, path in items:
    with open(path, "rb") as f:
        lines.append("%s  %s\n" % (hashlib.sha256(f.read()).hexdigest(), name))
with open(os.path.join(dist, "SHA256SUMS"), "w", newline="\n") as f:
    f.writelines(lines)
sys.stdout.write("".join(lines))
PY
echo
echo "built: $APK"
echo "        $CLI"
