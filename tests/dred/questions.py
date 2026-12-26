#!/usr/bin/env python3
"""A quiet questioner after a main speaker (PLAN.md "Side track: a quiet questioner"): A speaks, B asks (15 dB quieter, or 3 m away in a
room), A answers, B asks again, A speaks; how loud and how clear B's questions come out of the recording path.

  python3 tests/dred/questions.py SPEECH_DIR NOISE_DIR OUT_DIR

NOISE_DIR: MS-SNSD noise_train (air conditioner in the room). VERSIONS="name=mode,..." picks the versions. Needs tests/dred/build.sh.
"""
import os, sys
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from scipy.signal import fftconvolve
from pystoi import stoi

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from run import align, shifted, pink, load, save  # noqa: E402
from noise import rp, rms_db, active  # noqa: E402
from scenes import room_rirs, noise_clip  # noqa: E402

FS = 16000
VERSIONS = [tuple(v.split("=")) for v in os.environ["VERSIONS"].split(",")] if os.environ.get("VERSIONS") else [("2.8", "old"), ("2.9.1", "tvm")]
ROOMS = ["quiet room", "noisy room", "meeting room, B 3 m away"]
PLAN = [("A", 12), ("-", 0.8), ("B", 2), ("-", 0.8), ("A", 8), ("-", 0.8), ("B", 1.2), ("-", 0.8), ("A", 6)]
LVL = 3000.0


def piece(src, sec, pos):
    n = int(sec * FS); x = np.resize(np.roll(src, -pos), n)
    return x / (np.sqrt((src ** 2).mean()) + 1e-9) * LVL, (pos + n) % len(src)


