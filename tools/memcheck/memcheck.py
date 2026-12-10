#!/usr/bin/env python3
"""Memory budget check for the Senrigan service process, on the phone over adb.

Budget (docs/DEVELOPING.md › Performance budgets):
  - before the first capture: total PSS < 50 MB
  - after use (captures done, overlay closed, idle): total PSS < 110 MB with Lens,
    < 160 MB with ML Kit (--engine MLKIT)
  - it levels off: more captures don't keep adding memory

Run it against the release build (R8 on), not debug:

  ./gradlew installReleaseCheck          # and import dictionaries in it once, for the taps
  # open a screen with Japanese text (a game, a Japanese web page), then:
  python3 tools/memcheck/memcheck.py --tap 320 1670 --empty 400 1680

What it does:
  1. Restarts the service so it starts fresh. It turns the accessibility service off,
     force-stops the app and turns the service back on; the original setting is restored at
     the end. It then measures "before the first capture".
  2. Does --captures live captures by tapping the bubble. With --tap X Y it also taps that
     point (a word) to open the panel, and checks from the screen that the panel opened (a raw
     screenshot before and after the tap; a large part of the screen must change), else it
     stops. Then it taps --empty X Y (a point with no text) to close the panel: while the panel
     is open, the ✕ moves out of its way and isn't where the bubble was. Each capture is closed
     with the overlay's ✕ (where the bubble was), then memory is sampled after --settle seconds.
     Before every input it checks the focused window, so taps never land in another app: the
     bubble is tapped only over the app that was in front when the check started, the word and
     the ✕ only while the overlay has focus. Anything else stops the check. No Back/Home keys.
  3. Waits --idle seconds and samples again: "after use".
  4. Level-off check: memory without the Java heap, which depends on when GC last ran, must
     not grow by more than --tolerance MB between the middle and the last capture.

With --engine MLKIT every capture uses ML Kit, as when the phone is offline or Lens fails. ML
Kit's client is closed 60 s after its last capture, so use --idle 90 or more to measure the
state after that. The "after use" budget is then 160 MB: ML Kit's module stays in the process.

Exit code 0 = all checks pass. Only the Python standard library and adb are needed.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
import time

SERVICE = "io.github.louscmh.senrigan.service.SenriganService"
# Read by the releaseCheck build only (OcrEngine.CHECK_SETTING).
ENGINE_SETTING = "senrigan_check_ocr_engine"


def adb(*args: str, check: bool = True) -> str:
    out = subprocess.run(["adb", *args], capture_output=True, text=True)
    if check and out.returncode != 0:
        sys.exit(f"adb {' '.join(args)} failed: {out.stderr.strip()}")
    return out.stdout


def meminfo(package: str) -> dict[str, int]:
    """App Summary of `dumpsys meminfo`, in KB: java, native, graphics, total."""
    text = adb("shell", "dumpsys", "meminfo", package)
    def field(label: str) -> int:
        m = re.search(rf"^\s*{label}:\s+(\d+)", text, re.MULTILINE)
        if not m:
            sys.exit(f"no '{label}' in dumpsys meminfo {package} (is the service running?)")
        return int(m.group(1))
    return {"java": field("Java Heap"), "native": field("Native Heap"),
            "graphics": field("Graphics"), "total": field("TOTAL PSS")}


def bubble_center(package: str) -> tuple[int, int]:
    """The bubble window's centre, from dumpsys window (its title is the bare package name)."""
    text = adb("shell", "dumpsys", "window", "windows")
    m = re.search(rf"Window\{{[0-9a-f]+ u0 {re.escape(package)}\}}:.*?\((\d+),(\d+)\)\((\d+)x(\d+)\)", text, re.S)
    if not m:
        sys.exit(f"no bubble window for {package} (service off?)")
    x, y, w, h = map(int, m.groups())
    return x + w // 2, y + h // 2


def overlay_open() -> bool:
    return "Senrigan overlay" in adb("shell", "dumpsys", "window", "windows")


