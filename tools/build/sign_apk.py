#!/usr/bin/env python3
"""Locally sign a verified intermediate APK; never publish/install it automatically.

Example:
  python tools/build/sign_apk.py intermediate.apk preview.apk \
    --build-tools C:/Android/Sdk/build-tools/35.0.1 \
    --keystore C:/private/preview.p12 --password-file C:/private/signing-password.txt \
    --alias personal --expected-cert-sha256 <verified-preview-certificate-digest>

The private keystore and password file must remain outside the Git repository.
A successful signature alone never establishes compatibility with an old install.
"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile


def tool_path(build_tools: Path, tool: str) -> Path:
    """Android SDK uses zipalign.exe and apksigner.bat on Windows."""
    if os.name == "nt":
        return build_tools / (tool + (".bat" if tool == "apksigner" else ".exe"))
    return build_tools / tool


def file_hash(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--keystore", type=Path, required=True)
    parser.add_argument("--password-file", type=Path, required=True)
    parser.add_argument("--alias", required=True)
    parser.add_argument(
        "--expected-cert-sha256",
        default="",
        help="SHA-256 fingerprint from an existing trusted preview APK (required for upgrade claims)",
    )
    args = parser.parse_args()

    source = args.input.resolve()
    destination = args.output.resolve()
    if not source.is_file() or not args.keystore.is_file() or not args.password_file.is_file():
        parser.error("Missing input APK, local keystore or local password file")
    if source == destination:
        parser.error("Source and output APK must be different files")
    if destination.exists():
        parser.error("Refusing to overwrite existing output APK")
    if not args.alias:
        parser.error("Signing alias cannot be empty")
    expected = args.expected_cert_sha256.lower().replace(":", "").strip()
    if expected and not re.fullmatch(r"[a-f0-9]{64}", expected):
        parser.error("Invalid expected certificate SHA-256 fingerprint")

    zipalign = tool_path(args.build_tools, "zipalign")
    apksigner = tool_path(args.build_tools, "apksigner")
    if not zipalign.is_file() or not apksigner.is_file():
        parser.error("Missing Android build-tools zipalign/apksigner for this OS")

    with tempfile.TemporaryDirectory(prefix="penguin-sign-") as tempdir:
        aligned = Path(tempdir) / "aligned.apk"
        signed = Path(tempdir) / "signed.apk"
        subprocess.run([str(zipalign), "-P", "16", "-f", "4", str(source), str(aligned)], check=True)
        subprocess.run([
            str(apksigner), "sign", "--ks", str(args.keystore),
            "--ks-key-alias", args.alias, "--ks-pass", "file:" + str(args.password_file),
            "--v1-signing-enabled", "true", "--v2-signing-enabled", "true",
            "--v3-signing-enabled", "true", "--v4-signing-enabled", "false",
            "--out", str(signed), str(aligned),
        ], check=True)
        # Avoid loading the approximately 380 MB APK into a single Python byte array.
        # Copy only the freshly signed bytes, flushing them before releasing the temp workspace.
        output_created = False
        try:
            with signed.open("rb") as incoming, destination.open("xb") as outgoing:
                output_created = True
                shutil.copyfileobj(incoming, outgoing, length=1024 * 1024)
                outgoing.flush()
                os.fsync(outgoing.fileno())
        except BaseException:
            # A full disk, interrupted copy, or fsync failure must not leave a
            # half-written 380 MB file that appears to be a signed APK.  Do
            # not remove a pre-existing destination if exclusive open failed.
            if output_created:
                destination.unlink(missing_ok=True)
            raise

    try:
        receipt = subprocess.check_output(
            [str(apksigner), "verify", "--verbose", "--print-certs", str(destination)],
            text=True,
            stderr=subprocess.STDOUT,
        )
        if "Verified using v2 scheme (APK Signature Scheme v2): true" not in receipt:
            raise RuntimeError("APK signature v2 verification failed")
        subprocess.run([str(zipalign), "-c", "-P", "16", "4", str(destination)], check=True)
        match = re.search(r"certificate SHA-256 digest:\s*([a-fA-F0-9]+)", receipt)
        if not match:
            raise RuntimeError("Certificate SHA-256 was not reported")
        actual = match.group(1).lower()
        if expected and actual != expected:
            raise RuntimeError(f"Signing certificate differs from the expected preview certificate: {actual}")
        print(f"Local signed APK: {destination}")
        print(f"Certificate SHA-256: {actual}")
        print(f"APK SHA-256: {file_hash(destination)}")
        if not expected:
            print("WARNING: signature identity was NOT compared with any earlier APK; in-place update unverified")
    except Exception:
        # Never leave a misleading partially verified APK at the requested output path.
        destination.unlink(missing_ok=True)
        raise


if __name__ == "__main__":
    main()
