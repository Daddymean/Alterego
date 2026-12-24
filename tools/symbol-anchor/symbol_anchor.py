#!/usr/bin/env python3
"""Symbol-anchored evidence & refactor-staleness ledger (ClickHouse/loom pattern).

Standard-library Python 3 only. Extracts deterministic declaration blocks for
Kotlin (fun/class/object/interface) and C11 (functions/typedefs) and computes
SHA-256 digests so architectural notes and verification claims flag STALE as
soon as the anchored symbol body changes — without false positives from edits
elsewhere in the same file.
"""

from __future__ import annotations

import hashlib
import json
import re
import sys
from pathlib import Path


def _extract_brace_block(text: str, start_idx: int) -> str:
    """Extract from start_idx through the matching closing brace (or end of line if expression-body)."""
    i = start_idx
    n = len(text)
    depth = 0
    in_line_comment = False
    in_block_comment = False
    in_str = False
    in_chr = False
    saw_brace = False

    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""

        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
                if not saw_brace and "=" in text[start_idx:i]:
                    return text[start_idx:i].strip()
            i += 1
            continue
        if in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 2
                continue
            i += 1
            continue
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                in_str = False
            i += 1
            continue
        if in_chr:
            if ch == "\\":
                i += 2
                continue
            if ch == "'":
                in_chr = False
            i += 1
            continue

        if ch == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_block_comment = True
            i += 2
            continue
        if ch == '"':
            in_str = True
            i += 1
            continue
        if ch == "'":
            in_chr = True
            i += 1
            continue

        if ch == "{":
            depth += 1
            saw_brace = True
        elif ch == "}" and saw_brace:
            depth -= 1
            if depth == 0:
                return text[start_idx : i + 1].strip()
        elif not saw_brace and ch == ";":
            return text[start_idx : i + 1].strip()
        elif not saw_brace and ch == "\n":
            # Stop single-expression Kotlin functions (`fun foo() = expr`) once balanced line ends.
            snippet = text[start_idx:i]
            if re.search(r"\)\s*(?::[^=]+)?=\s*\S", snippet):
                # Peek ahead: if next non-empty line is indented continuation, keep scanning; else stop.
                j = i + 1
                while j < n and text[j] in " \t":
                    j += 1
                if j >= n or text[j] == "\n":
                    return snippet.strip()
        i += 1
    return text[start_idx:].strip()


def extract_symbol(source: str, symbol: str, kind: str) -> str:
    """Locate the declaration block for `symbol` in Kotlin or C11 source."""
    esc = re.escape(symbol)
    if kind in ("fun", "class", "object", "interface"):
        kw_pattern = {
            "fun": rf"\bfun\s+(?:<[^>]+>\s+)?(?:[\w.]+\.)?{esc}\s*\(",
            "class": rf"\bclass\s+{esc}\b",
            "object": rf"\bobject\s+{esc}\b",
            "interface": rf"\binterface\s+{esc}\b",
        }[kind]
        match = re.search(kw_pattern, source)
        if not match:
            raise KeyError(f"Kotlin {kind} '{symbol}' not found")
        line_start = source.rfind("\n", 0, match.start()) + 1
        return _extract_brace_block(source, line_start)
    if kind == "c_fn":
        pattern = rf"(?m)^(?:static\s+|inline\s+|extern\s+|const\s+)*[A-Za-z_][\w\s\*]*\b{esc}\s*\([^;]*?\)\s*\{{"
        match = re.search(pattern, source)
        if not match:
            # Fallback allowing multi-line signatures without inline comment interference
            pattern2 = rf"\b{esc}\s*\([^;]*?\)\s*\{{"
            match = re.search(pattern2, source, flags=re.DOTALL)
        if not match:
            raise KeyError(f"C11 function '{symbol}' not found")
        return _extract_brace_block(source, match.start())
    if kind == "c_typedef":
        pattern = rf"\btypedef\b[\s\S]*?\b{esc}\s*;"
        match = re.search(pattern, source)
        if not match:
            raise KeyError(f"C11 typedef '{symbol}' not found")
        return match.group(0).strip()
    raise ValueError(f"Unsupported anchor kind '{kind}'")


def normalize_and_hash(block: str) -> str:
    normalized = "\n".join(line.rstrip() for line in block.replace("\r\n", "\n").splitlines()).strip()
    return hashlib.sha256(normalized.encode("utf-8")).hexdigest()


def hash_file_symbol(path: Path, symbol: str, kind: str) -> str:
    source = path.read_text(encoding="utf-8")
    block = extract_symbol(source, symbol, kind)
    return normalize_and_hash(block)


def _resolve_target(ledger_path: Path, file_ref: str) -> Path:
    p = Path(file_ref)
    if p.is_absolute():
        return p
    # Prefer repo-root relative path (ledger lives under docs/), fallback to ledger dir.
    repo_candidate = ledger_path.resolve().parent.parent / p
    if repo_candidate.exists():
        return repo_candidate
    return ledger_path.resolve().parent / p


def cmd_stamp(ledger_path: Path) -> int:
    data = json.loads(ledger_path.read_text(encoding="utf-8"))
    for entry in data["anchors"]:
        target = _resolve_target(ledger_path, entry["file"])
        entry["sha256"] = hash_file_symbol(target, entry["symbol"], entry["kind"])
    ledger_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    print(f"STAMPED {len(data['anchors'])} anchors in {ledger_path}")
    return 0


def cmd_verify(ledger_path: Path) -> int:
    data = json.loads(ledger_path.read_text(encoding="utf-8"))
    stale = 0
    for entry in data["anchors"]:
        target = _resolve_target(ledger_path, entry["file"])
        try:
            actual = hash_file_symbol(target, entry["symbol"], entry["kind"])
        except (FileNotFoundError, KeyError) as exc:
            print(f"STALE {entry['id']} ({entry['file']}::{entry['symbol']}): {exc}")
            stale += 1
            continue
        if actual == entry.get("sha256", ""):
            print(f"FRESH {entry['id']} {actual[:12]}")
        else:
            print(
                f"STALE {entry['id']} ({entry['file']}::{entry['symbol']}): "
                f"expected={entry.get('sha256', '')[:12]} actual={actual[:12]}"
            )
            stale += 1
    if stale:
        print(f"RESULT: {stale} STALE of {len(data['anchors'])} anchors")
        return 1
    print(f"RESULT: 0 STALE of {len(data['anchors'])} anchors")
    return 0


def main(argv: list[str]) -> int:
    if len(argv) == 4 and argv[1] == "hash":
        print(hash_file_symbol(Path(argv[2]), argv[3], "fun"))
        return 0
    if len(argv) == 5 and argv[1] == "hash":
        print(hash_file_symbol(Path(argv[2]), argv[3], argv[4]))
        return 0
    if len(argv) == 3 and argv[1] == "stamp":
        return cmd_stamp(Path(argv[2]))
    if len(argv) == 3 and argv[1] == "verify":
        return cmd_verify(Path(argv[2]))
    print("Usage: symbol_anchor.py <hash FILE SYMBOL [KIND] | stamp LEDGER | verify LEDGER>", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
