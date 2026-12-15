#!/usr/bin/env python3
"""The Mac side of the review kit (README.md): pulls memos from Chess preview, transcribes them, pushes review lists.

  review-kit.py watch --out DIR [--notify BLOCK] [--interval S]   pull, transcribe and announce new memos
  review-kit.py once --out DIR [--notify BLOCK]                   one round of watch
  review-kit.py push REVIEW_JSON                                  copy a review list onto the phone
  review-kit.py install APK                                       install Chess preview and grant the microphone

The device is LP3_SERIAL, else the one attached Light Phone III (model TLP301); never an emulator unless
LP3_SERIAL names one. Every adb call names it with -s. Only com.yarosz.chess.preview is touched. Installs, pulls and
pushes hold the LP3 lease (~/.cache/lp3-lease) for the seconds they take; a lease someone else holds skips the round.
REVIEW_KIT_LEASE_HELD=1 says the caller already holds it.
"""
import argparse
import array
import base64
import datetime
import io
import json
import math
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time
import wave
from pathlib import Path

PACKAGE = "com.yarosz.chess.preview"
REMOTE = "files/review"
LEASE = Path.home() / ".cache" / "lp3-lease"
LEASE_SECONDS = 120
# Whisper writes "You" for a silent memo. The LP3's room noise peaks near -41 dBFS; speech near the phone is far louder.
SILENCE_DBFS = -36


def log(msg):
    print(f"{datetime.datetime.now():%H:%M:%S} review-kit: {msg}", flush=True)


def serial():
    named = os.environ.get("LP3_SERIAL")
    if named:
        return named
    out = subprocess.run(["adb", "devices", "-l"], capture_output=True, text=True, check=True).stdout
    phones = [line.split()[0] for line in out.splitlines()[1:]
              if " device " in f" {line} " and "model:TLP301" in line and not line.startswith("emulator-")]
    if len(phones) != 1:
        raise SystemExit(f"review-kit: want one Light Phone III on adb, found {len(phones)}; set LP3_SERIAL")
    return phones[0]


def adb(dev, *args, **kw):
    return subprocess.run(["adb", "-s", dev, *args], capture_output=True, check=True, timeout=60, **kw)


class Lease:
    """The shared LP3 lease, held only around one adb exchange that writes or pulls."""

    def __init__(self, purpose):
        self.purpose = purpose
        self.held = False

    def __enter__(self):
        if os.environ.get("REVIEW_KIT_LEASE_HELD") == "1":
            self.held = None
            return self
        if LEASE.exists():
            until = None
            for line in LEASE.read_text(errors="replace").splitlines():
                if line.startswith("until="):
                    try:
                        until = datetime.datetime.fromisoformat(line[6:].strip())
                    except ValueError:
                        pass
            if until is None or until > datetime.datetime.now().astimezone():
                return self
            LEASE.unlink(missing_ok=True)
        now = datetime.datetime.now().astimezone()
        body = (f"holder=review-kit\npurpose={self.purpose}\nsince={now.isoformat(timespec='seconds')}\n"
                f"until={(now + datetime.timedelta(seconds=LEASE_SECONDS)).isoformat(timespec='seconds')}\n")
        try:
            fd = os.open(LEASE, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o644)
        except FileExistsError:
            return self
        with os.fdopen(fd, "w") as f:
            f.write(body)
        self.held = True
        return self

    def __exit__(self, *exc):
        if self.held is True and LEASE.exists() and "holder=review-kit\n" in LEASE.read_text(errors="replace"):
            LEASE.unlink()


def ready_memos(dev):
    out = adb(dev, "shell", f"run-as {PACKAGE} sh -c 'cd {REMOTE}/inbox 2>/dev/null && ls */ready 2>/dev/null; true'", text=True).stdout
    return sorted(line.split("/")[0] for line in out.split() if line.endswith("/ready"))


def pull(dev, memo, into):
    data = adb(dev, "exec-out", "run-as", PACKAGE, "tar", "-cf", "-", "-C", f"{REMOTE}/inbox", memo).stdout
    with tarfile.open(fileobj=io.BytesIO(data)) as tar:
        tar.extractall(into, filter="data")
    if not (Path(into) / memo / "item.json").is_file():
        raise RuntimeError(f"{memo}: the pulled bundle has no item.json")
    adb(dev, "shell", f"run-as {PACKAGE} rm -rf {REMOTE}/inbox/{memo}")


def peak_dbfs(wav):
    with wave.open(str(wav)) as w:
        samples = array.array("h", w.readframes(w.getnframes()))
    peak = max((abs(x) for x in samples), default=0)
    return 20 * math.log10(peak / 32768) if peak else -120.0


def transcribe(wav, out_dir):
    if peak_dbfs(wav) < SILENCE_DBFS:
        text = "(silence: the microphone heard no speech)"
        (out_dir / "transcript.txt").write_text(text + "\n")
        return text
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(["whisper", str(wav), "--model", os.environ.get("REVIEW_WHISPER_MODEL", "small"), "--language", "en",
                        "--fp16", "False", "--output_format", "txt", "--output_dir", tmp, "--verbose", "False"],
                       check=True, capture_output=True, timeout=600)
        text = (Path(tmp) / (wav.stem + ".txt")).read_text().strip()
    (out_dir / "transcript.txt").write_text(text + "\n")
    return text


