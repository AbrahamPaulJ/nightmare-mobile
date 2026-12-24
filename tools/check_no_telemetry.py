#!/usr/bin/env python3
"""No component of ONNX Runtime in an APK's manifest: its package starts a sender of usage data with the app (Onnx.kt).

Usage: python -I tools/check_no_telemetry.py <apk>   (needs the SDK's build-tools aapt2)
Exit 0 = none, 1 = found, 2 = could not be read.
"""
import os
import re
import subprocess
import sys


def aapt2() -> str:
    sdk = os.environ.get("ANDROID_HOME") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
    tools = os.path.join(sdk, "build-tools")
    for v in sorted(os.listdir(tools), key=lambda n: [int(x) for x in re.findall(r"\d+", n)], reverse=True):
        for name in ("aapt2.exe", "aapt2"):
            p = os.path.join(tools, v, name)
            if os.path.exists(p):
                return p
    raise SystemExit(2)


def main() -> int:
    r = subprocess.run([aapt2(), "dump", "xmltree", "--file", "AndroidManifest.xml", sys.argv[1]], capture_output=True, text=True, encoding="utf-8", errors="replace")
    names = re.findall(r'(?:name|authorities)\([^)]*\)="([^"]*)"', r.stdout)
    # A manifest that was not read must not pass as a clean one.
    if r.returncode != 0 or not any(n.startswith("com.abrah.nightmare") or n.startswith(".") for n in names):
        print("the manifest could not be read:", r.stderr.strip()[:300])
        return 2
    bad = sorted({n for n in names if re.search(r"onnxruntime|telemetry", n, re.I)})
    print("found: " + ", ".join(bad) if bad else f"no telemetry component among {len(names)} names")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
