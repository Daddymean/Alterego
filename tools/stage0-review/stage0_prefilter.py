#!/usr/bin/env python3
"""Deterministic Stage-0 pre-filter gate (clean-room alibaba/open-code-review pattern).

Standard-library Python 3 only. Checks least-privilege AndroidManifest permissions,
ESP32-S3 dependency purity (zero esp-sr / zero Lua VM), copyleft SPDX contamination,
zero-WAN endpoint literals in Grim/firmware production code, and ClickHouse/loom-style
symbol-anchored evidence freshness.
"""

from __future__ import annotations

import argparse
import ipaddress
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import urlsplit

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

APPROVED_PERMISSIONS: dict[str, dict[str, str]] = {
    "android.permission.INTERNET": {},
    "android.permission.READ_CALENDAR": {},
    "android.permission.SYSTEM_ALERT_WINDOW": {},
    "android.permission.RECORD_AUDIO": {},
    "android.permission.FOREGROUND_SERVICE": {},
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK": {},
    "android.permission.POST_NOTIFICATIONS": {},
    "android.permission.BLUETOOTH_SCAN": {"usesPermissionFlags": "neverForLocation"},
    "android.permission.BLUETOOTH_CONNECT": {},
    "android.permission.BLUETOOTH": {"maxSdkVersion": "30"},
    "android.permission.BLUETOOTH_ADMIN": {"maxSdkVersion": "30"},
}

COPYLEFT_PATTERN = re.compile(
    r"(?:SPDX-License-Identifier\s*:\s*[^\n]*\b(?:GPL|AGPL|LGPL|PolyForm)\b|"
    r"\b(?:AGPL-3\.0|GPL-2\.0|GPL-3\.0|LGPL-2\.[01]|LGPL-3\.0|"
    r"PolyForm-Noncommercial|PolyForm-Small-Business|PolyForm-Strict|PolyForm-Shield)\b)",
    re.IGNORECASE,
)

FORBIDDEN_FW_INCLUDES = re.compile(r"#\s*include\s*[<\"](?:lua\.h|lauxlib\.h|esp_sr|esp_afe)", re.IGNORECASE)
FORBIDDEN_FW_DEPS = re.compile(r"\b(?:esp[-_]sr|lua|luajit|micropython)\b", re.IGNORECASE)
URL_PATTERN = re.compile(r"https?://[A-Za-z0-9.\[\]:_-]+(?:/[^\s\"'`<>)]*)?")
STRING_OR_COMMENT_RE = re.compile(
    r'("(?:\\.|[^"\\])*")|(\'(?:\\.|[^\'\\])*\')|(/\*[\s\S]*?\*/)|(//[^\n]*)'
)
OPT_IN_ESP_SR_GUARD_RE = re.compile(
    r"#if\s+defined\(\s*CONFIG_COMPANION_WAKE_WORD_ESP_SR\s*\)[\s\S]*?#(?:else|endif)",
)
TAILSCALE_NET = ipaddress.ip_network("100.64.0.0/10")


def _strip_c_style_comments(text: str) -> str:
    def _repl(match: re.Match[str]) -> str:
        # Keep string and char literals verbatim so "https://..." is never truncated at "//".
        if match.group(1) is not None or match.group(2) is not None:
            return match.group(0)
        return ""

    return STRING_OR_COMMENT_RE.sub(_repl, text)


def _is_allowed_private_url(raw_url: str) -> bool:
    try:
        parsed = urlsplit(raw_url)
    except ValueError:
        return False
    host = (parsed.hostname or "").strip().lower()
    if not host:
        return False
    # Allow RFC1918/Tailscale documentation placeholders inside user usage hints.
    if host in ("192.168.x.x", "100.64.x.x", "10.0.0.x"):
        return True
    try:
        ip = ipaddress.ip_address(host)
    except ValueError:
        return False
    if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    if isinstance(ip, ipaddress.IPv4Address):
        return (
            ip.is_loopback
            or ip in ipaddress.ip_network("10.0.0.0/8")
            or ip in ipaddress.ip_network("172.16.0.0/12")
            or ip in ipaddress.ip_network("192.168.0.0/16")
            or ip in TAILSCALE_NET
        )
    return ip.is_loopback or ip.is_private or ip.is_link_local


