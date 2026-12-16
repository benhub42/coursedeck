#!/usr/bin/env python3
"""
Builds a standalone, signed Android APK (CourseDeck.apk) using standard Android
SDK build tools (aapt2, javac, d8, zipalign, keytool, apksigner) without Gradle.

Automatically bundles the shared frontend from ../web/static/ so the web and
Android UIs always stay in sync.

Release signing (recommended for GitHub Releases & Telegram):
  Set environment variables or pass CLI flags:
    CD_KEYSTORE_PATH=/path/to/release.jks
    CD_KEY_ALIAS=coursedeck
    CD_STORE_PASS=...
    CD_KEY_PASS=...

  If no keystore is provided, an untracked local debug keystore is generated
  inside the temporary build directory so contributors can build out of the box.
"""

from __future__ import annotations

import argparse
import glob
import hashlib
import os
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path

ANDROID_DIR = Path(__file__).resolve().parent
REPO_DIR = ANDROID_DIR.parent
WEB_STATIC_DIR = REPO_DIR / "web" / "static"

FALLBACK_ANDROID_JARS = [
    "/opt/android-sdk/platforms/android-35/android.jar",
    "/opt/android-sdk/platforms/android-36/android.jar",
    "/opt/android-sdk/platforms/android-34/android.jar",
    "/usr/lib/android-sdk/platforms/android-35/android.jar",
    "/data/data/com.termux/files/usr/var/lib/proot-distro/containers/ubuntu/rootfs/opt/android-sdk/platforms/android-35/android.jar",
    "/data/data/com.termux/files/usr/var/lib/proot-distro/containers/ubuntu/rootfs/opt/android-sdk/platforms/android-36/android.jar",
]


def find_android_jar(explicit: str | None = None) -> str:
    if explicit and os.path.isfile(explicit):
        return explicit
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        env_home = os.environ.get(env_key)
        if env_home:
            found = sorted(glob.glob(f"{env_home}/platforms/android-*/android.jar"), reverse=True)
            if found:
                return found[0]
    for cand in FALLBACK_ANDROID_JARS:
        if os.path.isfile(cand):
            return cand
    raise FileNotFoundError(
        "Could not locate android.jar. Set ANDROID_HOME / ANDROID_SDK_ROOT or pass --android-jar."
    )


