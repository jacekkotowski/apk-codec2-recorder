#!/usr/bin/env python3
"""The noise filter and the meeting level, measured (PLAN.md "2.9 test: a cleaner noise filter").

  python3 tests/dred/noise.py SPEECH_DIR OTHER_DIR OUT_DIR [ROOM_NOISE.raw]

SPEECH_DIR: 16 kHz 16 bit mono .raw files (the talkers measured). OTHER_DIR: other talkers, mixed into babble. ROOM_NOISE: the owner's
room with nobody talking, 16 kHz 16 bit mono, optional. Needs tests/dred/build.sh, numpy, scipy, pystoi.
Each input goes through the app's recording path (tests/dred/RP.java: voice chain with the page's defaults, Denoise on, then DRED q9)
once for each version of the chain (-Ddn.mode: "old" is the 2.8 chain; letters t, v, m switch on 2.9's parts; VERSIONS="name=mode,..." to choose).
Prints STOI against the clean original, the pauses' level relative to the speech, and for the meeting the quiet talker's level.
"""
import os, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from pystoi import stoi

HERE = os.path.dirname(os.path.abspath(__file__))
FS = 16000
sys.path.insert(0, HERE)
from run import align, shifted, pink, load, save, wav  # noqa: E402
DRED = os.path.join(HERE, "dredtest")
VERSIONS = [tuple(v.split("=")) for v in os.environ["VERSIONS"].split(",")] if os.environ.get("VERSIONS") else [("today", "old"), ("2.9", "tvm")]


def rp(mode, inp, out):
    subprocess.run(["java", "-Ddn.mode=" + mode, "-Djava.library.path=" + os.path.join(HERE, "out"), "-cp", os.path.join(HERE, "out"),
                    "pl.dyktafon.RP", "9", "1", "0", str(FS), inp, out], check=True, capture_output=True)
    blocks = out + ".blocks"
    with open(out, "rb") as f, open(blocks, "wb") as o:
        f.seek(8); o.write(f.read())
    subprocess.run([DRED, "dec2", "50", blocks, out + ".raw"], check=True, capture_output=True)
    return load(out + ".raw")


def rp_va(mode, va, inp, log):
    """Voice activation on (page sensitivity 5, hold 1 s): returns one bool per 40 ms chunk, True where the chunk is coded (voice heard, or
    within the 400 ms before the recording opens again), shifted by the chain's delay (one chunk) to line up with the input."""
    subprocess.run(["java", "-Ddn.mode=" + mode, "-Ddn.va=" + va, "-Dva.log=" + log, "-Djava.library.path=" + os.path.join(HERE, "out"), "-cp",
                    os.path.join(HERE, "out"), "pl.dyktafon.RP", "9", "1", "1", str(FS), inp, log + ".dred"], check=True, capture_output=True)
    v = np.array([c == "1" for c in open(log).read()]); kept = v.copy()
    for i in range(len(v)):
        if v[i] and (i == 0 or not v[i - 1]): kept[max(0, i - 10):i] = True
    return np.concatenate([kept[1:], [kept[-1]]])


def chunks(mask, n):
    return np.array([mask[i * 640:(i + 1) * 640].any() for i in range(n)])


def rms_db(x):
    return 10 * np.log10((x.astype(float) ** 2).mean() + 1e-3)


def active(x, frame=320):
    """Frames of x (as a mask on samples) within 30 dB of its loudest frame: where the talker speaks."""
    n = len(x) // frame; e = np.array([(x[i * frame:(i + 1) * frame] ** 2).mean() for i in range(n)]) + 1e-3
    on = e > e.max() * 10 ** (-30 / 10); m = np.zeros(len(x), bool)
    for i in range(n):
        if on[i]: m[i * frame:(i + 1) * frame] = True
    return m


def babble(n, other, rng):
    streams = []
    for k in range(6):
        src = other[k % len(other)]; off = rng.integers(0, max(1, len(src) - 1))
        s = np.resize(np.roll(src, -off), n); s = s / (np.sqrt((s ** 2).mean()) + 1e-9); streams.append(s)
    return np.sum(streams, axis=0)


def scaled(noise, ref, snr):
    return noise * np.sqrt((ref ** 2).mean() / ((noise ** 2).mean() + 1e-9)) * 10 ** (-snr / 20)


