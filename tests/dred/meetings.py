#!/usr/bin/env python3
"""Real meetings (PLAN.md "Real meetings"): AMI table microphone through the 2.8 and 2.9 chains, as recorded and with noise added.

  python3 tests/dred/meetings.py AMI_DIR NOISE_DIR OUT_DIR

AMI_DIR holds MEETING.Array1-01.wav and MEETING.Mix-Headset.wav for ES2002a and IS1009a (groups.inf.ed.ac.uk/ami/AMICorpusMirror/amicorpus/
MEETING/audio/, CC BY 4.0). NOISE_DIR: MS-SNSD noise_train. Needs tests/dred/build.sh.
"""
import os, sys
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from pystoi import stoi

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from run import align, shifted, save  # noqa: E402
from noise import rp, rms_db  # noqa: E402
from scenes import wav_load, noise_clip  # noqa: E402

FS = 16000
VERSIONS = [tuple(v.split("=")) for v in os.environ["VERSIONS"].split(",")] if os.environ.get("VERSIONS") else [("2.8", "old"), ("2.9", "tvm")]
MEETINGS = ["ES2002a", "IS1009a"]
STARTS = [2, 7, 12]
CONDS = ["as recorded", "cafe 10 dB below", "vacuum cleaner 5 dB below, middle 20 s"]


def env_db(x, win=FS // 10):
    return 10 * np.log10(np.convolve(x ** 2, np.ones(win) / win, mode="same") + 1)


def main():
    ad, nd, out = sys.argv[1:4]; os.makedirs(out, exist_ok=True); rng = np.random.default_rng(5)
    jobs, meta = [], {}
    for mt in MEETINGS:
        arr, hs = wav_load(os.path.join(ad, mt + ".Array1-01.wav")), wav_load(os.path.join(ad, mt + ".Mix-Headset.wav"))
        for st in STARTS:
            a = st * 60 * FS; ref = hs[a:a + 60 * FS]
            raw = arr[a:a + 61 * FS]; lag = align(ref, raw)                           # the table microphone, aligned to the headsets (10 to 20 ms apart)
            tab = shifted(raw, lag, 60 * FS).astype(float)
            e = env_db(ref); thr = np.percentile(e, 95) - 35
            quiet = e < thr; speech = ~quiet
            run = np.zeros(len(quiet), bool); i = 0                                  # pauses: at least 0.5 s below the threshold
            while i < len(quiet):
                if quiet[i]:
                    j = i
                    while j < len(quiet) and quiet[j]: j += 1
                    if j - i >= FS // 2: run[i + FS // 10:j - FS // 10] = True
                    i = j
                else: i += 1
            sp_rms = np.sqrt((tab[speech] ** 2).mean())
            for c, cond in enumerate(CONDS):
                x = tab.copy()
                if c == 1: x += noise_clip(nd, "Cafe", len(x), rng) * sp_rms * 10 ** (-10 / 20)
                if c == 2:
                    v = np.zeros(len(x)); v[20 * FS:40 * FS] = noise_clip(nd, "VacuumCleaner", 20 * FS, rng); r = FS // 4
                    v[20 * FS:20 * FS + r] *= np.linspace(0, 1, r); v[40 * FS - r:40 * FS] *= np.linspace(1, 0, r)
                    x += v * sp_rms * 10 ** (-5 / 20)
                base = os.path.join(out, f"{mt}_{st}_{c}"); save(base + "_in.raw", np.clip(x, -32767, 32767))
                meta[(mt, st, c)] = (ref, speech, run)
                for vn, mode in VERSIONS: jobs.append(((mt, st, c), vn, base + "_in.raw", mode, base + f"_{mode}.dred"))
    with ThreadPoolExecutor(4) as ex: outs = list(ex.map(lambda j: rp(j[3], j[2], j[4]), jobs))
    res = {}
    for (key, vn, *_), y in zip(jobs, outs):
        ref, speech, run = meta[key]; z = shifted(y, align(ref, y), len(ref)).astype(float)
        sdb = rms_db(z[speech]); secs = [rms_db(z[i:i + FS][speech[i:i + FS]]) for i in range(0, len(z) - FS, FS) if speech[i:i + FS].mean() > 0.6]
        res.setdefault((key[2], vn), []).append((stoi(ref, z, FS, extended=False), rms_db(z[run]) - sdb if run.sum() > FS // 4 else np.nan,
                                                 np.percentile(secs, 90) - np.percentile(secs, 10)))
    vn = [v for v, _ in VERSIONS]
    print(f"### Real meetings (AMI, table microphone, {len(MEETINGS) * len(STARTS)} pieces of 60 s): STOI against the headsets; pauses relative to the speech (dB); spread of speech seconds, 90th - 10th percentile (dB)\n")
    print("| Condition | Version | STOI | Pauses | Spread |\n|---|---|---|---|---|")
    for c, cond in enumerate(CONDS):
        for v in vn:
            r = np.array(res[(c, v)], float)
            print(f"| {cond} | {v} | {r[:, 0].mean():.3f} | {np.nanmean(r[:, 1]):.1f} | {r[:, 2].mean():.1f} |")


if __name__ == "__main__":
    main()
