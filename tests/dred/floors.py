#!/usr/bin/env python3
"""Noise floors that differ from place to place (PLAN.md "Next for 2.9: noise floors"): the 2.8 and 2.9 chains at many noise levels,
and with noise that jumps from quiet to loud and back in the middle of a recording.

  python3 tests/dred/floors.py SPEECH_DIR OTHER_DIR OUT_DIR [ROOM_NOISE.raw]

Same inputs and recording path as tests/dred/noise.py (page defaults, Denoise on, DRED q9). ROOM_NOISE (16 kHz 16 bit mono, the owner's room
with nobody talking) is added as another noise when given.
"""
import os, sys
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from pystoi import stoi

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from run import align, shifted, pink, load, save  # noqa: E402
from noise import rp, rms_db, active, babble, scaled  # noqa: E402

FS = 16000
VERSIONS = [tuple(v.split("=")) for v in os.environ["VERSIONS"].split(",")] if os.environ.get("VERSIONS") else [("2.8", "old"), ("2.9", "tvm")]
LEVELS = [0, 5, 10, 20, 30]


def fan(n, rng):
    """A fan: a deep roar (brown noise, high-passed at 20 Hz) with a blade tone at 230 Hz and its double, 10 dB below the roar."""
    b = np.cumsum(rng.standard_normal(n)); b -= np.convolve(b, np.ones(800) / 800, mode="same")
    b /= np.sqrt((b ** 2).mean()); t = np.arange(n) / FS
    tone = np.sin(2 * np.pi * 230 * t) + 0.5 * np.sin(2 * np.pi * 460 * t + 1)
    return b + tone / np.sqrt((tone ** 2).mean()) * 10 ** (-10 / 20)


def main():
    src, oth, out = sys.argv[1], sys.argv[2], sys.argv[3]; room = load(sys.argv[4]) if len(sys.argv) > 4 else None
    os.makedirs(out, exist_ok=True); rng = np.random.default_rng(11)
    names = sorted(f[:-4] for f in os.listdir(src) if f.endswith(".raw"))
    speech = {n: load(os.path.join(src, n + ".raw")) for n in names}
    other = [load(os.path.join(oth, f)) for f in sorted(os.listdir(oth)) if f.endswith(".raw")]
    kinds = ["pink", "white", "fan", "babble"] + (["room"] if room is not None else [])

    def make(kind, n):
        return {"pink": lambda: pink(n, rng), "white": lambda: rng.standard_normal(n), "fan": lambda: fan(n, rng),
                "babble": lambda: babble(n, other, rng), "room": lambda: np.resize(np.roll(room, -rng.integers(0, len(room))), n)}[kind]()

    pad = np.zeros(FS); jobs = []; meta = {}
    for name in names:                                   # levels
        sp = speech[name]; clean = np.concatenate([pad, sp, pad])
        for kind in kinds:
            nz = make(kind, len(clean))
            for snr in LEVELS:
                base = os.path.join(out, f"{name}_{kind}_{snr}"); save(base + "_in.raw", np.clip(clean + scaled(nz, sp, snr), -32767, 32767))
                meta[("lv", name, kind, snr)] = clean
                for vn, mode in VERSIONS: jobs.append((("lv", name, kind, snr), vn, base + "_in.raw", mode, base + f"_{mode}.dred"))
    seg = {}
    for name in names:                                   # changing noise
        sp = speech[name]; h = len(sp) // 2; p15 = int(1.5 * FS)
        parts = [pad, sp[:h], np.zeros(p15), sp[h:], np.zeros(p15), sp[:h], pad]
        clean = np.concatenate(parts); edges = np.cumsum([0] + [len(p) for p in parts])
        loud = np.zeros(len(clean)); loud[edges[2]:edges[4]] = 1          # loud from the first change to the second
        for kind in ("pink", "fan", "babble") + (("room",) if room is not None else ()):
            nz = scaled(make(kind, len(clean)), sp, 0) * np.where(loud > 0, 10 ** (-5 / 20), 10 ** (-30 / 20))
            base = os.path.join(out, f"chg_{name}_{kind}"); save(base + "_in.raw", np.clip(clean + nz, -32767, 32767))
            meta[("chg", name, kind)] = clean; seg[("chg", name, kind)] = edges
            for vn, mode in VERSIONS: jobs.append((("chg", name, kind), vn, base + "_in.raw", mode, base + f"_{mode}.dred"))
    with ThreadPoolExecutor(4) as ex: outs = list(ex.map(lambda j: rp(j[3], j[2], j[4]), jobs))
    res = {}
    for (key, vn, _, _, _), y in zip(jobs, outs):
        clean = meta[key]; z = shifted(y, align(clean, y), len(clean)).astype(float); m = active(clean)
        sdb = rms_db(z[m])
        if key[0] == "lv":
            st = stoi(clean, z, FS, extended=False)
            pause = rms_db(np.concatenate([z[FS // 4:3 * FS // 4], z[-3 * FS // 4:-FS // 4]])) - sdb
            res.setdefault(("lv", key[2], key[3], vn), []).append((st, pause))
        else:
            e = seg[key]; q = int(0.75 * FS); r = []
            for gap, after in ((2, 3), (4, 5)):          # the pause after each change, then the speech after it
                g0 = e[gap]; sa, sb = e[after], e[after + 1]
                r += [rms_db(z[g0:g0 + q]) - sdb, rms_db(z[g0 + q:g0 + 2 * q]) - sdb, stoi(clean[sa:sb], z[sa:sb], FS, extended=False)]
            res.setdefault(("chg", key[2], vn), []).append(r)
    vn = [v for v, _ in VERSIONS]
    print(f"### Levels: STOI (pauses relative to the speech, dB), {len(names)} files, DRED q9\n")
    print("| Noise | Speech above noise | " + " | ".join(vn) + " |\n|---|---|" + "---|" * len(vn))
    for kind in kinds:
        for snr in LEVELS:
            print(f"| {kind}{' (voices: reported only)' if kind == 'babble' else ''} | {snr} dB | " + " | ".join(
                f"{np.mean([r[0] for r in res[('lv', kind, snr, v)]]):.3f} ({np.mean([r[1] for r in res[('lv', kind, snr, v)]]):.1f})" for v in vn) + " |")
    print("\n### Changing noise: pause after the jump to loud (0 to 0.75 s / 0.75 to 1.5 s, dB below the speech), STOI of the speech in the loud noise; "
          "the same after the drop back to quiet\n")
    print("| Noise | Version | Up: pause first / second half | Up: STOI | Down: pause first / second half | Down: STOI |\n|---|---|---|---|---|---|")
    for kind in ("pink", "fan", "babble") + (("room",) if room is not None else ()):
        for v in vn:
            a = np.mean(res[("chg", kind, v)], axis=0)
            print(f"| {kind} | {v} | {a[0]:.1f} / {a[1]:.1f} | {a[2]:.3f} | {a[3]:.1f} / {a[4]:.1f} | {a[5]:.3f} |")


if __name__ == "__main__":
    main()
