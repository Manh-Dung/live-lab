#!/usr/bin/env python3
"""Measure A/V sync offset and drift between bright visual flashes and audio beeps.

Uses ffmpeg/ffprobe on a temporary local recording (never enabled by default in app).
Computes delta_ms = t_audio_ms - t_video_ms for each paired pulse and drift = last - first.

Usage:
  python3 scripts/av_sync_measure.py <media_file> [--flash-luma 180] [--beep-db -20] [--pair-window-ms 1000]
"""

import argparse
import json
import re
import subprocess
import sys


def detect_flashes(path: str, flash_luma: float, min_gap_ms: float) -> list[float]:
    cmd = [
        "ffmpeg", "-hide_banner", "-nostats", "-i", path,
        "-vf", "signalstats,metadata=print:file=-",
        "-an", "-f", "null", "-",
    ]
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, check=True)
    events: list[float] = []
    cur_t_ms: float | None = None
    in_flash = False
    for line in proc.stdout.splitlines():
        m_pts = re.search(r"pts_time:([0-9.]+)", line)
        if m_pts:
            cur_t_ms = float(m_pts.group(1)) * 1000.0
            continue
        m_yavg = re.search(r"lavfi\.signalstats\.YAVG=([0-9.]+)", line)
        if m_yavg and cur_t_ms is not None:
            yavg = float(m_yavg.group(1))
            if yavg >= flash_luma and not in_flash:
                if not events or (cur_t_ms - events[-1]) >= min_gap_ms:
                    events.append(cur_t_ms)
                in_flash = True
            elif yavg < flash_luma * 0.7:
                in_flash = False
    return events


def detect_beeps(path: str, beep_db: float, min_gap_ms: float) -> list[float]:
    cmd = [
        "ffmpeg", "-hide_banner", "-nostats", "-i", path,
        "-af", f"silencedetect=noise={beep_db}dB:d=0.03",
        "-vn", "-f", "null", "-",
    ]
    proc = subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True, check=True)
    events: list[float] = []
    for line in proc.stderr.splitlines():
        m_end = re.search(r"silence_end:\s*([0-9.]+)", line)
        if m_end:
            t_ms = float(m_end.group(1)) * 1000.0
            if not events or (t_ms - events[-1]) >= min_gap_ms:
                events.append(t_ms)
    return events


def pair_pulses(flashes: list[float], beeps: list[float], window_ms: float) -> list[dict]:
    pairs = []
    used_beeps: set[int] = set()
    for f_ms in flashes:
        best_idx = None
        best_abs = window_ms + 1.0
        for idx, b_ms in enumerate(beeps):
            if idx in used_beeps:
                continue
            diff = abs(b_ms - f_ms)
            if diff <= window_ms and diff < best_abs:
                best_abs = diff
                best_idx = idx
        if best_idx is not None:
            used_beeps.add(best_idx)
            b_ms = beeps[best_idx]
            pairs.append({
                "video_ms": round(f_ms, 2),
                "audio_ms": round(b_ms, 2),
                "delta_ms": round(b_ms - f_ms, 2),
            })
    return pairs


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("media_file")
    parser.add_argument("--flash-luma", type=float, default=180.0)
    parser.add_argument("--beep-db", type=float, default=-20.0)
    parser.add_argument("--min-gap-ms", type=float, default=500.0)
    parser.add_argument("--pair-window-ms", type=float, default=1000.0)
    args = parser.parse_args()

    flashes = detect_flashes(args.media_file, args.flash_luma, args.min_gap_ms)
    beeps = detect_beeps(args.media_file, args.beep_db, args.min_gap_ms)
    pairs = pair_pulses(flashes, beeps, args.pair_window_ms)
    drift_ms = round(pairs[-1]["delta_ms"] - pairs[0]["delta_ms"], 2) if len(pairs) >= 2 else None
    print(json.dumps({
        "flashes_ms": [round(x, 2) for x in flashes],
        "beeps_ms": [round(x, 2) for x in beeps],
        "pairs": pairs,
        "drift_ms": drift_ms,
    }, ensure_ascii=False, indent=2))
    if not pairs:
        sys.exit(1)


if __name__ == "__main__":
    main()
