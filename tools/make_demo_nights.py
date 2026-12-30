"""Make an export with invented nights, for the screenshots in the Play Store (run from the repo root).

    uv run --no-project --with tzdata python tools/make_demo_nights.py --last 2027-01-15

--last is the morning of the last night. Take the day of the screenshots, because the journal and the trends go by date.
Everything comes from a random number generator with a fixed seed. No real night went into it. Each night's id starts with
"demo-", and the place is called "Demo Town".
"""
import argparse
import datetime as dt
import json
import math
import random
import zipfile
from zoneinfo import ZoneInfo

NIGHTS = 30
OUT = "docs/play-store/demo-nights.zip"
MIN = 60_000
NOTES = ["caffeine", "tea", "lateMeal", "stress", "exercise", "screenLate"]
WEATHER = ["clear", "cloudy", "rain"]

p = argparse.ArgumentParser()
p.add_argument("--last", type=dt.date.fromisoformat, default=dt.date.today())
p.add_argument("--zone", default="Europe/Zurich")
p.add_argument("--out", default=OUT)
a = p.parse_args()
zone = ZoneInfo(a.zone)
rnd = random.Random(20270101)


def ms(day, hour, minute):
    """Local clock time to epoch ms. Hours below 0 are the evening before."""
    t = dt.datetime.combine(day, dt.time()) + dt.timedelta(hours=hour, minutes=minute)
    return int(t.replace(tzinfo=zone).timestamp()) * 1000


def phases(asleep_min, restless):
    """Sleep cycles of about 90 min as (phase, minutes): deep sleep early, REM late."""
    out, left, cycle = [], asleep_min, 0
    while left > 0:
        deep = max(0, round([38, 30, 15, 6, 0, 0][min(cycle, 5)] * rnd.uniform(0.7, 1.2) * (1 - 0.5 * restless)))
        rem = round([7, 16, 24, 30, 34, 34][min(cycle, 5)] * rnd.uniform(0.8, 1.2))
        light = max(20, round(92 * rnd.uniform(0.92, 1.08)) - deep - rem)
        first = round(light * rnd.uniform(0.35, 0.6))
        for stage, m in (("light", first), ("deep", deep), ("light", light - first), ("rem", rem)):
            m = min(m, left)
            if m >= 5 or (m > 0 and m == left):
                out.append([stage, m])
                left -= m
        if left > 30 and rnd.random() < 0.15 + 0.5 * restless:
            out.append(["awake", rnd.randint(5, 9)])
        cycle += 1
    if out[-1][0] == "awake":
        out.pop()
    return out


