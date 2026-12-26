#!/usr/bin/env python3
"""Levelling at playback (PLAN.md "Levelling at playback"): 2.9.1 recordings played as the player plays them, with and without Leveller.

  python3 tests/dred/level.py SPEECH_DIR NOISE_DIR AMI_DIR MUSIC_DIR OUT_DIR

AMI_DIR: ES2002a and IS1009a, Array1-01, Mix-Headset and Headset-0..3 (groups.inf.ed.ac.uk, CC BY 4.0). MUSIC_DIR: 16 kHz .raw music.
The turns of a main speaker and a questioner: PLAYBACK=java python3 tests/dred/questions.py ... Needs tests/dred/build.sh.
"""
import os, sys, subprocess, tempfile
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from scipy.signal import fftconvolve
from pystoi import stoi

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from run import align, shifted, pink, load, save  # noqa: E402
from noise import rp, rms_db, active  # noqa: E402
from scenes import wav_load, room_rirs, noise_clip  # noqa: E402

FS = 16000


def lv(y, on):
    """y played block by block as the player does: with the Leveller (on) or without, then x2 through the limiter."""
    with tempfile.TemporaryDirectory() as d:
        save(os.path.join(d, "i.raw"), np.clip(y, -32767, 32767))
        subprocess.run(["java", f"-Dlev={1 if on else 0}", "-cp", os.path.join(HERE, "out"), "pl.dyktafon.LV", os.path.join(d, "i.raw"), os.path.join(d, "o.raw")], check=True, capture_output=True)
        return load(os.path.join(d, "o.raw")).astype(float)


def fdb(x, f=320):
    n = len(x) // f
    return 10 * np.log10((x[:n * f].reshape(n, f) ** 2).mean(axis=1) + 1)


def frames_to_samples(m, n, f=320):
    return np.repeat(m, f)[:n] if len(m) * f >= n else np.concatenate([np.repeat(m, f), np.zeros(n - len(m) * f, bool)])


def ami(ad, out):
    rows = []
    for mt, starts in (("ES2002a", [2, 6, 10, 14]), ("IS1009a", [1, 4, 7, 10])):
        arr, mix = wav_load(os.path.join(ad, mt + ".Array1-01.wav")), wav_load(os.path.join(ad, mt + ".Mix-Headset.wav"))
        hs = [wav_load(os.path.join(ad, f"{mt}.Headset-{k}.wav")) for k in range(4)]
        for st in starts:
            a, n = st * 60 * FS, 3 * 60 * FS; ref = mix[a:a + n]
            raw = arr[a:a + n + FS]; tab = shifted(raw, align(ref, raw), n).astype(float)
            base = os.path.join(out, f"ami_{mt}_{st}"); save(base + "_in.raw", tab)
            y = rp("tvm", base + "_in.raw", base + "_tvm.dred").astype(float)
            sh = align(ref, y)
            E = np.array([fdb(h[a:a + n]) for h in hs]); q = np.percentile(E, 10, axis=1)[:, None]
            own = [(E[k] >= np.delete(E, k, axis=0).max(axis=0) + 10) & (E[k] >= q[k] + 15) for k in range(4)]
            speaking = (E >= q + 10).any(axis=0); quiet = ~speaking
            for k in range(1, 16): quiet[k:] &= ~speaking[:-k]                     # 300 ms after speech is echo
            r = []
            for on in (False, True):
                z = shifted(lv(y, on), sh, n).astype(float)
                lv_p = [rms_db(z[frames_to_samples(o, n)]) for o in own if o.sum() >= 150]
                sp = frames_to_samples(speaking, n)
                r.append((max(lv_p) - min(lv_p) if len(lv_p) > 1 else np.nan, len(lv_p), stoi(ref, z, FS, extended=False),
                          rms_db(z[frames_to_samples(quiet, n)]) - rms_db(z[sp])))
            rows.append((f"{mt} min {st}", r))
    print("### Real meetings (AMI table microphone, 3 min pieces): spread loudest - quietest person (dB, persons with 3 s or more of their own), STOI against the headsets, pauses relative to the speech (dB)\n")
    print("| Piece | Persons | Spread without / with | STOI without / with | Pauses without / with |\n|---|---|---|---|---|")
    for name, (a0, a1) in rows:
        print(f"| {name} | {a0[1]} | {a0[0]:.1f} / {a1[0]:.1f} | {a0[2]:.3f} / {a1[2]:.3f} | {a0[3]:.1f} / {a1[3]:.1f} |")
    m = np.nanmean([[a0[0], a1[0], a0[2], a1[2], a0[3], a1[3]] for _, (a0, a1) in rows], axis=0)
    print(f"| mean | | {m[0]:.1f} / {m[1]:.1f} | {m[2]:.3f} / {m[3]:.3f} | {m[4]:.1f} / {m[5]:.1f} |\n")


