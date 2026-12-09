#!/usr/bin/env python3
"""Reproduce ksud_patched from the official KernelSU v3.3.1 manager APK.

Why: ksud 3.3.1 rewrites /proc/sys/kernel/kptr_restrict while it initialises
its Kptr state and aborts when that write fails.  This project restores
kptr_restrict itself at the end of the root script and does not want ksud
touching the global sysctl, so the path literal is retargeted to a harmless
regular file that scripts/root99491.sh pre-creates.

What: exactly one 30-byte string literal inside lib/arm64-v8a/libksud.so,

    /proc/sys/kernel/kptr_restrict  ->  /data/local/tmp/kptr_restrict_

No code is modified.  Both the input and the output are pinned by SHA-256,
so a different KernelSU build is rejected instead of being patched blindly.

usage: python -I patch_ksud.py <KernelSU_v3.3.1_...apk> <output ksud_patched>
"""
import hashlib
import sys
import zipfile

APK_SHA256 = "b4a059ace71de2fa65cc7f12b1c58d55fc23ab25e057ee4230ce779742abe450"
MEMBER = "lib/arm64-v8a/libksud.so"
KSUD_SHA256 = "4f7d5fd65631915ea579ff406bd9cbe58217f2c91dac6527f5b2f28ad4508171"
PATCHED_SHA256 = "b96bc1c0e73dec9ca82bfd9d010ad22639c092b35d4aea50e3c78983b897f1c8"

OLD = b"/proc/sys/kernel/kptr_restrict"
NEW = b"/data/local/tmp/kptr_restrict_"


def die(msg):
    print("patch_ksud: " + msg, file=sys.stderr)
    sys.exit(1)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def main():
    if len(sys.argv) != 3:
        die(__doc__.strip())
    apk_path, out_path = sys.argv[1], sys.argv[2]

    with open(apk_path, "rb") as f:
        apk = f.read()
    if sha256(apk) != APK_SHA256:
        die("%s is not the official KernelSU v3.3.1 (32680) manager APK\n"
            "  expected %s\n  got      %s" % (apk_path, APK_SHA256, sha256(apk)))

    with zipfile.ZipFile(sys.argv[1]) as z:
        ksud = z.read(MEMBER)
    if sha256(ksud) != KSUD_SHA256:
        die("unexpected %s in the APK" % MEMBER)

    if len(OLD) != len(NEW):
        die("internal error: replacement must keep the length")
    if ksud.count(OLD) != 1:
        die("expected exactly one occurrence of the path literal, found %d"
            % ksud.count(OLD))

    patched = ksud.replace(OLD, NEW)
    if sha256(patched) != PATCHED_SHA256:
        die("patched output does not match the pinned hash")

    with open(out_path, "wb") as f:
        f.write(patched)
    print("patch_ksud: wrote %s (%d bytes, sha256 %s)"
          % (out_path, len(patched), PATCHED_SHA256))


if __name__ == "__main__":
    main()