def main():
    src, oth, out = sys.argv[1], sys.argv[2], sys.argv[3]; room = load(sys.argv[4]) if len(sys.argv) > 4 else None
    os.makedirs(out, exist_ok=True); rng = np.random.default_rng(5)
    names = sorted(f[:-4] for f in os.listdir(src) if f.endswith(".raw"))
    speech = {n: load(os.path.join(src, n + ".raw")) for n in names}
    other = [load(os.path.join(oth, f)) for f in sorted(os.listdir(oth)) if f.endswith(".raw")]
    pad = np.zeros(FS)
    cases = [("clean", None, 0), ("pink -10 dB", "pink", 10), ("white -5 dB", "white", 5)]
    if room is not None: cases.append(("room noise -5 dB", "room", 5))
    cases.append(("babble -5 dB (voices: reported only)", "babble", 5))
    jobs = []  # (key, input file, mode, output file)
    meta = {}
    for name in names:
        sp = speech[name]; clean = np.concatenate([pad, sp, pad])
        for cname, kind, snr in cases:
            if kind is None: x = clean + rng.standard_normal(len(clean)) * 3
            else:
                nz = {"pink": lambda: pink(len(clean), rng), "white": lambda: rng.standard_normal(len(clean)),
                      "room": lambda: np.resize(np.roll(room, -rng.integers(0, len(room))), len(clean)), "babble": lambda: babble(len(clean), other, rng)}[kind]()
                x = clean + scaled(nz, sp, snr)
            base = os.path.join(out, f"{name}_{cname.split()[0]}"); save(base + "_in.raw", np.clip(x, -32767, 32767))
            meta[(name, cname)] = clean
            for vname, mode in VERSIONS: jobs.append(((name, cname, vname), base + "_in.raw", mode, base + f"_{mode}.dred"))
    # the meeting: A, B 15 dB quieter, A; quiet room (pink 30 dB below A) and noisy room (20 dB below A)
    gap = np.zeros(FS // 2); meet = {}
    for (i, name), short in [(x, s) for x in enumerate(names) for s in (False, True)]:
        a, b = speech[name], speech[names[(i + 1) % len(names)]]
        a = a / np.sqrt((a ** 2).mean()) * 3000; b = b / np.sqrt((b ** 2).mean()) * 3000 * 10 ** (-15 / 20)
        h = len(a) // 2; parts = [pad, a[:h], gap, b, gap, a[h:], pad]
        if short: b = b[:int(2.5 * FS)]; parts = [pad, a[:h], gap, b, gap, a[h:], pad]
        mix = np.concatenate(parts); la = np.concatenate([pad, a[:h], gap, np.zeros(len(b)), gap, a[h:], pad]); lb = mix - la
        for room_name, snr in ((("short turn, " if short else "") + "quiet room", 30), (("short turn, " if short else "") + "noisy room", 20)):
            x = mix + scaled(pink(len(mix), rng), a, snr)
            base = os.path.join(out, f"meet_{name}_{room_name.replace(' ', '_').replace(',', '')}"); save(base + "_in.raw", np.clip(x, -32767, 32767))
            meet[(name, room_name)] = (mix, la, lb)
            for vname, mode in VERSIONS: jobs.append(((name, "meeting, " + room_name, vname), base + "_in.raw", mode, base + f"_{mode}.dred"))
    with ThreadPoolExecutor(4) as ex: outs = list(ex.map(lambda j: rp(j[2], j[1], j[3]), jobs))
    VA = [("today", "old", "or"), ("2.9", "tvm", "or")]   # 2.9 keeps voice activation by loudness (the voice check failed rule h, PLAN.md)
    vjobs = sorted({(j[1], key) for j in jobs for key in [(j[0][0], j[0][1])]}) if os.environ.get("NOVA") is None else []
    vruns = [(inp, key, vn, m, va) for inp, key in vjobs for vn, m, va in VA]
    with ThreadPoolExecutor(4) as ex: vouts = list(ex.map(lambda r: rp_va(r[3], r[4], r[0], r[0][:-7] + f"_va_{r[3]}_{r[4]}.log"), vruns))
    vres = {}
    for (inp, (name, cname), vn, m, va), kept in zip(vruns, vouts):
        if cname.startswith("meeting"):
            mix, la, lb = meet[(name, cname[9:])]; talk = [active(la) & (la != 0), active(lb) & (lb != 0)]
        else:
            clean = meta[(name, cname)]; talk = [active(clean)]
        n = min(len(kept), len(talk[0]) // 640); k = kept[:n]
        sp = [k[chunks(t, n)].mean() for t in talk]
        vres.setdefault((cname, vn), []).append((min(sp), k.mean()))
    res = {}
    for (key, _, mode, path), y in zip(jobs, outs):
        name, cname, vname = key
        if cname.startswith("meeting"):
            mix, la, lb = meet[(name, cname[9:])]
            lag = align(mix, y); z = shifted(y, lag, len(mix)).astype(float)
            ma, mb = active(la) & (np.abs(la) > 0), active(lb) & (np.abs(lb) > 0)
            sa = la != 0; sb = lb != 0  # the talkers' stretches
            st_a = stoi(la[sa], z[sa], FS, extended=False); st_b = stoi(lb[sb], z[sb], FS, extended=False)
            gap_db = rms_db(z[ma]) - rms_db(z[mb]); pause = rms_db(np.concatenate([z[FS // 4:3 * FS // 4], z[-3 * FS // 4:-FS // 4]])) - rms_db(z[ma])
            res.setdefault((cname, vname), []).append((st_a, st_b, gap_db, pause))
            if name == names[0]: wav(path[:-5] + ".wav", y)
        else:
            clean = meta[(name, cname)]
            lag = align(clean, y); z = shifted(y, lag, len(clean)).astype(float)
            st = stoi(clean, z, FS, extended=False); m = active(clean)
            pause = rms_db(np.concatenate([z[FS // 4:3 * FS // 4], z[-3 * FS // 4:-FS // 4]])) - rms_db(z[m])
            p0, p1 = rms_db(z[FS // 4:3 * FS // 4]) - rms_db(z[m]), rms_db(z[-3 * FS // 4:-FS // 4]) - rms_db(z[m])
            res.setdefault((cname, vname), []).append((st, pause, p0, p1))
            if name == names[0]: wav(path[:-5] + ".wav", y)
    vn = [v for v, _ in VERSIONS]
    print(f"### STOI against the clean original (pauses relative to the speech, dB), DRED q9, {len(names)} files\n")
    print("| Input | " + " | ".join(vn) + " |\n|---|" + "---|" * len(vn))
    for c in cases:
        print(f"| {c[0]} | " + " | ".join(f"{np.mean([r[0] for r in res[(c[0], v)]]):.3f} ({np.mean([r[1] for r in res[(c[0], v)]]):.1f})" for v in vn) + " |")
    print("\n### Pauses relative to the speech, dB: the second before the speech / the second after it\n")
    print("| Input | " + " | ".join(vn) + " |\n|---|" + "---|" * len(vn))
    for c in cases:
        print(f"| {c[0]} | " + " | ".join(f"{np.mean([r[2] for r in res[(c[0], v)]]):.1f} / {np.mean([r[3] for r in res[(c[0], v)]]):.1f}" for v in vn) + " |")
    if vres:
        print("\n### Voice activation on: speech kept (lowest file, of the talkers' frames) / time kept (mean)\n")
        print("| Input | " + " | ".join(v[0] for v in VA) + " |\n|---|" + "---|" * len(VA))
        for c in [c[0] for c in cases] + ["meeting, " + r for r in ("quiet room", "noisy room", "short turn, quiet room", "short turn, noisy room")]:
            print(f"| {c} | " + " | ".join(f"{100 * min(r[0] for r in vres[(c, v[0])]):.0f}% / {100 * np.mean([r[1] for r in vres[(c, v[0])]]):.0f}%" for v in VA) + " |")
    print("\n### Meeting: A, then B 15 dB quieter (short turn: 2.5 s, reported only), then A. STOI of A / of B, B's level below A (dB), pauses relative to A (dB)\n")
    print("| Room | " + " | ".join(vn) + " |\n|---|" + "---|" * len(vn))
    for room_name in ("quiet room", "noisy room", "short turn, quiet room", "short turn, noisy room"):
        k = "meeting, " + room_name
        print(f"| {room_name} | " + " | ".join("{:.3f} / {:.3f}, {:.1f}, {:.1f}".format(*np.mean(res[(k, v)], axis=0)) for v in vn) + " |")


if __name__ == "__main__":
    main()