def harm(src, nd, md, out):
    rng = np.random.default_rng(9); names = sorted(f[:-4] for f in os.listdir(src) if f.endswith(".raw"))
    speech = {nm: load(os.path.join(src, nm + ".raw")).astype(float) for nm in names}
    music = {f[:-4]: load(os.path.join(md, f)).astype(float) for f in sorted(os.listdir(md)) if f.endswith(".raw")}
    cases = []
    for nm in names:                                         # (a) dictation: one talker, quiet room
        s = speech[nm] / np.sqrt((speech[nm] ** 2).mean()) * 3000; s = np.concatenate([np.zeros(FS), s, np.zeros(FS)])
        nz = pink(len(s), rng); nz = nz / np.sqrt((nz ** 2).mean()) * 3000 * 10 ** (-30 / 20)
        cases.append(("dictation", nm, s, s + nz, None))
    mic = np.array([6.0, 2.67, 0.75]); rir = room_rirs([12, 8, 4], 1.0, [mic + [4.0, 0, 0.45]], mic)[0]
    for nm in names:                                         # (b) lecture: one talker 4 m away in the hall, 30 s
        s = np.resize(speech[nm], 30 * FS); s = fftconvolve(s, rir)[:30 * FS]; s = s / np.sqrt((s[active(s)] ** 2).mean()) * 3000
        s = np.concatenate([np.zeros(FS), s, np.zeros(FS)]); nz = noise_clip(nd, "AirConditioner", len(s), rng) * 3000 * 10 ** (-25 / 20)
        cases.append(("lecture", nm, s, s + nz, None))
    for mn, mu in music.items():                             # (c) music 15 dB under the speech, 5 s of it alone first
        for nm in names:
            s = speech[nm] / np.sqrt((speech[nm][active(speech[nm])] ** 2).mean()) * 3000; s = np.concatenate([np.zeros(5 * FS), s, np.zeros(FS)])
            m = np.resize(np.roll(mu, -rng.integers(0, len(mu))), len(s)); m = m / np.sqrt((m ** 2).mean()) * 3000 * 10 ** (-15 / 20)
            cases.append((f"music: {mn}", nm, s, s + m, m))
    jobs = []
    for i, (kind, nm, s, x, m) in enumerate(cases):
        base = os.path.join(out, f"harm_{i}"); save(base + "_in.raw", np.clip(x, -32767, 32767)); jobs.append(base)
    with ThreadPoolExecutor(4) as ex: ys = list(ex.map(lambda b: rp("tvm", b + "_in.raw", b + "_tvm.dred").astype(float), jobs))
    res = {}
    for (kind, nm, s, x, m), y in zip(cases, ys):
        sh = align(s, y); act = active(s); r = []
        for on in (False, True):
            z = shifted(lv(y, on), sh, len(s)).astype(float); sdb = rms_db(z[act])
            if m is None:
                quiet = ~act; quiet[:FS // 4] = False
                for k in range(1, int(0.3 * FS), 160): quiet[k:] &= ~act[:-k]
                r.append((stoi(s, z, FS, extended=False), rms_db(z[quiet]) - sdb))
            else:
                intro = np.zeros(len(s), bool); intro[FS // 2:int(4.5 * FS)] = True
                r.append((stoi(s[5 * FS:], z[5 * FS:], FS, extended=False), rms_db(z[intro]) - sdb))
        res.setdefault(kind, []).append(r)
    print("### No harm: STOI without / with the leveller; pauses (dictation, lecture) or the music alone (music) relative to the speech, dB, without / with\n")
    print("| Recording | Cases | STOI | Pauses or music alone |\n|---|---|---|---|")
    for kind, rs in res.items():
        a = np.array(rs)
        print(f"| {kind} | {len(rs)} | {a[:, 0, 0].mean():.3f} / {a[:, 1, 0].mean():.3f} (worst change {np.min(a[:, 1, 0] - a[:, 0, 0]):+.3f}) | {a[:, 0, 1].mean():.1f} / {a[:, 1, 1].mean():.1f} (largest rise {np.max(a[:, 1, 1] - a[:, 0, 1]):+.1f}) |")


if __name__ == "__main__":
    src, nd, ad, md, out = sys.argv[1:6]; os.makedirs(out, exist_ok=True)
    harm(src, nd, md, out)
    if all(os.path.exists(os.path.join(ad, f"{m}.Headset-{k}.wav")) and os.path.getsize(os.path.join(ad, f"{m}.Headset-{k}.wav")) > 10 ** 6 for m in ("ES2002a", "IS1009a") for k in range(4)):
        ami(ad, out)
    else:
        print("AMI headsets missing: real meetings not measured")
