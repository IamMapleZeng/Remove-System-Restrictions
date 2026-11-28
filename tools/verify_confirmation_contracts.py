#!/usr/bin/env python3
"""Verify confirmation Hook reflection contracts against actual target APKs.

Usage: python3 tools/verify_confirmation_contracts.py --dexdump /path/to/dexdump \
    /path/to/MIUISecurityCenter.apk /path/to/Settings.apk
"""
import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

PREFIX = "com.miui.permcenter."
CONTRACTS = {
    PREFIX + "install.AdbInputApplyActivity": (
        {"f": "int", "h": "android.os.Handler", "e": "android.widget.Button"},
        {"onCreate": ("android.os.Bundle",), "onClick": ("android.view.View",)}),
    PREFIX + "root.RootApplyActivity": (
        {"f": "int", "h": "android.os.Handler", "c": "android.widget.Button"},
        {"onCreate": ("android.os.Bundle",), "onClick": ("android.view.View",)}),
    PREFIX + "privacymanager.InterceptBaseFragment": (
        {"b": PREFIX + "privacymanager.InterceptBaseFragment$b"},
        {"onInflateView": ("android.view.LayoutInflater", "android.view.ViewGroup", "android.os.Bundle"),
         "e0": ("boolean",), "k0": ("int",)}),
    PREFIX + "privacymanager.InterceptPermissionFragment": (
        {"k": "android.widget.CheckBox"}, {"e0": ("boolean",), "k0": ("int",)}),
    PREFIX + "privacymanager.InterceptMIUIFragment": (
        {}, {"e0": ("boolean",), "k0": ("int",)}),
    PREFIX + "install.AdbInstallActivity": (
        {"m": "android.os.Handler"},
        {"onDialogCreated": ("miuix.appcompat.app.AlertDialog",),
         "onClick": ("android.content.DialogInterface", "int")}),
    PREFIX + "AccessibilityServiceActivity": (
        {"g": "android.content.pm.PackageInfo", "i": "android.content.ComponentName"},
        {"onDialogCreated": ("miuix.appcompat.app.AlertDialog",),
         "onClick": ("android.content.DialogInterface", "int")}),
    "com.android.settings.BootloaderApplyActivity": (
        {"mCurrentStep": "int", "mHandler": "android.os.Handler", "mAcceptButton": "android.widget.Button"},
        {"onCreate": ("android.os.Bundle",), "onClick": ("android.view.View",)}),
    "com.android.settings.privacy.PrivacyRevocationSettings": (
        {"mCountdownTimer": "android.os.CountDownTimer",
         "mRevokeDialog": "miuix.appcompat.app.AlertDialog"},
        {"handleClick": ("com.android.settings.privacy.PrivacyItem",)}),
}
DIGESTS = (
    ("classes3.dex", "262174ba91e0609016bea82e9f68d2ece049ef1a3a107014cbfacc0d104a65ce"),
    ("classes2.dex", "d29c06640ecb84e2ed5c34f686145c53754fdde73c10a2b07bd023ab8eeb20de"),
    ("classes3.dex", "e186227feee882cef11277469d1cffe68e6b18f66eaa57f455b2da455205bed9"),
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dexdump", required=True)
    parser.add_argument("security_center", type=Path)
    parser.add_argument("settings", type=Path)
    args = parser.parse_args()
    classes = {}
    for apk, (entry, expected) in zip(
            (args.security_center, args.settings, args.settings), DIGESTS):
        with zipfile.ZipFile(apk) as archive:
            data = archive.read(entry)
        actual = hashlib.sha256(data).hexdigest()
        if actual != expected:
            raise SystemExit(f"FAIL: {apk.name}/{entry} unsupported fingerprint: {actual}")
        with tempfile.TemporaryDirectory() as folder:
            dex = Path(folder) / entry
            dex.write_bytes(data)
            root = ET.fromstring(subprocess.check_output([args.dexdump, "-l", "xml", str(dex)]))
        for package in root.findall("package"):
            for cls in package.findall("class"):
                classes[package.attrib["name"] + "." + cls.attrib["name"]] = cls
        print(f"PASS: {apk.name}/{entry} fingerprint")
    for name, (fields, methods) in CONTRACTS.items():
        cls = classes[name]
        actual_fields = {f.attrib["name"]: f.attrib["type"] for f in cls.findall("field")}
        actual_methods = {
            (m.attrib["name"], tuple(p.attrib["type"] for p in m.findall("parameter")))
            for m in cls.findall("method")
        }
        for field, kind in fields.items():
            if actual_fields.get(field) != kind:
                raise SystemExit(f"FAIL: {name}.{field} type differs")
        for method, params in methods.items():
            if (method, params) not in actual_methods:
                raise SystemExit(f"FAIL: {name}.{method}{params} missing")
        print(f"PASS: {name}")
    print(f"All {len(CONTRACTS)} class contracts match. Runtime activation still requires LSPosed testing.")


if __name__ == "__main__":
    main()