def night(i):
    day = a.last - dt.timedelta(days=NIGHTS - 1 - i)
    weekend = day.weekday() >= 5
    restless = rnd.betavariate(2, 5)
    start = ms(day, -1, rnd.randint(-15, 25) + (45 if weekend else 0))
    latency = rnd.randint(8, 22)
    parts = [["awake", latency]] + phases(rnd.randint(425, 480) + (35 if weekend else 0), restless)
    parts.append(["awake", rnd.randint(3, 6)])
    stages, events, sounds, t = [], [], [], start
    rate = {"awake": 0.8, "light": 0.12, "rem": 0.07, "deep": 0.01}
    for stage, m in parts:
        if stages and stages[-1]["stage"] == stage:
            stages[-1]["endMs"] = t + m * MIN
        else:
            stages.append({"startMs": t, "endMs": t + m * MIN, "stage": stage})
        for k in range(m):
            if rnd.random() < rate[stage] * (0.7 + restless):
                v = round(rnd.uniform(2, 7) if stage == "awake" else rnd.uniform(1.1, 3.5), 2)
                meta = {"src": "mic", "rise": round(rnd.gauss(18, 2), 1), "high": round(rnd.gauss(0.4, 0.03), 3)}
                events.append({"t": t + k * MIN + rnd.randrange(50_000), "type": "movement", "v": v, "meta": meta})
        t += m * MIN
    end = t
    level = rnd.uniform(24, 29)
    for k in range(5, (end - start) // MIN, 5):
        events.append({"t": start + k * MIN, "type": "noise5min", "v": round(level + rnd.gauss(0, 1.2), 1), "meta": 0})
    for k in range(15, (end - start) // MIN, 15):
        late = k * MIN > end - start - 40 * MIN
        events.append({"t": start + k * MIN, "type": "light15min", "v": round(rnd.uniform(3, 12) if late else rnd.uniform(0, 0.6), 1), "meta": None})
    bpm = rnd.gauss(14.2, 0.5)
    for k in range(latency * 2, (end - start) // 30_000):
        t = start + k * 30_000
        v = bpm + 0.5 * math.sin(k / 60) + rnd.gauss(0, 0.25)
        events.append({"t": t, "type": "breathing", "v": round(v, 2), "meta": round(rnd.uniform(0.35, 0.8), 2)})
    events.sort(key=lambda e: e["t"])

    # Snoring in a few stretches of deep and light sleep, one snore per breath. On some nights there is none.
    snore_s = episodes = 0
    if rnd.random() < 0.7:
        for seg in rnd.sample([s for s in stages if s["stage"] in ("deep", "light") and s["endMs"] - s["startMs"] > 15 * MIN], 2):
            first = t = seg["startMs"] + rnd.randint(2, 6) * MIN
            for _ in range(rnd.randint(20, 110)):
                sounds.append({"startMs": t, "endMs": t + 1500, "class": "snoring", "confidence": round(rnd.uniform(0.7, 0.95), 2),
                               "score": 1.5, "detector": "yamnet+dsp-v2"})
                t += rnd.randint(4000, 4500)
            snore_s += (sounds[-1]["endMs"] - first) // 1000
            episodes += 1
    coughs = rnd.choice([0, 0, 0, 1, 2])
    for _ in range(coughs):
        t = rnd.randrange(start + 60 * MIN, end - 60 * MIN)
        sounds.append({"startMs": t, "endMs": t + 700, "class": "coughing", "confidence": 0.8, "score": 0.7, "detector": "yamnet"})
    sounds.sort(key=lambda e: e["startMs"])

    asleep = sum(s["endMs"] - s["startMs"] for s in stages if s["stage"] != "awake") // 1000
    in_bed = (end - start) // 1000
    core = [e["v"] for e in events if e["type"] == "movement" and start + 45 * MIN < e["t"] < end - 45 * MIN]
    noise = sorted(e["v"] for e in events if e["type"] == "noise5min")
    light = sorted(e["v"] for e in events if e["type"] == "light15min")
    alarm = end + rnd.randint(3, 14) * MIN
    kind = rnd.choice(WEATHER)
    temperature = round(rnd.uniform(2, 9), 1)

    def sample(at, degrees):
        return {"type": kind, "temperatureC": degrees, "pressureKPa": round(rnd.uniform(100.4, 102.4), 1), "timeMs": at}

    return {
        "id": f"demo-{i + 1:02d}", "startMs": start, "endMs": end, "timeZone": a.zone, "state": "stopped", "startMethod": "button",
        "movementSource": "microphone",
        "alarm": {"mode": "smart", "timeMs": alarm, "windowStartMs": alarm - 30 * MIN, "windowEndMs": alarm,
                  "firedAtMs": end - 2 * MIN, "firedReason": "TWO_MOVEMENTS", "failed": False},
        "analysisVersion": "heuristic-stages-v2",
        "metrics": {
            "timeInBed": in_bed, "timeAsleep": asleep, "latency": latency * 60, "efficiency": round(asleep / in_bed, 4),
            "awakenings": sum(s["stage"] == "awake" for s in stages[1:-1]), "sleepQuality": None,
            "movementsPerHour": round(sum(core) / (in_bed / 3600 - 1.5), 2), "consistency": None, "consistencyState": "ok",
            "snoreTime": snore_s, "snoreTimeOther": None, "snoreEpisodes": episodes, "coughCount": coughs,
            "noiseMedianDb": noise[len(noise) // 2], "lightMedianLux": light[len(light) // 2],
            "breathingMedianBpm": round(bpm, 1), "breathingTrackedRatio": 0.9, "steps": None, "flatLineMinutes": 0, "dropoutRatio": 0.0,
        },
        "sqInputs": None,
        "weather": {"night": sample(start, temperature), "morning": sample(end, round(temperature - 2, 1)), "source": "invented"},
        "location": {"city": "Demo Town"}, "goalStatus": "none",
        "mood": rnd.choices(["good", "neutral", "bad"], [6 - 4 * restless, 3, 0.2 + 2 * restless])[0],
        "noteIds": [n + 1 for n in range(len(NOTES)) if rnd.random() < 0.22],
        "calibration": {"levelOffsetDb": 7.19, "calibrated": False}, "soundStats": None, "deviceId": "demo",
        "stages": stages, "events": events, "soundEvents": sounds, "clips": [],
    }


def quality(nights):
    """Sleep quality and regularity by the app's own rules (core/.../metrics/Metrics.kt)."""
    n = mean = m2 = 0
    for k, s in enumerate(nights):
        m = s["metrics"]
        x, minutes = m["movementsPerHour"], m["timeInBed"] // 60
        half = 1.2 * math.sqrt(m2 / n) if n else 0
        z = (x - mean) * 0.34 / half if x > 0 and half > 0 else 0
        calm = min(1, max(0, (0.5 - z) * 0.5 + 0.45))
        m["sleepQuality"] = round(min(1, min(540, minutes) / 700 * (calm + 0.5)), 4)
        s["sqInputs"] = {"mph": x, "n": n, "mean": mean, "std": math.sqrt(m2 / n) if n else 0,
                         "movements": sum(e["type"] == "movement" for e in s["events"])}
        n += 1
        d = x - mean
        mean += d / n
        m2 += d * (x - mean)
        # Bedtime and getting up compared with the three nights before.
        near = nights[max(0, k - 3):k + 1][::-1]
        if len(near) < 2:
            m["consistencyState"] = "notComputable"
            continue
        day = 86_400_000
        apart = sum(abs(a_["startMs"] - b["startMs"] - day) + abs(a_["endMs"] - b["endMs"] - day) for a_, b in zip(near, near[1:]))
        m["consistency"] = round(2 * (day * (len(near) - 1) - apart) / (day * (len(near) - 1)) - 1, 4)


nights = [night(i) for i in range(NIGHTS)]
quality(nights)
files = {
    "manifest.json": json.dumps({
        "format": "lunora-export", "formatVersion": 1, "appVersion": "0.3.0", "createdMs": nights[-1]["endMs"],
        "sessionCount": NIGHTS, "includesAudio": False, "comment": "Invented nights from tools/make_demo_nights.py, for screenshots",
    }),
    "sessions.jsonl": "".join(json.dumps(s, separators=(",", ":")) + "\n" for s in nights),
    "notes.json": json.dumps([{"id": i + 1, "name": k, "builtinKey": k, "sortOrder": i, "hidden": False} for i, k in enumerate(NOTES)]),
}
with zipfile.ZipFile(a.out, "w", zipfile.ZIP_DEFLATED) as z:
    for name, text in files.items():
        z.writestr(zipfile.ZipInfo(name, (2027, 1, 1, 0, 0, 0)), text, zipfile.ZIP_DEFLATED)

for s in nights:
    m = s["metrics"]
    share = {k: sum(g["endMs"] - g["startMs"] for g in s["stages"] if g["stage"] == k) / 10 / m["timeInBed"] for k in ("deep", "light", "rem", "awake")}
    start = dt.datetime.fromtimestamp(s["startMs"] / 1000, zone)
    print(f"{start:%a %d %b %H:%M} {m['timeInBed'] / 3600:.1f} h, quality {m['sleepQuality']:.0%}, regular {m['consistency'] or 0:.0%},",
          ", ".join(f"{k} {v:.0f}%" for k, v in share.items()), f"mph {m['movementsPerHour']}, snore {m['snoreTime'] // 60} min, {s['mood']}")