def check_manifest(root: Path) -> list[str]:
    violations: list[str] = []
    manifest_path = root / "app/src/main/AndroidManifest.xml"
    if not manifest_path.is_file():
        return [f"missing manifest: {manifest_path}"]
    tree = ET.parse(manifest_path)
    manifest = tree.getroot()
    app = manifest.find("application")
    if app is None or app.attrib.get(f"{ANDROID_NS}allowBackup") != "false":
        violations.append("AndroidManifest.xml must keep android:allowBackup=\"false\"")
    seen: dict[str, dict[str, str]] = {}
    for perm in manifest.findall("uses-permission"):
        name = perm.attrib.get(f"{ANDROID_NS}name", "")
        if not name:
            violations.append("AndroidManifest.xml has <uses-permission> missing android:name")
            continue
        if name not in APPROVED_PERMISSIONS:
            violations.append(f"Unapproved permission in AndroidManifest.xml: {name}")
            continue
        attrs = {
            k: perm.attrib.get(f"{ANDROID_NS}{k}", "")
            for k in APPROVED_PERMISSIONS[name]
        }
        seen[name] = attrs
        if attrs != APPROVED_PERMISSIONS[name]:
            violations.append(
                f"Permission attributes drifted for {name}: expected {APPROVED_PERMISSIONS[name]}, got {attrs}"
            )
    return violations


def check_esp_idf_purity(root: Path) -> list[str]:
    violations: list[str] = []
    comp_yml = root / "firmware/watch-esp32s3/main/idf_component.yml"
    if comp_yml.is_file():
        content = comp_yml.read_text(encoding="utf-8")
        for line_no, line in enumerate(content.splitlines(), 1):
            stripped = line.split("#", 1)[0]
            if FORBIDDEN_FW_DEPS.search(stripped):
                violations.append(f"Forbidden ESP32-S3 dependency at idf_component.yml:{line_no}: {line.strip()}")
    sdkconfig = root / "firmware/watch-esp32s3/sdkconfig.defaults"
    if sdkconfig.is_file():
        for line_no, line in enumerate(sdkconfig.read_text(encoding="utf-8").splitlines(), 1):
            stripped = line.split("#", 1)[0].strip()
            if stripped == "CONFIG_COMPANION_WAKE_WORD_ESP_SR=y":
                violations.append(f"Forbidden default esp-sr enable at sdkconfig.defaults:{line_no}")
    fw_dir = root / "firmware/watch-esp32s3"
    if fw_dir.is_dir():
        for path in sorted(fw_dir.rglob("*")):
            if path.suffix not in (".c", ".h") or not path.is_file():
                continue
            text = path.read_text(encoding="utf-8", errors="replace")
            # Pre-existing wake_word_engine.c keeps optional esp-sr headers disabled behind CONFIG_COMPANION_WAKE_WORD_ESP_SR.
            active_text = OPT_IN_ESP_SR_GUARD_RE.sub("", text)
            if FORBIDDEN_FW_INCLUDES.search(active_text):
                violations.append(f"Forbidden Lua/esp-sr header include in {path.relative_to(root)}")
    return violations


def check_copyleft_spdx(root: Path) -> list[str]:
    violations: list[str] = []
    scan_exts = {".kt", ".java", ".c", ".h", ".py", ".js", ".html", ".yml", ".yaml", ".kts"}
    excluded_prefix = Path("tools/stage0-review")
    for top in ("app/src", "firmware", "tools"):
        base = root / top
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if not path.is_file() or path.suffix not in scan_exts:
                continue
            rel = path.relative_to(root)
            if rel.parts[: len(excluded_prefix.parts)] == excluded_prefix.parts:
                continue
            if "__pycache__" in rel.parts or "dist" in rel.parts:
                continue
            text = path.read_text(encoding="utf-8", errors="replace")
            m = COPYLEFT_PATTERN.search(text)
            if m:
                violations.append(f"Copyleft license marker in {rel}: {m.group(0)}")
    return violations