def focus() -> str:
    """The focused window, e.g. 'Window{abc u0 com.android.chrome/...Activity}'."""
    m = re.search(r"mCurrentFocus=(.*)", adb("shell", "dumpsys", "window"))
    return m.group(1).strip() if m else ""


def require_focus(expected: str, what: str) -> None:
    """Stops unless [expected] is in the focused window's name (no input to anything else)."""
    f = focus()
    if expected not in f:
        sys.exit(f"stopped before {what}: unexpected window in front: {f}")


def screen_raw() -> tuple[int, int, bytes]:
    """A raw screenshot (RGBA), read without image libraries: `screencap` without -p."""
    data = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout
    w, h = int.from_bytes(data[0:4], "little"), int.from_bytes(data[4:8], "little")
    header = len(data) - w * h * 4  # 12 or 16 bytes, depending on the Android version
    return w, h, data[header:]


def changed_fraction(a: tuple[int, int, bytes], b: tuple[int, int, bytes], step: int = 8) -> float:
    """Share of sampled pixels (every [step]th row and column) that differ clearly."""
    w, h, pa = a
    _, _, pb = b
    changed = total = 0
    for y in range(0, h, step):
        row = y * w * 4
        for x in range(0, w, step):
            i = row + x * 4
            total += 1
            if abs(pa[i] - pb[i]) + abs(pa[i + 1] - pb[i + 1]) + abs(pa[i + 2] - pb[i + 2]) > 60:
                changed += 1
    return changed / total


def wait_for(pred, timeout: float, step: float = 0.25) -> bool:
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if pred():
            return True
        time.sleep(step)
    return False


def restart_service(package: str) -> None:
    component = f"{package}/{SERVICE}"
    adb("shell", "settings", "put", "secure", "enabled_accessibility_services", '""')
    time.sleep(1)
    adb("shell", "am", "force-stop", package)
    time.sleep(1)
    adb("shell", "settings", "put", "secure", "enabled_accessibility_services", component)
    adb("shell", "settings", "put", "secure", "accessibility_enabled", "1")
    if not wait_for(lambda: adb("shell", "pidof", package, check=False).strip() != "", 15):
        sys.exit("service process didn't start")


def capture(package: str, tap: tuple[int, int] | None, empty: tuple[int, int] | None, ocr_wait: float, target: str) -> float | None:
    """One capture; returns how much of the screen the word tap changed (None without --tap)."""
    x, y = bubble_center(package)
    require_focus(target, "tapping the bubble")
    adb("shell", "input", "tap", str(x), str(y))
    if not wait_for(overlay_open, 5):
        sys.exit("overlay didn't open")
    time.sleep(ocr_wait)  # Lens (or ML Kit) and the spotlight
    changed = None
    if tap:
        require_focus("Senrigan overlay", "tapping the word")
        before = screen_raw()
        adb("shell", "input", "tap", str(tap[0]), str(tap[1]))
        time.sleep(1.5)
        changed = changed_fraction(before, screen_raw())
        if changed < 0.05:
            sys.exit(f"the panel didn't open after tapping {tap[0]},{tap[1]} "
                     f"(only {changed:.1%} of the screen changed); the overlay is still open, close it with its ✕")
        # Close the panel: the ✕ goes back to the bubble's spot.
        require_focus("Senrigan overlay", "tapping empty space")
        adb("shell", "input", "tap", str(empty[0]), str(empty[1]))
        time.sleep(1.0)
    # The ✕ that replaces the bubble while the overlay is open.
    require_focus("Senrigan overlay", "tapping the ✕")
    adb("shell", "input", "tap", str(x), str(y))
    if not wait_for(lambda: not overlay_open(), 5):
        sys.exit("overlay didn't close")
    return changed