def gif(frames_dir, out):
    if not any(frames_dir.glob("*.png")):
        return False
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-framerate", "2", "-i", str(frames_dir / "%02d.png"),
                    "-vf", "split[a][b];[a]palettegen[p];[b][p]paletteuse", str(out)], check=True, timeout=120)
    return True


def notify(block, line):
    if not block:
        return
    subprocess.run(["rex", "send", "-b", block, line], check=False, timeout=30)
    subprocess.run(["rex", "send-key", "-b", block, "Enter"], check=False, timeout=30)


def finish(staged, out_root, block):
    item = json.loads((staged / "item.json").read_text())
    dest = out_root / staged.name
    if dest.exists():
        dest = out_root / f"{staged.name}-{int(time.time())}"
    shutil.copytree(staged, dest)
    (dest / "ready").unlink(missing_ok=True)
    try:
        text = transcribe(dest / "memo.wav", dest)
    except Exception as e:
        text = f"(no transcript: {e})"
        (dest / "transcript.txt").write_text(text + "\n")
    if gif(dest / "frames", dest / "frames.gif"):
        shutil.rmtree(dest / "frames")
    spot = item["spot"]
    about = f" on '{item['review']['title']}'" if item.get("review") else ""
    quote = text if len(text) <= 160 else text[:157] + "..."
    line = (f"Owner feedback{about}, {item['screen']} at ({spot['fx']:.2f}, {spot['fy']:.2f}), "
            f"{item['durationMs'] / 1000:.0f}s. \"{quote}\" {dest}")
    log(line)
    notify(block, line.replace("\n", " "))


def once(args):
    dev = serial()
    try:
        memos = ready_memos(dev)
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as e:
        raise RuntimeError(f"cannot list memos on {dev} (asleep or off adb?): {e}") from e
    if not memos:
        return
    with tempfile.TemporaryDirectory() as tmp:
        pulled = []
        with Lease("pull Chess preview memos") as lease:
            if lease.held is False:
                log("LP3 lease held by someone else; next round")
                return
            for memo in memos:
                try:
                    pull(dev, memo, tmp)
                    pulled.append(memo)
                except Exception as e:
                    log(f"{memo}: pull failed: {e}")
        for memo in pulled:
            finish(Path(tmp) / memo, args.out, args.notify)


def watch(args):
    log(f"watching {PACKAGE}, out {args.out}, every {args.interval}s")
    last = None
    while True:
        try:
            once(args)
            problem = None
        except SystemExit as e:
            problem = str(e)
        except Exception as e:
            problem = f"round failed: {e}"
        if problem and problem != last:
            log(problem)
        last = problem
        time.sleep(args.interval)


def push(args):
    data = json.loads(Path(args.review_json).read_text())
    for item in data.get("items", []):
        missing = {"id", "title", "ask"} - item.keys()
        if missing:
            raise SystemExit(f"review-kit: item {item} lacks {sorted(missing)}")
    body = json.dumps(data, separators=(",", ":")).encode()
    if len(body) > 60_000:
        raise SystemExit("review-kit: a review list over 60 KB doesn't fit one adb command")
    dev = serial()
    with Lease("push a review list to Chess preview") as lease:
        if lease.held is False:
            raise SystemExit("review-kit: the LP3 lease is held by someone else")
        # One command, the list inline as base64: an exec-in stream can return before the phone has closed the file.
        b64 = base64.b64encode(body).decode()
        adb(dev, "shell", f"run-as {PACKAGE} sh -c 'umask 077; mkdir -p {REMOTE} && echo {b64} | base64 -d > {REMOTE}/review.json.tmp"
                          f" && mv {REMOTE}/review.json.tmp {REMOTE}/review.json'")
    log(f"pushed {len(data.get('items', []))} items to {dev}")


def install(args):
    dev = serial()
    with Lease("install Chess preview") as lease:
        if lease.held is False:
            raise SystemExit("review-kit: the LP3 lease is held by someone else")
        adb(dev, "install", "-r", args.apk)
        adb(dev, "shell", "pm", "grant", PACKAGE, "android.permission.RECORD_AUDIO")
    log(f"installed {args.apk} on {dev}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("watch", "once"):
        p = sub.add_parser(name)
        p.add_argument("--out", type=Path, required=True, help="where each memo's folder goes; keep it out of public repos")
        p.add_argument("--notify", default=os.environ.get("REVIEW_NOTIFY_BLOCK"), help="Rex block to send the one-line summary to")
        p.add_argument("--interval", type=int, default=15)
    sub.add_parser("push").add_argument("review_json")
    sub.add_parser("install").add_argument("apk")
    args = parser.parse_args()
    if args.cmd in ("watch", "once"):
        args.out.mkdir(parents=True, exist_ok=True)
    {"watch": watch, "once": once, "push": push, "install": install}[args.cmd](args)


if __name__ == "__main__":
    main()