def check_zero_wan_endpoints(root: Path) -> list[str]:
    violations: list[str] = []
    targets = (
        root / "app/src/main/java/com/example/data/grim",
        root / "firmware/watch-esp32s3",
    )
    for base in targets:
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if not path.is_file() or path.suffix not in (".kt", ".java", ".c", ".h"):
                continue
            stripped = _strip_c_style_comments(path.read_text(encoding="utf-8", errors="replace"))
            for match in URL_PATTERN.finditer(stripped):
                url = match.group(0)
                if not _is_allowed_private_url(url):
                    violations.append(f"Non-private URL literal in {path.relative_to(root)}: {url}")
    return violations


def check_symbol_anchors(root: Path) -> list[str]:
    script = root / "tools/symbol-anchor/symbol_anchor.py"
    ledger = root / "docs/evidence_ledger.json"
    if not script.is_file() or not ledger.is_file():
        return []
    proc = subprocess.run(
        [sys.executable, str(script), "verify", str(ledger)],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        detail = (proc.stdout + proc.stderr).strip().splitlines()
        summary = detail[-1] if detail else f"exit={proc.returncode}"
        return [f"Symbol anchor verification failed: {summary}"]
    return []


def check_onebox_cap(root: Path) -> list[str]:
    onebox_file = root / "app/src/main/java/com/example/data/grim/GrimOneBoxTools.kt"
    if not onebox_file.is_file():
        return []
    text = onebox_file.read_text(encoding="utf-8", errors="replace")
    m = re.search(r"const\s+val\s+ONEBOX_TOOL_CAP\s*:\s*Int\s*=\s*(\d+)", text)
    if not m or int(m.group(1)) != 3:
        return ["GrimOneBoxTools.kt must enforce ONEBOX_TOOL_CAP: Int = 3"]
    return []


def check_distilled_lessons_anchors(root: Path) -> list[str]:
    lessons_file = root / "docs/DISTILLED_LESSONS.md"
    ledger_file = root / "docs/evidence_ledger.json"
    if not lessons_file.is_file() or not ledger_file.is_file():
        return []
    import json

    known = {entry["id"] for entry in json.loads(ledger_file.read_text(encoding="utf-8")).get("anchors", [])}
    refs = re.findall(r"\[anchor:\s*([A-Za-z0-9_-]+)\]", lessons_file.read_text(encoding="utf-8"))
    missing = [ref for ref in refs if ref not in known]
    if missing:
        return [f"DISTILLED_LESSONS.md references unknown anchor(s): {', '.join(sorted(set(missing)))}"]
    return []


def run_all_checks(root: Path) -> list[str]:
    violations: list[str] = []
    violations.extend(check_manifest(root))
    violations.extend(check_esp_idf_purity(root))
    violations.extend(check_copyleft_spdx(root))
    violations.extend(check_zero_wan_endpoints(root))
    violations.extend(check_symbol_anchors(root))
    violations.extend(check_onebox_cap(root))
    violations.extend(check_distilled_lessons_anchors(root))
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Stage-0 deterministic repository pre-filter.")
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parent.parent.parent,
        help="Repository root directory.",
    )
    args = parser.parse_args(argv)
    violations = run_all_checks(args.root.resolve())
    if violations:
        for v in violations:
            print(f"FAIL: {v}")
        print(f"RESULT: FAIL ({len(violations)} violation(s))")
        return 1
    print("RESULT: PASS (0 violations; manifest, firmware purity, SPDX, zero-WAN, symbol anchors OK)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