def mb(kb: int) -> str:
    return f"{kb / 1024:6.1f}"


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--package", default="io.github.louscmh.senrigan.check")
    ap.add_argument("--captures", type=int, default=10)
    ap.add_argument("--tap", type=int, nargs=2, metavar=("X", "Y"), help="also tap this point (a word) each time")
    ap.add_argument("--empty", type=int, nargs=2, metavar=("X", "Y"),
                    help="a point with no text, tapped to close the panel (needed with --tap)")
    ap.add_argument("--ocr-wait", type=float, default=4.0, help="seconds to wait for OCR after the overlay opens")
    ap.add_argument("--settle", type=float, default=8.0, help="seconds after closing before each sample")
    ap.add_argument("--idle", type=float, default=45.0, help="idle seconds before the final sample")
    ap.add_argument("--tolerance", type=float, default=8.0, help="allowed growth (MB) over the second half")
    ap.add_argument("--fresh-budget", type=float, default=50.0)
    ap.add_argument("--used-budget", type=float, help="default 110, or 160 with --engine MLKIT")
    ap.add_argument("--no-restart", action="store_true", help="don't restart the service first")
    ap.add_argument("--engine", choices=["MLKIT", "LENS"],
                    help="force this OCR engine (releaseCheck build only), e.g. MLKIT for the offline fallback")
    args = ap.parse_args()
    if args.tap and not args.empty:
        ap.error("--tap needs --empty X Y: a point with no text, to close the panel before the ✕")
    if args.used_budget is None:
        args.used_budget = 160.0 if args.engine == "MLKIT" else 110.0

    original = adb("shell", "settings", "get", "secure", "enabled_accessibility_services").strip()
    # The app in front now (a game, a Japanese page): the only one the bubble is tapped over.
    target = re.sub(r"^Window\{\S+ u0 ", "", focus()).split("/")[0]
    if not target or "Senrigan" in target:
        sys.exit(f"open the app with Japanese text first (in front now: {focus()})")
    print(f"target app: {target}")
    try:
        if args.engine:
            adb("shell", "settings", "put", "global", ENGINE_SETTING, args.engine)
        if not args.no_restart:
            restart_service(args.package)
            time.sleep(10)
        rows = [("before first capture", meminfo(args.package))]
        for i in range(1, args.captures + 1):
            changed = capture(args.package, tuple(args.tap) if args.tap else None,
                              tuple(args.empty) if args.empty else None, args.ocr_wait, target)
            time.sleep(args.settle)
            rows.append((f"after capture {i}", meminfo(args.package)))
            panel = f", panel opened ({changed:.0%} of the screen changed)" if changed is not None else ""
            print(f"  capture {i}/{args.captures}: {mb(rows[-1][1]['total'])} MB{panel}", flush=True)
        time.sleep(args.idle)
        rows.append((f"idle {args.idle:.0f} s", meminfo(args.package)))
    finally:
        if args.engine:
            adb("shell", "settings", "delete", "global", ENGINE_SETTING, check=False)
        # Put the services back as they were (also when none was on).
        if original and original != "null":
            adb("shell", "settings", "put", "secure", "enabled_accessibility_services", original, check=False)
        else:
            adb("shell", "settings", "delete", "secure", "enabled_accessibility_services", check=False)

    print(f"\n{'':22s} {'java':>6s} {'native':>6s} {'gfx':>6s} {'total':>6s}  (MB, PSS)")
    for label, m in rows:
        print(f"{label:22s} {mb(m['java'])} {mb(m['native'])} {mb(m['graphics'])} {mb(m['total'])}")

    def non_java(m: dict[str, int]) -> int:
        return m["total"] - m["java"]

    fresh = rows[0][1]["total"] / 1024
    used = rows[-1][1]["total"] / 1024
    mid = rows[args.captures // 2][1]
    last = rows[args.captures][1]
    growth = (non_java(last) - non_java(mid)) / 1024
    checks = [
        (f"before first capture {fresh:.1f} MB < {args.fresh_budget:.0f} MB", fresh < args.fresh_budget),
        (f"after use (idle) {used:.1f} MB < {args.used_budget:.0f} MB", used < args.used_budget),
        (f"levels off: non-Java PSS grew {growth:+.1f} MB from capture {args.captures // 2} "
         f"to {args.captures} (≤ {args.tolerance:.0f} MB)", growth <= args.tolerance),
    ]
    print()
    for text, ok in checks:
        print(f"{'PASS' if ok else 'FAIL'}  {text}")
    sys.exit(0 if all(ok for _, ok in checks) else 1)


if __name__ == "__main__":
    main()
