#!/usr/bin/env python3
"""Capture the real signed iOS test app without simctl --console pipe backpressure.

`simctl launch --console` left a simulator test process blocked in Kermit's
Throwable -> println -> write. Redirect BOTH streams to files in the simulator's
writable TMPDIR instead; copy results into the project's ignored build directory.
This only transports output. The shell runner still verifies every test result.
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

BUNDLE_ID = "com.metoly.metochat.mls.signedtests"
MAX_TEST_STALL_SECONDS = 120
MAX_TOTAL_SECONDS = 1200
PROGRESS = re.compile(r"^\[\s*(RUN|OK|PASSED|FAILED|SKIPPED)\s*\]")


def alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    return True


def sample_stalled_app(pid: int, path: Path) -> None:
    if not shutil.which("sample"):
        return
    try:
        result = subprocess.run(["sample", str(pid), "5", "-file", str(path)],
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                stderr=subprocess.DEVNULL, check=False, timeout=15)
        if result.returncode == 0 and path.is_file():
            print(f"Stalled test process sample (review before sharing): {path}", file=sys.stderr)
        else:
            print(f"Could not sample stalled test process (exit {result.returncode}).", file=sys.stderr)
    except (OSError, subprocess.TimeoutExpired) as error:
        print(f"Could not sample stalled test process: {error}", file=sys.stderr)


def terminate(device: str) -> None:
    subprocess.run(["xcrun", "simctl", "terminate", device, BUNDLE_ID],
                   stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                   stderr=subprocess.DEVNULL, check=False, timeout=30)


def run(device: str, mode: str, log_path: Path) -> int:
    if mode not in ("smoke", "all"):
        raise ValueError("Expected smoke or all")
    log_path.parent.mkdir(parents=True, exist_ok=True)
    log_path.write_bytes(b"")  # never interpret a previous run's results as this run's
    device_tmp = subprocess.run(["xcrun", "simctl", "getenv", device, "TMPDIR"],
                                stdin=subprocess.DEVNULL, capture_output=True,
                                text=True, check=False, timeout=30)
    device_tmp_path = device_tmp.stdout.strip()
    root = Path(device_tmp_path)
    if device_tmp.returncode != 0 or not device_tmp_path or not root.is_dir():
        print("Simulator TMPDIR is unavailable; refusing a host-only stdout path.", file=sys.stderr)
        return 64
    # simctl opens these two files for the app. Files in the host's /tmp were observed to
    # stay empty on some simulators; the simulator's own TMPDIR is required.
    with tempfile.TemporaryDirectory(prefix="metochat-mls-console-", dir=root) as temp:
        stdout_path = Path(temp) / "stdout.log"
        stderr_path = Path(temp) / "stderr.log"
        stderr_log = log_path.with_name(f"{mode}-stderr.log")
        stderr_log.write_bytes(b"")
        args = ["xcrun", "simctl", "launch", "--terminate-running-process",
                f"--stdout={stdout_path}", f"--stderr={stderr_path}", device, BUNDLE_ID]
        if mode == "smoke":
            args.append("--ktest_filter=*IosMlsNativeSmokeTest*")
        launch = subprocess.run(args, stdin=subprocess.DEVNULL, capture_output=True,
                                text=True, check=False, timeout=60)
        match = re.search(re.escape(BUNDLE_ID) + r":\s*(\d+)", launch.stdout)
        if launch.returncode != 0 or match is None:
            error = (launch.stderr or launch.stdout).strip()
            log_path.write_text(error + "\n", encoding="utf-8")
            print(f"Simulator rejected the test app: {error}", file=sys.stderr)
            return 64
        pid = int(match.group(1))
        print(f"Test app launched (pid {pid}); capturing device stdout/stderr without --console.", flush=True)
        last_progress = started = time.monotonic()
        out_offset = err_offset = 0
        out_pending = err_pending = b""
        completed = 0

        def copy_new(path: Path, offset: int, dest, pending: bytes) -> tuple[int, bytes, bool]:
            nonlocal completed
            if not path.is_file():
                return offset, pending, False
            with path.open("rb") as source:
                source.seek(offset)
                chunk = source.read()
            if not chunk:
                return offset, pending, False
            dest.write(chunk)
            dest.flush()
            offset += len(chunk)
            lines = (pending + chunk).split(b"\n")
            pending = lines.pop()
            found_progress = False
            for raw in lines:
                text = raw.decode("utf-8", errors="replace").rstrip("\r")
                match = PROGRESS.match(text)
                if match:
                    kind = match.group(1)
                    found_progress = True
                    if kind == "OK":
                        completed += 1
                    # Keep terminal output small even for 500+ tests. The full, original
                    # stdout (including Throwable stacks) remains in the local log file.
                    if (mode == "smoke" or kind in ("FAILED", "PASSED")
                            or (kind == "RUN" and completed == 0)
                            or (kind == "OK" and completed % 25 == 0)):
                        print(text, flush=True)
            return offset, pending, found_progress

        try:
            with log_path.open("ab") as output, stderr_log.open("ab") as errors:
                while True:
                    out_offset, out_pending, out_progress = copy_new(
                        stdout_path, out_offset, output, out_pending)
                    err_offset, err_pending, err_progress = copy_new(
                        stderr_path, err_offset, errors, err_pending)
                    now = time.monotonic()
                    if out_progress or err_progress:
                        last_progress = now
                    if not alive(pid):
                        # The process may have exited while its last writes were being flushed.
                        time.sleep(0.2)
                        out_offset, out_pending, _ = copy_new(stdout_path, out_offset, output, out_pending)
                        err_offset, err_pending, _ = copy_new(stderr_path, err_offset, errors, err_pending)
                        break
                    if now - last_progress > MAX_TEST_STALL_SECONDS or now - started > MAX_TOTAL_SECONDS:
                        print(f"Signed {mode} run stalled or exceeded its time limit; "
                              f"inspect {log_path} and {stderr_log}.", file=sys.stderr)
                        sample_stalled_app(pid, log_path.with_name(f"{mode}-hang-{pid}-sample.txt"))
                        terminate(device)
                        return 65
                    time.sleep(0.1)
            # Preserve stdout in its original order; append stderr separately for diagnosis
            # without interleaving partial test-runner result lines.
            if stderr_log.stat().st_size:
                with log_path.open("ab") as output, stderr_log.open("rb") as errors:
                    output.write(b"\n[simulator stderr]\n")
                    shutil.copyfileobj(errors, output)
        except KeyboardInterrupt:
            terminate(device)
            raise
    return 0


def main() -> None:
    if len(sys.argv) != 4:
        raise SystemExit(f"Usage: {sys.argv[0]} <simulator-UDID> <smoke|all> <result.log>")
    try:
        raise SystemExit(run(sys.argv[1], sys.argv[2], Path(sys.argv[3])))
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        print(f"Signed simulator test capture failed: {error}", file=sys.stderr)
        raise SystemExit(65) from error


if __name__ == "__main__":
    main()
