#!/usr/bin/env python3
"""Difficult places as a phone would record them (PLAN.md "Difficult places"): 2.8 against 2.9.

  python3 tests/dred/scenes.py SPEECH_DIR NOISE_DIR OUT_DIR

SPEECH_DIR: 16 kHz 16 bit mono .raw talkers. NOISE_DIR: MS-SNSD's noise_train folder (github.com/microsoft/MS-SNSD, 16 kHz .wav).
Talkers take turns in a room simulated by the image method (pyroomacoustics), heard by a phone on the table; real noise recordings are
added, short ones (doors, chairs) placed in the room. Each scene is drawn three times with different talkers. Needs numpy, scipy, pystoi,
pyroomacoustics and tests/dred/build.sh.
"""
import os, sys, wave
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from scipy.signal import butter, lfilter, fftconvolve
from pystoi import stoi
import pyroomacoustics as pra

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from run import align, shifted, load, save  # noqa: E402
from noise import rp, rms_db  # noqa: E402

FS = 16000
VERSIONS = [tuple(v.split("=")) for v in os.environ["VERSIONS"].split(",")] if os.environ.get("VERSIONS") else [("2.8", "old"), ("2.9", "tvm")]
LEN = 36 * FS
SPEECH_RMS = 3000.0  # the nearest talker as the phone hears it, about -21 dBFS

# name: room (x, y, z) or None outdoors, reverberation s, talker distances m, steady noises [(file, dB below nearest, from, to)], events
SCENES = {
    "meeting room": ((6, 4, 3), 0.5, [0.7, 1.8, 3.2], [("AirConditioner", 25, 0, 1), ("Typing", 30, 0, 1)], ["ShuttingDoor", "SqueakyChair", "ShuttingDoor", "SqueakyChair"]),
    "lecture hall": ((12, 8, 4), 1.0, [1.0, 4.0], [("Hallway", 20, 0, 1), ("AirConditioner", 22, 0, 1), ("Babble", 30, 0, 1)], ["ShuttingDoor", "SqueakyChair"]),
    "cafe": ((8, 6, 3), 0.7, [0.6, 1.0], [("Cafe", 5, 0, 1), ("Munching", 20, 0, 1)], ["SqueakyChair"]),
    "home": ((5, 4, 2.6), 0.4, [1.0, 3.0], [("WasherDryer", 20, 0, 1), ("VacuumCleaner", 0, 1 / 3, 2 / 3)], ["ShuttingDoor"]),
    "walking outdoors": (None, 0.0, [0.4], [("Traffic", 10, 0, 1 / 3), ("Station", 5, 1 / 3, 2 / 3), ("AirportAnnouncements", 10, 1 / 3, 2 / 3), ("Metro", 0, 2 / 3, 1)], []),
    "market hall": ((20, 15, 6), 1.5, [0.5, 2.0], [("Babble", 5, 0, 1), ("Square", 8, 0, 1), ("AirportAnnouncements", 12, 0, 1)], ["ShuttingDoor"]),
}


def wav_load(path):
    with wave.open(path) as w: return np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").astype(float)


def noise_clip(nd, name, n, rng):
    files = sorted(f for f in os.listdir(nd) if f.startswith(name + "_") and f.endswith(".wav"))
    x = wav_load(os.path.join(nd, files[rng.integers(0, len(files))]))
    x = np.resize(np.roll(x, -rng.integers(0, len(x))), n)
    return x / (np.sqrt((x ** 2).mean()) + 1e-9)


