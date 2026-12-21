"""Sent over SSH to an existing VM. Only stdlib is required on that VM."""
import csv
import math
import os
from pathlib import Path
import shutil
import subprocess
import time


def counters():
    # Guest CPU ticks are already counted as user/nice.
    ticks = list(map(int, Path("/proc/stat").read_text().splitlines()[0].split()[1:9]))
    net = [line.split(":", 1)[1].split() for line in Path("/proc/net/dev").read_text().splitlines()
           if ":" in line and line.split(":")[0].strip() != "lo"]
    return (time.monotonic(), sum(ticks), sum(ticks[3:5]),
            sum(int(n[0]) for n in net), sum(int(n[8]) for n in net))


def gpu_rows():
    def number(value, factor=1):
        try:
            n = float(value) * factor
            return n if math.isfinite(n) and n >= 0 else None
        except ValueError:
            return None

    try:
        output = subprocess.check_output([
            "nvidia-smi", "--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu,power.draw",
            "--format=csv,noheader,nounits"], stderr=subprocess.DEVNULL, timeout=4, text=True)
        return [dict(name=name, percent=number(util), used=number(used, 1048576),
                     total=number(total, 1048576), temperature=number(temp), watts=number(watts))
                for name, util, used, total, temp, watts in csv.reader(output.splitlines(), skipinitialspace=True)]
    except (ValueError, OSError, subprocess.SubprocessError):
        return None


def metrics():
    a = counters()
    mem = {k.rstrip(":"): int(v) * 1024 for k, v, *_ in
           (line.split() for line in Path("/proc/meminfo").read_text().splitlines())}
    model = next((line.partition(":")[2].strip() for line in
                  Path("/proc/cpuinfo").read_text().splitlines() if line.startswith("model name")), None)
    disk = shutil.disk_usage(".")
    time.sleep(0.3)
    b = counters()
    total, idle = b[1] - a[1], b[2] - a[2]
    return dict(cpu=model, cores=os.cpu_count(), percent=100 * (total-idle)/total if 0 <= idle <= total and total else None,
                ram=mem["MemTotal"], available=mem.get("MemAvailable"), disk=disk.total, free=disk.free,
                rx=max(0, int((b[3]-a[3])/(b[0]-a[0]))), tx=max(0, int((b[4]-a[4])/(b[0]-a[0]))),
                uptime=int(float(Path("/proc/uptime").read_text().split()[0])), gpus=gpu_rows())
