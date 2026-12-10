"""Dictionary lookups through the Kotlin :cli (`senrigan-cli lookup`), one JVM per client.

Build the CLI with `./gradlew :cli:installDist` and the database with
`senrigan-cli import prototype/.cache/dicts.db ~/dicts/*.zip` (see prototype/README.md).

Python strings index by code point, Kotlin/Java by UTF-16 unit; this module converts both
ways so callers only ever see code-point offsets.
"""

from __future__ import annotations

import json
import os
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CLI = ROOT / "cli" / "build" / "install" / "senrigan-cli" / "bin" / "senrigan-cli"
DEFAULT_DB = ROOT / "prototype" / ".cache" / "dicts.db"


class LookupUnavailable(RuntimeError):
    pass


def utf16_index(text: str, cp_index: int) -> int:
    return sum(2 if ord(c) > 0xFFFF else 1 for c in text[:cp_index])


def cp_length(text: str, utf16_start: int, utf16_len: int) -> int:
    """Number of code points covering [utf16_len] UTF-16 units from [utf16_start]."""
    pos = count = 0
    for c in text:
        if pos >= utf16_start + utf16_len:
            break
        if pos >= utf16_start:
            count += 1
        pos += 2 if ord(c) > 0xFFFF else 1
    return count


class Lookup:
    """Use as a context manager: `with Lookup() as lk: lk.lookup(text, i)`."""

    def __init__(self, db: Path = DEFAULT_DB, freq: str | None = "auto"):
        if not CLI.exists():
            raise LookupUnavailable(f"{CLI} missing: run ./gradlew :cli:installDist")
        if not Path(db).exists():
            raise LookupUnavailable(f"{db} missing: import dictionaries first (prototype/README.md)")
        args = [str(CLI), "lookup", str(db)] + (["--freq", freq] if freq else [])
        env = dict(os.environ, LANG="C.UTF-8")
        self._proc = subprocess.Popen(
            args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            text=True, encoding="utf-8", env=env, bufsize=1,
        )

    def lookup(self, text: str, index: int, max_groups: int = 5) -> dict:
        """Look up [text] from code-point [index]. Returns the CLI response with `index` and
        `matchLength` converted to code points."""
        req = {"text": text, "index": utf16_index(text, index), "maxGroups": max_groups}
        assert self._proc.stdin and self._proc.stdout
        self._proc.stdin.write(json.dumps(req, ensure_ascii=False) + "\n")
        self._proc.stdin.flush()
        line = self._proc.stdout.readline()
        if not line:
            raise LookupUnavailable(f"senrigan-cli exited with {self._proc.wait()}")
        res = json.loads(line)
        if "error" in res:
            raise ValueError(res["error"])
        res["index"] = index
        res["matchLength"] = cp_length(text, req["index"], res["matchLength"])
        return res

    def close(self) -> None:
        if self._proc.poll() is None:
            assert self._proc.stdin
            self._proc.stdin.close()  # EOF ends the CLI's read loop
            self._proc.wait(timeout=10)

    def __enter__(self) -> "Lookup":
        return self

    def __exit__(self, *exc) -> None:
        self.close()


def first_gloss(group: dict) -> str:
    """A short plain-text definition for captions: first string found in the first glossary."""
    def walk(node) -> str | None:
        if isinstance(node, str):
            return node.strip() or None
        if isinstance(node, list):
            for x in node:
                if (s := walk(x)) is not None:
                    return s
        if isinstance(node, dict):
            # Skip structured-content metadata like part-of-speech tags and examples.
            data = node.get("data") or {}
            if isinstance(data, dict) and data.get("content") in ("part-of-speech-info", "example-sentence", "forms", "attribution"):
                return None
            if node.get("tag") == "span" and node.get("title"):  # tag chips (n, v5, …)
                return None
            for key in ("content", "text"):
                if key in node and (s := walk(node[key])) is not None:
                    return s
        return None

    for d in group["dictionaries"]:
        for definition in d["definitions"]:
            if (s := walk(definition["glossary"])) is not None:
                return s
    return ""