def event_clip(nd, name, rng):
    """The loudest second of a recording of doors or chairs."""
    files = sorted(f for f in os.listdir(nd) if f.startswith(name + "_") and f.endswith(".wav"))
    x = wav_load(os.path.join(nd, files[rng.integers(0, len(files))]))
    e = np.convolve(x ** 2, np.ones(FS // 10), mode="same"); c = int(np.argmax(e))
    return x[max(0, c - FS // 3):c + 2 * FS // 3]


def room_rirs(dim, rt60, positions, mic):
    absorption, order = pra.inverse_sabine(rt60, dim)
    room = pra.ShoeBox(dim, fs=FS, materials=pra.Material(absorption), max_order=min(order, 14))
    for p in positions: room.add_source(p)
    room.add_microphone(mic); room.compute_rir()
    return [np.array(room.rir[0][i]) for i in range(len(positions))]


def build(scene, draw, speech, nd):
    dim, rt60, dists, steady, events = SCENES[scene]
    rng = np.random.default_rng(1000 * draw + sum(map(ord, scene)))
    names = list(speech); talkers = [names[i] for i in rng.choice(len(names), len(dists), replace=False)]
    # turns: cycle the talkers, 4 to 8 s each, pauses of 1 to 2 s or a 0.5 s overlap
    dry = [np.zeros(LEN) for _ in dists]; spans = [[] for _ in dists]; pos = [0] * len(dists); t = FS; k = 0
    while t < LEN - 3 * FS:
        i = k % len(dists); src = speech[talkers[i]]; d = int(rng.uniform(4, 8) * FS); d = min(d, LEN - FS - t)
        seg = np.resize(np.roll(src, -pos[i]), d); pos[i] = (pos[i] + d) % len(src)
        dry[i][t:t + d] += seg / (np.sqrt((src ** 2).mean()) + 1e-9) * SPEECH_RMS; spans[i].append((t, t + d))
        t += d + (int(-0.5 * FS) if rng.random() < 0.25 and len(dists) > 1 else int(rng.uniform(1, 2) * FS)); k += 1
    # the room: phone on the table near one side, talkers round it at their distances, events 2 to 4 m away
    if dim is None:
        heard = [x * (0.4 / dists[0]) for x in dry]; rir_ev = None
    else:
        mic = np.array([dim[0] / 2, dim[1] / 3, 0.75])
        ang = rng.uniform(0, 2 * np.pi, len(dists)); ps = [mic + np.array([dd * np.cos(a), dd * np.sin(a), 0.45]) for dd, a in zip(dists, ang)]
        ps = [np.clip(p, 0.3, np.array(dim) - 0.3) for p in ps]
        evp = [np.clip(mic + np.array([r * np.cos(a), r * np.sin(a), 0.3]), 0.3, np.array(dim) - 0.3) for r, a in zip(rng.uniform(2, 4, 4), rng.uniform(0, 2 * np.pi, 4))]
        rirs = room_rirs(list(dim), rt60, ps + evp, mic)
        heard = [fftconvolve(x, r)[:LEN] for x, r in zip(dry, rirs[:len(dists)])]; rir_ev = rirs[len(dists):]
    near = int(np.argmin(dists)); act = np.concatenate([heard[near][a:b] for a, b in spans[near]])
    g = SPEECH_RMS / (np.sqrt((act ** 2).mean()) + 1e-9); heard = [x * g for x in heard]   # the nearest talker at the set level
    mix = np.sum(heard, axis=0)
    for name, below, f0, f1 in steady:
        a, b = int(f0 * LEN), int(f1 * LEN); nzc = np.zeros(LEN); nzc[a:b] = noise_clip(nd, name, b - a, rng)
        ramp = np.ones(LEN); r = FS // 4                                                        # switched on and off over 0.25 s
        if a > 0: ramp[a:a + r] = np.linspace(0, 1, r)
        if b < LEN: ramp[b - r:b] = np.linspace(1, 0, r)
        mix += nzc * ramp * SPEECH_RMS * 10 ** (-below / 20)
    ev_spans = []
    turns = sorted(s for sp in spans for s in sp)
    pauses = [(e1, s2) for (_, e1), (s2, _) in zip(turns, turns[1:] + [(LEN, LEN)]) if s2 > e1]
    for j, name in enumerate(events):
        clip = event_clip(nd, name, rng); clip = fftconvolve(clip, rir_ev[j % len(rir_ev)])[:len(clip) + FS // 2] if rir_ev else clip
        free = [(a, b) for a, b in pauses if b - a > len(clip) + FS // 2]
        at = free[j % len(free)][0] + FS // 4 if free else int(rng.uniform(0.1, 0.9) * LEN)
        pk = np.max(np.abs(clip)) + 1e-9; clip = clip / pk * 4 * SPEECH_RMS                      # a door: peak about 2.5 times the speech's peak
        n = min(len(clip), LEN - at); mix[at:at + n] += clip[:n]; ev_spans.append((at, at + n))
    b, a = butter(2, 100 / (FS / 2), "high")
    mix = lfilter(b, a, mix + np.random.default_rng(draw).standard_normal(LEN) * 10)               # the phone: high-pass, its own hiss
    return np.clip(mix, -32767, 32767), heard, spans, ev_spans, near


def main():
    src, nd, out = sys.argv[1], sys.argv[2], sys.argv[3]; os.makedirs(out, exist_ok=True)
    speech = {f[:-4]: load(os.path.join(src, f)) for f in sorted(os.listdir(src)) if f.endswith(".raw")}
    jobs, meta = [], {}
    for scene in SCENES:
        for draw in range(3):
            mix, heard, spans, ev, near = build(scene, draw, speech, nd)
            base = os.path.join(out, f"{scene.replace(' ', '_')}_{draw}"); save(base + "_in.raw", mix)
            meta[(scene, draw)] = (heard, spans, ev, near)
            for vn, mode in VERSIONS: jobs.append(((scene, draw), vn, base + "_in.raw", mode, base + f"_{mode}.dred"))
    with ThreadPoolExecutor(4) as ex: outs = list(ex.map(lambda j: rp(j[3], j[2], j[4]), jobs))
    res = {}
    for (key, vn, *_), y in zip(jobs, outs):
        heard, spans, ev, near = meta[key]; ref = np.sum(heard, axis=0)
        z = shifted(y, align(ref, y), LEN).astype(float)
        talk = np.zeros(LEN, int)
        for sp in spans:
            for a, b in sp: talk[a:b] += 1
        sts, lv = [], []
        for i, sp in enumerate(spans):
            m = np.zeros(LEN, bool)
            for a, b in sp: m[a:b] = True
            m &= talk == 1                                                                       # this talker alone
            sts.append(stoi(heard[i][m], z[m], FS, extended=False) if m.sum() > FS else np.nan); lv.append(rms_db(z[m]))
        speech_db = rms_db(z[talk > 0])
        quiet = talk == 0
        for a, b in [s for sp in spans for s in sp]: quiet[b:b + int(0.3 * FS)] = False           # the room's echo after a turn
        for a, b in ev: quiet[a:b] = False
        quiet[:FS // 2] = False
        pause = rms_db(z[quiet]) - speech_db if quiet.sum() > FS // 4 else np.nan
        evdb = [max(rms_db(z[t:t + 640]) for t in range(a, b - 640, 160)) - speech_db for a, b in ev if b - a > 640]
        res.setdefault((key[0], vn), []).append((sts, [l - lv[near] for l in lv], pause, evdb))
    vn = [v for v, _ in VERSIONS]
    print("### Difficult places: STOI per talker, nearest first (mean of 3 draws); farthest talker's level below the nearest; pauses and doors/chairs relative to the speech (dB)\n")
    print("| Scene | Version | STOI per talker | Mean | Farthest below nearest | Pauses | Doors, chairs (loudest 40 ms) |\n|---|---|---|---|---|---|---|")
    for scene in SCENES:
        dists = SCENES[scene][2]; order = np.argsort(dists)
        for v in vn:
            r = res[(scene, v)]; st = np.nanmean([x[0] for x in r], axis=0); lvl = np.mean([x[1] for x in r], axis=0)
            ev = [e for x in r for e in x[3]]
            print(f"| {scene} | {v} | " + " / ".join(f"{st[i]:.3f}" for i in order) + f" | {np.nanmean(st):.3f} | {lvl[order[-1]]:.1f} | {np.nanmean([x[2] for x in r]):.1f} | "
                  + (f"{np.mean(ev):.1f}" if ev else "none") + " |")


if __name__ == "__main__":
    main()