def run(cmd: list[str], step: str, redact: set[str] | None = None) -> None:
    print(f"\n==> {step}")
    display = []
    for arg in cmd:
        if redact and arg in redact:
            display.append("****")
        else:
            display.append(arg)
    print("    " + " ".join(display))
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.stdout.strip():
        print(res.stdout.strip())
    if res.stderr.strip():
        print(res.stderr.strip())
    if res.returncode != 0:
        raise RuntimeError(f"Step failed ({res.returncode}): {step}")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> None:
    parser = argparse.ArgumentParser(description="Build standalone CourseDeck Android APK")
    parser.add_argument("--android-jar", default=None, help="Path to android.jar (API 35+)")
    parser.add_argument(
        "--out",
        default=str(REPO_DIR / "dist" / "CourseDeck.apk"),
        help="Output APK path (default: dist/CourseDeck.apk)",
    )
    parser.add_argument("--keystore", default=os.environ.get("CD_KEYSTORE_PATH"), help="Path to signing keystore")
    parser.add_argument("--alias", default=os.environ.get("CD_KEY_ALIAS", "coursedeck"), help="Keystore key alias")
    parser.add_argument("--store-pass", default=os.environ.get("CD_STORE_PASS"), help="Keystore password")
    parser.add_argument("--key-pass", default=os.environ.get("CD_KEY_PASS"), help="Key password")
    args = parser.parse_args()

    if not WEB_STATIC_DIR.is_dir():
        raise FileNotFoundError(f"Shared web frontend not found at {WEB_STATIC_DIR}")

    android_jar = find_android_jar(args.android_jar)
    print(f"Using android.jar: {android_jar}")

    build_dir = Path(tempfile.gettempdir()) / "coursedeck-apk-build"
    if build_dir.exists():
        shutil.rmtree(build_dir)

    gen_dir = build_dir / "gen"
    classes_dir = build_dir / "classes"
    dex_dir = build_dir / "dex"
    staged_assets = build_dir / "assets"
    for d in (gen_dir, classes_dir, dex_dir, staged_assets):
        d.mkdir(parents=True, exist_ok=True)

    # Sync unified frontend web/static -> staged assets/static
    shutil.copytree(WEB_STATIC_DIR, staged_assets / "static")

    compiled_res = build_dir / "compiled_res.zip"
    unaligned_apk = build_dir / "unaligned.apk"
    aligned_apk = build_dir / "aligned.apk"
    signed_apk = build_dir / "CourseDeck.apk"

    # 1. Compile Android resources
    run(
        ["aapt2", "compile", "--dir", str(ANDROID_DIR / "res"), "-o", str(compiled_res)],
        "Compile resources (aapt2 compile)",
    )

    # 2. Link resources + AndroidManifest + staged assets/
    run(
        [
            "aapt2",
            "link",
            "-I",
            android_jar,
            "--manifest",
            str(ANDROID_DIR / "AndroidManifest.xml"),
            "-A",
            str(staged_assets),
            "--java",
            str(gen_dir),
            "-o",
            str(unaligned_apk),
            str(compiled_res),
            "--auto-add-overlay",
        ],
        "Link APK resources & assets (aapt2 link)",
    )

    # 3. Compile Java sources (Java 8 target for clean D8 desugaring)
    java_files = sorted(str(p) for p in (ANDROID_DIR / "src").rglob("*.java"))
    java_files += sorted(str(p) for p in gen_dir.rglob("*.java"))
    run(
        [
            "javac",
            "-source",
            "8",
            "-target",
            "8",
            "-Xlint:-options",
            "-encoding",
            "UTF-8",
            "-classpath",
            android_jar,
            "-d",
            str(classes_dir),
            *java_files,
        ],
        f"Compile {len(java_files)} Java files (javac -target 8)",
    )

    # 4. Dex compiled classes with d8 (release mode)
    class_files = sorted(str(p) for p in classes_dir.rglob("*.class"))
    run(
        [
            "d8",
            "--release",
            "--min-api",
            "24",
            "--lib",
            android_jar,
            "--output",
            str(dex_dir),
            *class_files,
        ],
        f"Convert {len(class_files)} class files to DEX (d8 --release)",
    )

    # 5. Add classes*.dex into APK (uncompressed, zipaligned in next step)
    print("\n==> Injecting DEX into APK")
    dex_files = sorted(dex_dir.glob("classes*.dex"))
    if not dex_files:
        raise RuntimeError("d8 produced no classes.dex")
    with zipfile.ZipFile(unaligned_apk, "a") as zf:
        for df in dex_files:
            zf.write(df, arcname=df.name, compress_type=zipfile.ZIP_STORED)
            print(f"    Added {df.name} ({df.stat().st_size:,} bytes)")

    # 6. Zipalign
    run(
        ["zipalign", "-f", "-p", "4", str(unaligned_apk), str(aligned_apk)],
        "Align APK (zipalign)",
    )

    # 7. Prepare signing keystore (release keystore from env/args OR ephemeral debug keystore)
    keystore_tmp = build_dir / "signing.jks"
    is_release_key = False
    if args.keystore:
        ks_src = Path(args.keystore).expanduser().resolve()
        if not ks_src.is_file():
            raise FileNotFoundError(f"Keystore not found: {ks_src}")
        if not args.store_pass:
            raise ValueError("Missing keystore password: set CD_STORE_PASS or pass --store-pass")
        shutil.copy2(ks_src, keystore_tmp)
        store_pass = args.store_pass
        key_pass = args.key_pass or store_pass
        alias = args.alias
        is_release_key = True
    else:
        print("\n[Note] No release keystore specified (CD_KEYSTORE_PATH). Generating local debug keystore.")
        store_pass = "coursedeck-debug"
        key_pass = store_pass
        alias = "coursedeck-debug"
        run(
            [
                "keytool",
                "-genkeypair",
                "-v",
                "-keystore",
                str(keystore_tmp),
                "-storetype",
                "PKCS12",
                "-alias",
                alias,
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "10000",
                "-storepass",
                store_pass,
                "-keypass",
                key_pass,
                "-dname",
                "CN=CourseDeck Debug, OU=OpenSource, O=CourseDeck, L=Local, S=Local, C=US",
            ],
            "Generate temporary local debug keystore (keytool)",
        )

    # 8. Sign APK (v1 + v2 + v3 schemes)
    redact_set = {f"pass:{store_pass}", f"pass:{key_pass}"}
    run(
        [
            "apksigner",
            "sign",
            "--ks",
            str(keystore_tmp),
            "--ks-key-alias",
            alias,
            "--ks-pass",
            f"pass:{store_pass}",
            "--key-pass",
            f"pass:{key_pass}",
            "--v1-signing-enabled",
            "true",
            "--v2-signing-enabled",
            "true",
            "--v3-signing-enabled",
            "true",
            "--out",
            str(signed_apk),
            str(aligned_apk),
        ],
        f"Sign APK ({'release' if is_release_key else 'debug'} key, v1+v2+v3)",
        redact=redact_set,
    )

    # 9. Verify signature
    run(
        ["apksigner", "verify", "--verbose", str(signed_apk)],
        "Verify APK signature (apksigner verify)",
    )

    out_path = Path(args.out).expanduser().resolve()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(signed_apk, out_path)

    digest = sha256_file(out_path)
    size_kb = out_path.stat().st_size / 1024.0
    print(f"\nSUCCESS! Built {'release' if is_release_key else 'debug'}-signed APK ({size_kb:.1f} KB):")
    print(f"  APK:    {out_path}")
    print(f"  SHA256: {digest}")


if __name__ == "__main__":
    main()