def turn_level(z, most=15.0):
    """Playback idea (reported only): with the whole decoded recording known, find the turns (sound 6 dB above the quietest tenth, gaps
    under 300 ms joined, pieces under 200 ms dropped) and raise each turn to the loudest turns' level, by at most `most` dB, 50 ms ramps."""
    f = 320; nf = len(z) // f; e = np.array([10 * np.log10(np.mean(z[i * f:(i + 1) * f] ** 2) + 1) for i in range(nf)])
    sp = e > np.percentile(e, 10) + 6; segs = []; i = 0
    while i < nf:
        if sp[i]:
            j = i
            while j < nf and (sp[j] or (j + 15 < nf and sp[j:j + 15].any())): j += 1
            if j - i >= 10: segs.append((i, j))
            i = j
        else: i += 1
    if not segs: return z
    lv = [np.percentile(e[a:b][sp[a:b]], 90) for a, b in segs]; top = np.median(sorted(lv)[len(lv) // 2:])
    g = np.zeros(nf)
    for (a, b), l in zip(segs, lv): g[a:b] = min(most, max(0.0, top - l))
    k = np.ones(5) / 5; g = np.convolve(np.convolve(g, k, "same"), k, "same")          # about 50 ms each way
    gs = np.interp(np.arange(len(z)), np.arange(nf) * f + f / 2, g)
    return np.clip(z * 10 ** (gs / 20), -32767, 32767)


def main():
    src, nd, out = sys.argv[1:4]; os.makedirs(out, exist_ok=True); rng = np.random.default_rng(3)
    names = sorted(f[:-4] for f in os.listdir(src) if f.endswith(".raw"))
    speech = {n: load(os.path.join(src, n + ".raw")) for n in names}
    jobs, meta = [], {}
    for i, an in enumerate(names):
        bn = names[(i + 1) % len(names)]
        n = int((2 + sum(s for _, s in PLAN)) * FS)
        a, b = np.zeros(n), np.zeros(n); spans = []; t = FS; pa = pb = 0
        for who, sec in PLAN:
            m = int(sec * FS)
            if who == "A": seg, pa = piece(speech[an], sec, pa); a[t:t + m] = seg
            if who == "B": seg, pb = piece(speech[bn], sec, pb); b[t:t + m] = seg
            spans.append((who, t, t + m)); t += m
        for r, room in enumerate(ROOMS):
            if r < 2:
                ah, bh = a, b * 10 ** (-15 / 20)
                nz = pink(n, rng); nz = nz / np.sqrt((nz ** 2).mean()) * LVL * 10 ** (-(30 if r == 0 else 20) / 20)
            else:
                mic = np.array([3.0, 1.33, 0.75]); rirs = room_rirs([6, 4, 3], 0.5, [mic + [0.7, 0, 0.45], mic + [-2.4, 1.8, 0.45]], mic)
                ah, bh = fftconvolve(a, rirs[0])[:n], fftconvolve(b, rirs[1])[:n]
                g = LVL / np.sqrt((ah[a != 0] ** 2).mean()); ah, bh = ah * g, bh * g
                nz = noise_clip(nd, "AirConditioner", n, rng) * LVL * 10 ** (-25 / 20)
            base = os.path.join(out, f"{an}_{r}"); save(base + "_in.raw", np.clip(ah + bh + nz, -32767, 32767))
            meta[(an, r)] = (ah, bh, spans)
            for vn, mode in VERSIONS: jobs.append(((an, r), vn, base + "_in.raw", mode, base + f"_{mode}.dred"))
    with ThreadPoolExecutor(4) as ex: outs = list(ex.map(lambda j: rp(j[3], j[2], j[4]), jobs))
    if os.environ.get("PLAYBACK") == "java":                # played as the player plays them: without and with the app's Leveller
        from level import lv
        with ThreadPoolExecutor(4) as ex:
            plain = list(ex.map(lambda y: lv(y.astype(float), False), outs)); levelled = list(ex.map(lambda y: lv(y.astype(float), True), outs))
        jobs = [(k, v + " played", *rest) for k, v, *rest in jobs] + [(k, v + " played, levelled", *rest) for k, v, *rest in jobs]; outs = plain + levelled
        VERSIONS[:] = [(v + " played", m) for v, m in VERSIONS] + [(v + " played, levelled", m) for v, m in VERSIONS]
    elif os.environ.get("PLAYBACK"):                        # each version again, levelled turn by turn at playback (the first Python sketch)
        jobs = jobs + [(k, v + " + level at playback", *rest) for k, v, *rest in jobs]; outs = outs + [turn_level(y.astype(float)) for y in outs]
        VERSIONS[:] = VERSIONS + [(v + " + level at playback", m) for v, m in VERSIONS]
    res = {}
    for (key, vn, *_), y in zip(jobs, outs):
        ah, bh, spans = meta[key]; ref = ah + bh; z = shifted(y, align(ref, y), len(ref)).astype(float)
        ma = np.zeros(len(z), bool)
        for who, s0, s1 in spans:
            if who == "A": ma[s0:s1] = True
        ma &= active(ah); adb = rms_db(z[ma]); row = []
        qs = [(s0, s1) for who, s0, s1 in spans if who == "B"]
        for s0, s1 in qs:
            mb = np.zeros(len(z), bool); mb[s0:s1] = True; mb &= active(bh)
            m5 = np.zeros(len(z), bool); m5[np.where(mb)[0][:FS // 2]] = True   # the first 0.5 s of its speech
            row += [adb - rms_db(z[mb]), adb - rms_db(z[m5])]
        bi = np.concatenate([np.arange(s0, s1) for s0, s1 in qs]); ai = np.where(ma)[0]
        row += [stoi(bh[bi], z[bi], FS, extended=False), stoi(ah[ai], z[ai], FS, extended=False)]
        quiet = np.zeros(len(z), bool)
        for who, s0, s1 in spans:
            if who == "-": quiet[s0 + int(0.3 * FS):s1] = True
        row.append(rms_db(z[quiet]) - adb)
        res.setdefault((key[1], vn), []).append(row)
    vn = [v for v, _ in VERSIONS]
    print(f"### A quiet questioner: B below A (dB) over each question / its first 0.5 s; STOI of B's questions and of A; pauses relative to A (dB); {len(names)} pairs\n")
    print("| Room | Version | Question 1 (2 s) | Question 2 (1.2 s) | STOI B | STOI A | Pauses |\n|---|---|---|---|---|---|---|")
    for r, room in enumerate(ROOMS):
        for v in vn:
            m = np.mean(res[(r, v)], axis=0)
            print(f"| {room} | {v} | {m[0]:.1f} / {m[1]:.1f} | {m[2]:.1f} / {m[3]:.1f} | {m[4]:.3f} | {m[5]:.3f} | {m[6]:.1f} |")


if __name__ == "__main__":
    main()
