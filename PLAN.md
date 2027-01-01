# Codec2 Recorder plan

Last updated: 2026-12-26 (2.9 next steps: noise floors by place; Whisper transcription plan)

## Start here

## Files by radio: a shared library now exists (2026-12-26)

- FlatRaster 0.60 sends and receives files by radio itself, on a library of its own: `apk-codec2flatraster`, folder `radiofile/` (README there: use, figures, rules on the air). It holds this app's `Fountain` and file frames, so its Medium, Robust and Very robust are this app's Fast, Robust and Very robust: both ways checked on a computer. New there: a faster mode of our own (1640 bit/s for 951, 2.4 kHz wide, as good or better from about 7 dB up) and a receiver that listens for all speeds at once.
- **This app is unchanged.** Once the library has run between two phones (the owner's table test), move this app's Files tab onto it, so that there is one copy; then it gets the fast mode too.
- **Correction to every shortwave ("HF fading") figure below:** `tests/radio/chan.py --fade` makes the signal 2.9 dB stronger than the SNR it states (measured; it divides by the square root of 2 where 2 is right). So "SNR 5 dB" with fading was really about 8 dB, 10 was 13, 0 was 3. Comparisons between modes under the same label still hold. The script is left as it was, so that the old figures can be repeated; `radiofile/test/chan.py` has it right.

## 2.9 test: a cleaner noise filter (2026-12-22)

The owner (on FlatRaster, then "We may test it first on the other app that records only voice"): "If there is noise in the room... can we make the filtering part clean the sound better before it is compressed? multi-band weighting, a globally optimal tracker, and a noise-rejection check?" Today's `Denoiser`: 257 bands of 31 Hz, noise from minimum statistics (the lowest smoothed power in about 2 s, times 2.5), decision-directed Wiener gain, floor 0.18 (0.29 above 2 kHz), close slowly. In 2.7 it gained about 0.02 STOI in pink and white noise and never hurt (stage 9 table below).

Planned, each switchable for the measurement (`-Ddn.mode=`):

1. **Noise tracker by speech presence** ("tracker"): each 16 ms and each band, the probability that speech is present (a fixed a-priori speech-to-noise ratio of 15 dB), and the noise learnt from the frame weighted by its absence (the MMSE noise tracker of Gerkmann and Hendriks, 2012; stagnation guard). It follows changing noise within a fraction of a second, where the minimum takes up to 2 s and is biased by a fixed factor. The measured noise sample, if any, starts it.
2. **Bands weighted by speech importance** ("weight"): the gain's floor and its strength by band, after the speech intelligibility index's band importance: cut harder below 300 Hz and above 5 kHz, gentler in 1 to 4 kHz, where consonants carry understanding.
3. **Noise rejection** ("reject"): the gain in each band moves between the Wiener gain and the floor by the speech probability (gain = Wiener^p x floor^(1-p)), so bands and stretches judged as noise only go down to the floor and speech keeps the Wiener gain.

Then the owner: "If other people speak in the background I want them recorded. Adaptive amplification if speech detected in the background. Like in the meeting." So voices are not noise: the filter must remove only sound that is not speech (fans, hum, hiss, clatter), and a quieter, more distant voice must be raised. Added:

4. **Speech check** ("voice"): a stretch counts as speech only if it has the voice's pitch harmonics: each 16 ms, the autocorrelation of the cleaned sound (from its spectrum, no extra FFT) at lags of 2.5 to 16 ms (pitch 60 to 400 Hz) against its zero lag. A fan, hiss or a slammed door has no such peak; a voice near or far has.
5. **Meeting level** ("meeting"): when the speech check finds a voice, the gate opens and the automatic level rises towards it (faster than today's 0.04 a frame, whatever its loudness), so a quiet voice is brought up; sound that is not speech never raises the level. The fast fall on peaks, the limiter and the 36 dB most gain stay.

**Rule set before measuring** (`tests/dred/noise.py`: the app's recording path with its default settings and DRED q9, 8 English files from `drowe67/radae` `wav/`, one second of background before and after; noises that are not speech: pink at 10 dB, white at 5 dB below the speech, the owner's room noise at 5 dB once recorded; clean as the control; a meeting: talker A, then talker B 15 dB quieter (far away), then A again, in a quiet room (pink 30 dB below A) and in a noisy one (pink 20 dB below A, so B only 5 dB above it); babble of 6 talkers at 5 dB, reported only, since these are voices the owner wants kept). The new chain is kept if, against today's: (a) STOI at least 0.02 higher on average over the noisy inputs, (b) no noisy input loses more than 0.01, (c) clean speech loses at most 0.005, (d) the pauses at least 3 dB quieter relative to the speech on average over the noisy inputs; and in the meeting: (e) talker B comes out at most 6 dB below A (15 dB at the microphone), (f) B's STOI (against B alone) not lower than today's by more than 0.01, A's not lower by more than 0.01, (g) the meeting's pauses not more than 3 dB louder relative to A. Each part alone is reported; a part that does not help is left out. Then the owner: "Option. Delete pauses, silences." The Recorder has that already as Voice activation (only stretches with sound are coded, with 400 ms before each); today it decides by loudness against the background. 6. **Voice activation by the voice check** ("va"): a voice heard by the pitch check also keeps the recording going, for the hold set on the page (variant "or"), or only a voice does (variant "voice"). **Rule set before measuring** (same inputs, Voice activation on with the page's sensitivity 5 and hold 1 s): (h) of the frames where a talker speaks (A and B in the meeting, the talker in the noises), at least 98% are kept, in every input; (i) of the whole time, no more is kept than today on the noisy inputs. The variant that keeps less time while meeting (h) is taken; if neither meets (h), Voice activation stays as it is. 

**Result** (`tests/dred/noise.py`, 8 files; the owner's room noise not yet in, to be added when recorded). Steps on the way, measured on all 8 files: (1) the five parts cumulative: the noise parts (tracker, weighting, rejection) changed STOI by at most 0.01 and the pauses by 1 to 2 dB; the meeting level as first written (rise 0.12 a frame on any voiced frame) **lost** 0.03 to 0.10 STOI (one file): it pumped, rising on a talker's own quiet syllables. (2) Added a hang as in a radio's AGC (the owner, meanwhile: "Like in radios you have AGC but with speech detection and if there is no loud speech you adapt to the next loud"): after a peak pulls the level down it holds 1 s, and it rises only on a frame voiced now. That gave the gains below, also on clean speech (today's automatic level costs 0.08 STOI on clean speech, stage 9 table; the hang takes most of that back). (3) Rule (d) first failed (pauses 0.5 dB louder): the second before the speech was 15 to 20 dB louder than the second after it in every version, because the level control starts every recording 12 dB above where it settles. Starting the gate closed did not help and cost 0.01; starting the level at 0 dB (it rises on the first voice) passed. (4) Leaving each part out of the full chain: without the tracker clean -0.014, white -0.013 and the far talker in a noisy room 4.4 dB down instead of 2.2: kept; without the band weighting pink +0.002, white -0.007, babble +0.014 (it cuts background voices): **left out**; without the rejection pink +0.006, white +0.004: **left out**. Gate opened by loudness or a voice (0.748 pink) beat loudness alone (0.739) and a voice alone (0.736): kept. (5) A bug in one run (a comment hid the gate's closing branch, so the gate never closed) was found because today's column changed; fixed, all runs above are without it.

The 2.9 chain (tracker, voice check, meeting level with hang, level starting at 0 dB, gate opened by a voice too) against today:

| Input | STOI today | STOI 2.9 | Pauses today / 2.9 (dB below the speech) |
|---|---|---|---|
| Clean | 0.741 | 0.805 | 55 / 69 |
| Pink 10 dB below | 0.714 | 0.750 | 18 / 28 |
| White 5 dB below | 0.651 | 0.679 | 5 / 15 |
| Babble of 6 talkers 5 dB below (voices, kept) | 0.634 | 0.648 | 10 / 16 |

| Meeting (B 15 dB quieter than A) | A today / 2.9 | B today / 2.9 | B below A, 2.9 | Pauses below A, today / 2.9 |
|---|---|---|---|---|
| Quiet room | 0.746 / 0.793 | 0.737 / 0.773 | 0.4 dB | 38 / 48 |
| Noisy room | 0.742 / 0.779 | 0.674 / 0.699 | 2.0 dB | 28 / 39 |
| Short turn (2.5 s), quiet | 0.745 / 0.793 | 0.746 / 0.761 | 0.1 dB | 39 / 48 |
| Short turn, noisy | 0.741 / 0.782 | 0.680 / 0.705 | 4.7 dB | 29 / 39 |

By the rule: (a) +0.032 on the noisy inputs (0.02 asked), (b) none loses, (c) clean +0.064, (d) pauses 10 dB quieter (3 asked), (e) B at most 2.0 dB below A (6 allowed), (f) B and A both higher, (g) meeting pauses 10 dB quieter: **kept**. Today's automatic level already brings a far talker up over a turn of 2.5 s or more (B 0 to 1 dB below A today), so the meeting gain is in clarity and quiet pauses, not in B's level.

Voice activation (6): **rule (h) failed for every variant, so it stays as it is.** Speech kept (lowest file) / time kept: white noise today 35% / 46%, loudness or voice 44% / 60%, voice only 0% / 36%; meeting in a noisy room 65% / 86%, 90% / 92%, 47% / 82%; quiet inputs 98 to 100% for all. Found on the way: **today's voice activation drops much of the speech in loud noise** (a third of a far talker in the noisy meeting); with a voice it drops less but still too much. Not to be used in noisy rooms until a better detector is measured. The test speech has few pauses, so the time a pause-free recording saves is not measured here.

Not done: the owner's room noise (SAVE TEST CLIP in the TEST tab, 30 s, nobody talking); listening on the phone. The chain ran 58 times faster than real time with the coder on this computer (the voice check adds one 512-point transform each 16 ms). FlatRaster has a copy of this code (`src/pl/dyktafon`). The owner: "I like it. Use it on our video app too" (2026-12-22): FlatRaster 0.50 has `Denoiser.java` and `VoiceChain.java` from 2.9, unchanged. **Released as 2.9.1 on 2026-12-26** (`dist/Codec2Recorder-2.9.1.apk`, installs over 2.8.2; the owner: "I trust you. Finalize this version"; 2.9 plus the rise cap, "Fix for the door" below; the same code as the 2.9.1 test build): **not run on a phone.** FlatRaster 0.50.1 has the 2.9.1 `VoiceChain.java`. The same voice files are in FlatRaster 0.50.1 (already) and, from 2026-12-26, in Little Kanban 0.8.0-beta2 (`apk-kanban`, its `VoiceChain` copied again; pre-release made by its CI, PC tests pass, not run on a phone).

**Next for 2.9: noise floors that differ from place to place** (the owner, 2026-12-26: "This will be difficult. Noise floors will differ from place to place."). The 2.9 filter has no fixed noise floor: it relearns the noise every 16 ms in each band from the moments where speech is unlikely, and follows a change within a fraction of a second (the 2.8 minimum tracker took up to 2 s). Fixed are only the gate's depth (12 dB), the gain floor and the voice check's pitch threshold. `tests/dred/noise.py` so far uses one level per noise. To add, with a rule set before measuring: (1) each noise at several levels, from very quiet to very loud (speech 0, 5, 10, 20 and 30 dB above it); (2) noise that changes in the middle of a recording (quiet room, then a loud fan or market babble, then quiet again), measuring STOI and the pauses in the second after each change, against 2.8; (3) the owner's room noise when recorded (TEST tab, SAVE TEST CLIP, 30 s, nobody talking), and more places later.

**Rule set before measuring (2026-12-26)**, `tests/dred/floors.py`, the recording path with the page's defaults and DRED q9, 2.8 chain against 2.9, the same 8 English files. Noises: pink, white, a fan (deep roar, brown noise, with a blade tone at 230 and 460 Hz) and babble of 6 talkers (voices: reported only, no rule). **Levels:** speech 0, 5, 10, 20 and 30 dB above each noise. (a) At every level and noise (babble apart), 2.9's STOI (mean of the 8 files) not lower than 2.8's by more than 0.01, and higher on average over them all; (b) at every level, the pauses (the second before and the second after the speech) not louder than 2.8's relative to the speech by more than 1 dB. **Changing noise:** each file, in turn: 1 s of quiet noise (30 dB below the speech), the first half of the speech, then the noise jumps to loud (5 dB below the speech) with 1.5 s of noise alone, the second half of the speech in the loud noise, then the noise drops back to quiet with 1.5 s of noise alone, and the first half again in the quiet; for pink, the fan and babble (babble reported only). (c) In the second half of each 1.5 s pause after a change (0.75 to 1.5 s after it, where a filter that follows has caught up), 2.9 at least 3 dB quieter than 2.8 relative to the speech, on average over pink and the fan; (d) STOI of the speech after each change (loud, then quiet again) not lower than 2.8's by more than 0.01. Reported too: the pause's first half (0 to 0.75 s), to show how fast each follows.

**Difficult places, as a phone would record them (rule set 2026-12-26, before measuring).** The owner: "I do not have them [room clips]. Imitate or use recordings of meetings as if they were recorded by phone. Do research, imagine difficult conditions." No meeting corpus is reachable from the cloud session (AMI, ICSI, CHiME and OpenSLR hosts are blocked), so `tests/dred/scenes.py` builds the scenes: the 8 talkers take turns (4 to 8 s each, a little overlap, pauses of 1 to 2 s) in a room simulated by the image method (`pyroomacoustics`, walls set for the room's reverberation time), heard by a phone lying on the table (100 Hz high-pass, the microphone's own hiss); the noises are real recordings from Microsoft's MS-SNSD set (GitHub, 16 kHz), steady ones added at a set level and short ones (doors, chairs, dishes) placed in the room. Six scenes, three talker draws each: (1) meeting room 6 x 4 m, reverberation 0.5 s, three talkers at 0.7, 1.8 and 3.2 m, air conditioner 25 dB below the nearest, typing, a squeaky chair, two doors shutting; (2) lecture hall 12 x 8 m, 1.0 s, talkers at 1 and 4 m, ventilation and a hallway, a quiet audience murmur; (3) cafe 8 x 6 m, 0.7 s, two talkers at 0.6 and 1.0 m, cafe noise 5 dB below the nearer, eating; (4) home 5 x 4 m, 0.4 s, talkers at 1 and 3 m, a washer, a vacuum cleaner switched on for the middle third (as loud as the speech); (5) walking outdoors, phone in hand 0.4 m from the mouth, no room, traffic, then a station with announcements, then the metro, 10 to 0 dB below the speech; (6) market hall 20 x 15 m, 1.5 s, talkers at 0.5 and 2 m, crowd and square noise 5 dB below the nearer, announcements. Measured against each talker's own speech as the phone hears it without noise (the room's echo is in the reference, since neither chain removes it): (a) STOI (mean over the talkers) in every scene not lower than 2.8 by more than 0.01, and higher on average over the scenes; (b) no talker in any scene lower than 2.8 by more than 0.02; (c) in the meeting room and the hall, the farthest talker at most 6 dB below the nearest; (d) the pauses between turns on average over the scenes at least 3 dB quieter than 2.8 relative to the speech, no scene louder by more than 2 dB (scenes whose noise is mostly voices, the cafe and the market, reported); (e) doors and chairs: their loudest 40 ms not more than 3 dB louder than in 2.8 relative to the speech (the level must not raise knocks).

**Results (2026-12-26).** *Levels and changing noise* (`floors.py`, 8 files): **all four rules pass.** STOI 2.9 against 2.8 at 0 / 10 / 30 dB: pink 0.621 / 0.757 / 0.805 against 0.602 / 0.718 / 0.746; white 0.581 / 0.737 / 0.800 against 0.572 / 0.693 / 0.734; fan 0.711 / 0.779 / 0.799 against 0.691 / 0.728 / 0.745; babble 0.530 / 0.709 / 0.795 against 0.529 / 0.677 / 0.748. Pauses 7 to 10 dB quieter at every level (babble 3 to 5, voices kept). After the noise jumps to loud, 2.8 lifts the pause to the speech's own level (+0.3 dB pink, +1.4 fan in the second half): its level control rises in the noise; 2.9 keeps it 10.0 and 13.2 dB below; after the drop back to quiet, 2.9 is 19 to 25 dB quieter than 2.8 and the speech STOI 0.05 to 0.08 higher.

*Difficult places* (`scenes.py`, 6 scenes x 3 draws; STOI mean over the talkers, 2.8 / 2.9): meeting room 0.633 / 0.665, lecture hall 0.594 / 0.616, cafe 0.520 / 0.541, home 0.564 / 0.606, walking outdoors 0.705 / 0.750, market hall 0.412 / 0.428. (a) passes, (b) passes (no talker lower; the far talker in the market hall 0.302 / 0.304, both poor), (c) passes (the farthest talker within 1 dB of the nearest in both versions). **(d) fails in one scene:** pauses quieter by 3.9 dB on average over the four scenes without voices (hall 5.0, home 3.6, outdoors 9.6), but in the meeting room 2.8 dB louder than 2.8 (-35.4 against -38.2 dB below the speech; air conditioner and typing, near silence in both). **(e) fails in one scene:** at home the door is 3.7 dB louder relative to the speech (-5.0 against -8.7; meeting room, hall, cafe and market within 1.2 dB). With the 2.9 denoiser and the 2.8 level (`tv`) as a third version: STOI as 2.8 or slightly lower (hall 0.577, market 0.399), meeting-room pauses -37.2, the home door -8.7, so the gain and both failures come from the 2.9 level control and gate. Likely cause of the door (not proven): every door is placed 0.25 s after a turn ends; with the vacuum cleaner as loud as the speech, the 2.8 gate stays shut and opens a frame late on the door's first knock, while in 2.9 the voice holds the gate open after the turn. Not changed: the rule failed by 0.8 and 0.7 dB at levels far below the speech, and a fix would be a new measurement with its own rule. Still wanted: real recordings (the owner's rooms; the AMI meeting corpus, below) and listening on the phone.

**Real meetings (rule set 2026-12-26, before measuring)**, `tests/dred/meetings.py`. The AMI meeting corpus (groups.inf.ed.ac.uk, CC BY 4.0; host allowed by the owner that day): meetings ES2002a and IS1009a, four people round a table; one microphone of the table array (`Array1-01`) stands for a phone on the table, the headsets' mix (`Mix-Headset`, aligned) is the reference. Six pieces of 60 s (each meeting from minutes 2, 7 and 12; IS1009a is 14 minutes long), in three conditions: as recorded; with real cafe noise (MS-SNSD) 10 dB below the speech; with a vacuum cleaner 5 dB below the speech for the middle 20 s. (a) In each condition, STOI (mean of the six) not lower than 2.8 by more than 0.01, and higher on average over the three; (b) as recorded, the pauses (where the headset mix stays 35 dB below its speech for at least 0.5 s) at least 3 dB quieter than 2.8 relative to the speech; with noise added, not louder than 2.8. Reported: how even the talkers come out (the spread between loud and quiet seconds of speech, 90th against 10th percentile).

**Results (2026-12-26)**, 2.8 / 2.9 denoiser only (`tv`) / 2.9: STOI as recorded 0.572 / 0.575 / 0.584, with cafe noise 0.541 / 0.546 / 0.553, with the vacuum cleaner 0.523 / 0.527 / 0.540: **(a) passes.** Pauses relative to the speech: as recorded -24.2 / -23.5 / -23.8, cafe -16.8 / -17.0 / -16.3, vacuum cleaner -11.2 / -11.8 / -15.6: **(b) fails**: as recorded 2.9 is 0.4 dB louder instead of 3 dB quieter, with cafe noise 0.5 dB louder; only with the vacuum cleaner 4.4 dB quieter. The AMI rooms are quiet; their pauses hold mostly murmurs, paper and the room's echo, which neither chain removes. Spread of speech seconds 11.9 / 12.0 / 15.9 dB (cafe 14.7 / 14.4 / 17.7): wider in 2.9, but the level of each 3 s of speech, looked at in two pieces, is as even in 2.9 as in 2.8 (within 1 to 2 dB of each other); the wider spread probably comes from the 2.9 gate turning down quiet sounds the headsets count as speech (murmurs, breath) that the table microphone barely hears, so this measure mixes the gate with the talkers' level and is a poor one. Not changed.

**What these noise tests say, together:** 2.9 is more intelligible than 2.8 in every condition measured (synthetic noise at all levels, changing noise, six simulated places, two real meetings with and without added noise). It clearly quietens steady and changing noise (fans, traffic, vacuum cleaners). In quiet rooms its pauses are no quieter than 2.8's (meeting room, real meetings: up to 2.8 dB louder, near silence). Nearly all of the gain comes from the level control and gate, not the denoiser. Next: listening on the phone; the owner's rooms when recorded.

**Fix for the door and quiet-room pauses (the owner, 2026-12-26: "Fix the door and quiet-room pauses").** Cause, found with a frame log (`RP.java -Dvc.log`, gain, gate, voiced share, loudness above the noise per 40 ms): not the gate, which is open around the door in both versions, but the level's rise. The rise moves a share of the way to the wanted gain in linear terms, and in a quiet frame (a word's end, a pause) the wanted gain is the maximum (+32 dB), since the frame has no peak; so one faintly voiced 16 ms hop (echo, a murmur) lifts the gain 19 dB in 40 ms in 2.9 (2.8: 9 dB, through its own rise), and a door that follows comes in at that gain before the fall catches it; in quiet rooms the same climbs lift the pauses. Candidates (mode letters, added to `tvm`): **c**, the rise capped at a set number of dB per frame (1, 1.5 or 2 dB; at the usual distance to the wanted gain the rise is already about 1 dB a frame, so the cap changes only these jumps); **q**, a rise only on a frame clearly above the noise (loudness more than 6 dB above it, the gate's own test); and both. **Rule (set before measuring):** (1) the two failures pass: in `scenes.py` the meeting-room pauses not louder than 2.8 by more than 2 dB and the home door not louder relative to the speech by more than 3 dB; (2) nothing that passed fails: `noise.py` (a) to (g), `floors.py` (a) to (d), `scenes.py` (a) to (c) and the rest of (d) and (e), `meetings.py` (a); (3) STOI against 2.9 as it is: no lower than 0.005 on average over all conditions of the four tests, and no condition lower by more than 0.01. Reported: `meetings.py` (b), which asks for real-meeting pauses 3 dB quieter than 2.8. Of the candidates that pass, the one with fewest parts, then the smallest cap. The cap is picked on the same data it is judged on, so the gain over 2.9 is somewhat optimistic.

**Results (2026-12-26)**, 2.9 / c1 / c1.5 / c2 / q / q with c1.5. *Difficult places*: meeting-room pauses -35.4 / -40.2 / -39.8 / -39.8 / -39.7 / -40.2 (2.8: -38.2); the home door -5.0 / -5.3 / -6.6 / -6.7 / -4.6 / -6.5 (2.8: -8.7, so c1 and q still fail (1)); STOI higher than 2.9 in every scene for every cap (c1.5: meeting room 0.666, hall 0.644, cafe 0.546, home 0.628, outdoors 0.752, market 0.438, against 0.665, 0.616, 0.541, 0.606, 0.750, 0.428). c1.5 and c2 were measured further. *Levels and changing noise*: c1.5 within 0.002 of 2.9 or above it everywhere (fan at 0 dB 0.723 against 0.711; after the drop back to quiet, pink 0.805 against 0.796, fan 0.803 against 0.786); pauses within 0.5 dB, after the jump to loud 1.3 to 3.8 dB quieter. *Real meetings*: STOI 0.587 / 0.555 / 0.542 against 0.584 / 0.553 / 0.540; pauses unchanged (-23.8, -16.4, -15.5), so `meetings.py` (b) still fails as before (reported). *noise.py*: clean 0.811 (2.9: 0.805), pink 0.762 (0.750), white 0.682 (0.679), babble 0.650 (0.648); pauses within 0.4 dB; meeting STOI A / B quiet room 0.801 / 0.781 (0.793 / 0.773), noisy room 0.788 / 0.711 (0.779 / 0.699); **B's level below A: quiet room 1.1 dB (2.9: 0.4), noisy room 4.8 dB (2.0)**, within the 6 dB of (e); with a short turn of 2.5 s (reported only) 3.2 and 10.1 dB (0.1 and 4.7): a capped rise needs longer to bring a quiet far talker up, so in a short turn in a noisy room the far talker stays quieter, although clearer. **By the rule: c1.5 passes all three parts; it has one part and the smallest cap that passes, so it is taken** (`VoiceChain.RISE_CAP_DB` 1.5, always on with the meeting level). The frame log stays in `RP.java` (`-Dvc.log`). **Test build 2.9.1-test, not run on a phone.**

**Next: transcription to text, Polish and English** (the owner, 2026-12-26: "Can we use whisper to have text transcribed? Polish and English."). Plan in "Side track: offline transcription" below, updated that day.
Not a listening test: the owner listens on the test build.


## Side track: a quiet questioner after a main speaker (feasibility, 2026-12-26)

The owner: "Two voice channels. One recording the loudest and one recording all filters set to ignore the loudest and get the lower voice", then: "One microphone assumed. I thought of rather two processing channels, one for main speech, the other for background speech, and then bringing them as one", then: "Assuming they are polite enough and do not speak together, just strength differences like main speaker and someone asking in the background." So no separation of voices speaking at once (that would need the voices told apart by pitch, with consonants leaking; not pursued). With turns, the two channels become **two levels**: one for the main speaker and one for the quiet person, each taken at once when that voice starts. Why it may matter: a question is a short turn; in 2.9.1 the level holds for HANG_MS 1 s after the main speaker's last peak and then rises at most 1.5 dB a frame, so a 2 s question can be half over before it comes up (`noise.py`: B 15 dB quieter in a 2.5 s turn comes out 3.2 dB below A in a quiet room, 10.1 dB in a noisy one).

**Candidates** (mode letters added to `tvm`): **f**, fast rise on a clear voice: on a frame with voice in at least half its hops, in this frame and the one before, and loudness more than 6 dB above the noise, the level may rise at MEET_RISE_FAST 0.3 of the way, without the cap and without waiting for the hang; other frames as 2.9.1. **r**, two remembered levels (the owner's two channels): when a clear voice starts after at least 300 ms without one, its loudness at the microphone is compared with two remembered talkers; within 6 dB of one, the level jumps to that talker's remembered gain at once; otherwise it rises as 2.9.1 and the voice takes the slot used longest ago; while it speaks, its slot follows its loudness and gain. **rf**, both.

**Rule (set before measuring)**, `tests/dred/questions.py`: the 8 English files as 8 pairs (A the main speaker, B the questioner): A 12 s, a pause of 0.8 s, B asks for 2 s, 0.8 s, A answers 8 s, 0.8 s, B asks again for 1.2 s, 0.8 s, A 6 s; B 15 dB below A at the microphone, in a quiet room (pink noise 30 dB below A) and a noisy one (20 dB below A); and in the simulated meeting room (reverberation 0.5 s, A 0.7 m and B 3 m from the phone, air conditioner 25 dB below A). Through the recording path. Measured: B's level below A over each question and over its first 0.5 s, B's STOI over the questions (against B alone), A's STOI, the pauses relative to A. A candidate is **feasible** if, on average over the pairs, in each of the three rooms: each question comes out within 6 dB of A and its first 0.5 s within 10 dB, B's STOI not lower than 2.9.1's, A's not lower by more than 0.01, the pauses not louder than 2.9.1's by more than 1 dB; and if it then passes the rule of "Fix for the door" again (the door and pauses in `scenes.py`, `noise.py` (a) to (g), `floors.py` (a) to (d), `meetings.py` (a), STOI against 2.9.1 no lower than 0.005 on average and 0.01 in any condition). Reported: 2.8 and 2.9.1 (2.9 without the cap can no longer be run). Of the feasible, the one with fewest parts.

**Results (2026-12-26)**, B below A over question 1 (2 s) / its first 0.5 s of speech, question 2 (1.2 s) / first 0.5 s, dB; quiet room, noisy room, meeting room:

| Version | Quiet room | Noisy room | Meeting room (B 3 m) | STOI B (quiet / noisy / room) | STOI A | Pauses (dB below A) |
|---|---|---|---|---|---|---|
| 2.8 | 0.0 / 0.0, 0.6 / 0.3 | 0.7 / 1.5, 1.2 / 0.9 | -0.5 / 0.0, -0.9 / -1.3 | 0.737 / 0.671 / 0.600 | 0.733 / 0.730 / 0.640 | -28.8 / -25.3 / -37.1 |
| 2.9.1 | 1.8 / 3.9, 7.6 / 11.6 | 9.1 / 10.3, 12.4 / 14.6 | 0.5 / 2.2, -0.1 / -0.1 | 0.759 / 0.698 / 0.641 | 0.788 / 0.785 / 0.697 | -30.4 / -31.1 / -42.3 |
| f | 0.7 / 1.0, 3.2 / 4.0 | 7.9 / 8.9, 9.2 / 11.0 | -0.3 / 2.2, -0.5 / -1.0 | 0.749 / 0.707 / 0.616 | 0.767 / 0.771 / 0.669 | -28.2 / -27.6 / -39.1 |
| rf | 0.8 / 0.8, 3.2 / 4.0 | 7.7 / 9.0, 9.4 / 11.3 | -0.2 / 1.9, -0.4 / -0.9 | 0.749 / 0.698 / 0.611 | 0.765 / 0.766 / 0.667 | -27.4 / -31.5 / -39.9 |
| R (remembered talker loudness) | 0.7 / 3.5, 6.0 / 9.5 | 8.9 / 10.3, 11.8 / 14.7 | 0.5 / 2.4, -0.2 / 0.0 | 0.753 / 0.698 / 0.646 | 0.788 / 0.780 / 0.696 | -25.4 / -30.6 / -42.4 |
| R2 (R, back to the main level in pauses) | 3.1 / 7.4, 8.0 / 11.2 | 13.5 / 14.6, 17.6 / 19.0 | 0.3 / 2.8, 0.3 / 1.6 | 0.726 / 0.684 / 0.647 | 0.790 / 0.781 / 0.698 | -41.7 / -39.9 / -47.6 |
| 2.9.1 + level at playback (reported) | 1.6 / 3.6, 3.5 / 7.6 | 2.0 / 3.4, 5.8 / 8.1 | 0.1 / 1.8, -0.4 / -0.4 | 0.764 / 0.696 / 0.642 | 0.789 / 0.785 / 0.697 | -29.5 / -30.5 / -42.3 |

(R and R2 were refined after the first run, on the same data, under the same rule.) **By the rule, no candidate in the recording chain is feasible**: f brings question 2 to 3.2 dB in the quiet room but costs A 0.02 STOI (the fast rise also fires at A's own starts, where the first syllable is soft) and lifts the pauses, and fails the noisy room (9.2 dB); r remembers the gain reached, which is too low after a slow first question; R keeps A untouched but fails the noisy room and lifts the pauses 5 dB (the questioner's gain stays on in the pause after); R2 quietens the pauses but loses the questioner. Why, from the frame log: deciding within a fraction of a second, from one microphone's loudness, who has started speaking is unreliable for a quiet far voice (voiced in about half its frames, first syllables varying by about 6 dB), and with the questioner only 5 dB above the noise, raising them 15 dB raises the noise behind them as much. In the echoing meeting room, 2.9.1 already brings the questioner at 3 m to A's level. 2.8 brings every questioner up fully, but by lifting everything, noise and pauses included, with A less clear (0.73 against 0.79). The candidates were taken out of `VoiceChain`; the recording chain stays 2.9.1.

**What is feasible: levelling at playback.** With the whole recording known, the player can find each turn and raise it to the main speaker's level, by at most 15 dB, without guessing (`questions.py` with `PLAYBACK=1`, `turn_level`: a crude first version on the decoded DRED). On 2.9.1 recordings: question 2 at 3.5 dB below A in the quiet room (7.6 without), 5.8 in the noisy one (12.4), first 0.5 s 7.6 and 8.1; A's STOI and the pauses unchanged (within 0.001 and 0.9 dB); B's STOI +0.005 quiet, -0.002 noisy. Not under the rule (not a candidate), but it meets its level, A and pause parts and misses "B's STOI not lower" by 0.002 in the noisy room. The recording is unchanged (one DRED file, as the owner asked), so nothing measured before changes. Next, if the owner wants it: levelling at playback built into the player, measured against its own rule (including speech that is not a meeting, music and a single talker).

**Levelling at playback (the owner, 2026-12-26: "Did you test it on recordings? ... Let's not create new buttons", then "Do it, then I will test it myself").** No setting: always on in the player and in Save as WAV. `Leveller.java`: the player decodes a second at a time, so the leveller looks 3 s ahead (playback starts after 3 s are decoded); turns are the sound 6 dB above the quietest tenth of the last 10 s and the next 3 s, gaps under 300 ms joined, pieces under 200 ms dropped; each turn is raised towards the main speaker's level (the median of the louder half of the turns' levels, each the 90th percentile of its 20 ms levels, remembered with a fall of 1 dB a second), by at most 15 dB, the change smoothed over about 100 ms; the recording is not changed. **Rule (set before measuring)**, on 2.9.1 recordings decoded by DRED and played as the player plays them (x2 and the limiter), with and without the leveller, `tests/dred/level.py`: (1) `questions.py`'s turns: in each room the questions within 6 dB of A and their first 0.5 s within 10 dB; A's and B's STOI not lower by more than 0.005 (with 8 pairs, smaller differences are within the measure's scatter); the pauses not louder by more than 1 dB. (2) Real meetings: AMI ES2002a and IS1009a, the table microphone, 4 pieces of 3 min from each, each person's own headset telling who speaks (a 20 ms frame is a person's when their headset is 10 dB above every other headset and 15 dB above its own quiet): the spread between the loudest and the quietest person (each over the frames that are theirs alone) at least 3 dB smaller than without, in the pieces where it was more than 4 dB without (others: not larger by more than 1 dB); STOI against the headsets' mix not lower by more than 0.005; the pauses (no headset speaking) not louder relative to the speech by more than 1 dB. (3) No harm: (a) one talker dictating (each of the 8 files alone, quiet room) and (b) a lecture (one talker 4 m away in the lecture hall of `scenes.py`, 30 s): STOI not lower by more than 0.005, pauses not louder by more than 1 dB; (c) speech with music under it (Brahms' Hungarian Dance no. 5, public domain, and a piano ragtime, CC BY-NC, used only here; 15 dB below the speech, with 5 s of the music alone first): the speech's STOI not lower by more than 0.005, the music not raised against the speech by more than 3 dB, alone or under the speech.

**Results (2026-12-26)**, without / with the leveller, played as the player plays (x2 and the limiter). (1) The turns: question 2 below A, quiet room 7.6 / 2.4 dB (first 0.5 s 11.6 / 6.1), noisy room 12.4 / 5.3 (14.6 / 7.4), meeting room -0.2 / -0.7; A's STOI -0.002, -0.001, -0.001; B's +0.006, -0.002, 0.000; pauses +0.6, +0.5, +0.1 dB: **passes**. (3) No harm: dictation STOI 0.756 / 0.756, pauses unchanged; lecture 0.587 / 0.587, pauses -39.8 / -40.3; music under speech 0.694 / 0.694 and 0.690 / 0.690, the music alone raised at most 1.1 dB: **passes**, but only after one change: in the first run a lecture's pauses rose 7.6 dB, because at the start and the end of a recording the window holds true silence and a faint stretch about 35 dB below the speech counted as a quiet turn and was raised 15 dB; a turn more than NOT_VOICE_DB 25 below the main level is now left alone (noise or echo, not a quieter person), and parts (1) and (3) were run again (the numbers above). (2) **Real meetings: fails.** Spread between the loudest and quietest person in the pieces where it was over 4 dB: 7.4 / 7.3, 8.6 / 8.7, 4.1 / 3.7 dB (3 dB smaller asked); mean of all eight pieces 3.8 / 3.7; STOI 0.577 / 0.575; pauses -24.5 / -21.0 dB on average, up to 9 dB louder in a piece (1 dB allowed). Why: real conversation has no clean turns: people overlap, say "mhm" and laugh, so one stretch of sound holds several people and takes the loudest one's level, and the gaps hold murmurs, paper and breath as loud as a quiet questioner, which loudness alone cannot tell from a voice, so they are raised. **Not kept**: the player is unchanged; `Leveller.java` moved to `tests/dred/` with its tests (`LV.java`, `level.py`, `questions.py` with `PLAYBACK=java`). What might be tried next, each a new measurement: raise only turns the pitch check finds voiced (leaves paper and breath alone, not murmurs or laughter); shorter turns, so one person's words are not joined to another's.

**Decision (2026-12-26, the owner: "Do what is best in your opinion"): stopped here.** Neither next step is likely to bring quiet people up reliably in real meetings; in the AMI meetings 2.9.1 already leaves the loudest and quietest person about 4 dB apart on average; and what is untested and matters more is how 2.9.1 sounds on the phone. Taken up again only if the owner's own recordings show quiet questioners lost.

## FlatRaster 0.17: hold the face still (2026-11-17)

The owner asked for a smaller face box and for ways to cut bits while keeping the picture legible, then for the plan and for two of the ideas (hold the face still, flat background) to be done. Done in `apk-codec2flatraster` (its `PLAN.md` "Start here" and "0.17" have the plan, tables and the phone check list); `dist/FlatRaster-0.17.apk` there. Built and tested on a computer, **not run on a phone**. Codec2 Recorder is unchanged. Sessions on Sonnet 5.5 (the owner chose it; ROADMAP.md 9.1 names the stronger model for stage 6b, but the work was a scripted measurement guarded by tests).

- **Result:** with a face-box setting and a follower that looks at the picture (the camera's face rectangle trembles), a talking head needs 33 to 48% fewer bytes with the exact coder, 7 to 34% with x264 and 10 to 29% with svt-av1 on the made-up scene (head box to face-only box). Pixels changed per picture 46 to 87% fewer. Mouth movement still followable, eyes more visible. Off by default.
- **Each half alone loses**, and the **Faces setting of 0.15 costs bytes** (+11 to +26%) because its box follows the detector's trembling. Recommendation: use Hold face still instead of Faces. Not changed without the phone.
- **Video encoders gain far less than the exact coder** (they already follow a moving head by moving blocks). D8 unchanged.
- **For a stronger-model session:** judge the follower's failure modes on real faces (turning, nodding, glasses, a hand across the face, two faces) and decide the defaults after the phone test; the follower is the one piece of new algorithm that a plausible but wrong result could hide in.
- **Next for the owner:** the four things to look at on the phone, in FlatRaster's `PLAN.md` "Start here". D8 still waits.

(Earlier the same week:)

## FlatRaster 0.16: first part of stage 6b (2026-11-16)

The owner asked for a better picture and better picture compression. Done on the stronger model, in `apk-codec2flatraster` (its `PLAN.md` "Start here" and "0.16" have the tables); `dist/FlatRaster-0.16.apk` there. Built and tested on a computer; **not run on a phone.** Codec2 Recorder is unchanged.

- **The camera's frames between two pictures are joined into the picture** (sharpest frame, averaging within the measured noise). Self-test scene: borders 3 to 12% shorter and 1 to 16% fewer bytes depending on noise; with a shaken hand 42% fewer bytes.
- **The screen shows the picture enlarged with smooth borders** instead of blocks, live and when playing. Display only. The face is 9 to 21% nearer the truth.
- **Border rounding is left out at 160 x 120**, where it wiped out eyes and mouths.
- **Measured: 160 x 120 needs 45 to 55% fewer bytes than 320 x 240**, and shown smooth it reads nearly as well as 320 x 240 did as blocks. This is the compression gain of the session: not a new coder, a smaller picture made acceptable. The default size is not changed.
- Tried and dropped: "faces first" in the palette (ROADMAP.md 7.2), no gain on the test scene.
- Left of stage 6b: local contrast in the face box, grey palette, crop to the face, eye hold, sketch mode, still background.
- **Next for the owner:** the four things to look at on the phone, in FlatRaster's `PLAN.md` "Start here". D8 still waits.

## Stage 6a result: the picture coder measurement (2026-11-16)

Done as planned on 2026-11-16, on the stronger model (ROADMAP.md 9.1): computer only, nothing changed in either app, no APK. Tools, full table, limits: `apk-codec2flatraster`, `tools/coder/` (`bash tools/coder/run.sh` repeats it) and its `PLAN.md`, "Stage 6a".

**Question (D8):** would a small coder made for posterized pictures (ROADMAP.md 7.4) need clearly fewer bytes than the phone's video encoder? **Rule set beforehand:** build it only if it makes about half the bytes, or fewer, on both full and delta pictures across the clips.

**Answer: no, not as the video coder.** The prototype codes the pictures exactly. The self-test scene (30 s, 60 pictures of 320x240 in 8 colours, a full picture every 10 s):

| Coder | Bytes per full picture | Bytes per delta picture | 30 s | Picture after decoding |
|---|---|---|---|---|
| **Prototype** | **290** | **145** | **9.1 kB** | exact |
| Phone, H.264 software, asked 2 and 5 kbit/s | 900 to 1500 (all phone coders) | about 130 to 160, and 170 to 200 | 11.9 and 14.1 kB | not measured |
| Phone, HEVC software, asked 2 and 5 kbit/s | | about 180 to 210, and 240 to 270 | 14.7 and 18.2 kB | not measured |
| Phone, AV1 software, asked 2 and 5 kbit/s | | about 180 to 215, and 235 to 265 | 14.9 and 17.8 kB | not measured |
| Computer H.264 (x264 veryslow, step 40) | 907 | 91 | 7.9 kB | 0.44% of pixels visibly off |
| Computer HEVC (x265 slow, step 40) | 806 | 95 | 7.8 kB | 0.19% |
| Computer AV1 (svt-av1 preset 4, step 45) | 695 | 73 | 6.2 kB | 0.15% |
| Computer AV1 (libaom cpu 4, step 45) | 493 | 76 | 5.8 kB | 0.13% |

The phone's delta sizes are worked out from its totals (the report gave totals and full pictures only). Four more scenes from FlatRaster's tests are in its `PLAN.md`.

- Full pictures: a clear win on this scene only (a third to a fifth of the phone's). On the other four scenes the prototype's full pictures are 0.55 to 1.85 times the computer encoders'.
- Delta pictures: the prototype is 1.2 to 3.9 times the computer encoders on every scene where something moves, and level with the phone's H.264 at 2 kbit/s asked. It wins only when nothing moves (1 byte). Reason: it pays about 2.4 bits for every pixel on a border that moved, while a video encoder shifts blocks of the previous picture and may be slightly wrong.
- 30 s: 23 to 50% less than the phone made, 15 to 57% more than computer encoders of the same formats.
- Limits: all scenes are synthetic, and real camera noise is likely to cost an exact coder more than a lossy one; the comparison is exact against lossy (figures for nearly exact video are in FlatRaster's `PLAN.md`); the computer encoders ran at slow settings and are not in the app; the phone's hardware encoders and the quality of the phone's output were not measured.

**Recommendation for D8 (the owner decides):** by the rule, do not build this coder as FlatRaster's video coder (stage 6c's first item). The narrower case the numbers support: a single full picture of a calm scene, for the postcard and slideshow (ROADMAP.md 7.6, stage 6d), exact in 0.3 to 0.6 kB where the phone made 0.9 to 1.5 kB. That can be decided at stage 6d, after a check on real pictures from the phone.

**Next.** D8 is the owner's. Not started and not depending on it: stage 6b (free legibility and face crop work before the coder, whichever it is), stage 1 (one repository; first step on the stronger model), stage 3 (sound; needs the owner's test clips for Polish). The owner's phone tests below are still open (how DRED and RADE sound, the test clip, two phones, a radio).

**Review and big plan for both apps: [ROADMAP.md](ROADMAP.md)** (2026-11-15). The owner's decisions are in its section 2: D2 to D10 as recommended; **D1 was decided on 2026-11-16: one repository.** Stage 1 may move files; its first step needs the stronger model.

**Stage 0 of ROADMAP.md is built (2026-11-15, on Sonnet 5.5): the self-test, in both apps.** Codec2 Recorder 2.8.2 (`dist/Codec2Recorder-2.8.2.apk`, installs over 2.8 and 2.8.1) has a new TEST tab; FlatRaster 0.15.2 (`apk-codec2flatraster`) has a Self-test panel. Both are the previous version plus the test, nothing else changed. **First phone report, 2026-11-16 (Xiaomi 2602BPC18G, Android 16, arm64, 8 cores, 2.8.2): everything passed.** Speed, in times real time: voice chain 95, DRED coding 221, DRED playing 26 (all four levels), recording (chain plus coder) 66, RADE sending 148, RADE receiving 18.5, RADE locked 96% of the time. So DRED and RADE do not stutter on this phone (phone test list item 3, for this phone; a 32-bit phone is still unmeasured). Modem loop through the phone's own speaker and microphone: 5 of 5 runs delivered the file, 4 of 4 frames each: robust at 25%, 50% and 100% of the SEND level, fast and very robust at 50%. Signal -21 dBFS at 50% (peak 7644), -15 dBFS at 100% (peak 14881, no clipping), room -70 dBFS, SNR 5 to 7 dB. This phone has no unprocessed microphone source, so VOICE_RECOGNITION (6) was used, and the modem tones passed through it intact. Media volume was 18 of 34, about half, not three quarters, and it worked at 25% of the level too. What this does not show: how DRED or RADE sound, a real radio, Bluetooth or USB microphones, the test clip (`testclip_*.wav`, not yet recorded), and FlatRaster's report (not yet received). The recorder's report file is `selftest_2026-11-16_01-19-38.txt` on the phone.


What the owner does, in Codec2 Recorder: TEST tab, put the phone on a table in a quiet room at about three quarters media volume, RUN SELF-TEST (about three minutes, the screen stays on, allow the microphone when asked), then COPY REPORT (or SHARE REPORT), switch to the chat and paste. The report is also kept inside the app, so it is still there after you leave it, and saved as `selftest_*.txt` in Download. Then SAVE TEST CLIP (30 s from the microphone with no processing by the app: a few sentences, then 5 s of quiet). Files go to Download/Codec2Recorder: `selftest_*.txt`, `selftest_mic_*.wav` (what the microphone heard in the modem loop) and `testclip_*.wav`. In FlatRaster: Self-test button, RUN SELF-TEST (about a minute), SHARE REPORT; SAVE TEST CLIP (Download/FlatRaster).

What the report holds (`SelfTest.java`, `SelfTestRun.java`; FlatRaster: `PictureTest.java`, `VideoTest.java`):

- Phone, Android, processor types, cores, media volume, outputs and microphones.
- Speed in times real time, with a verdict (ok, TIGHT, TOO SLOW): the voice chain at the default settings; DRED coding and playing at all four levels; recording (chain plus coder together); RADE V1 sending, receiving, and how long it stays locked. Input is 20 s (RADE 10 s) of made-up speech, the same on every phone, so phones compare. This answers phone test list items 3 (stutter) and the RADE question 1 as far as speed goes. It does not say how the sound is.
- Modem loop through the phone's own speaker and microphone: a 100-byte file, robust at 25%, 50% and 100% of the level SEND uses, then fast and very robust at 50%. Per run: file received or not, frames received of sent, signal level and peak, the room's level, clipped samples, SNR. This tells whether the speaker-to-microphone path works at all, and at which level.
- FlatRaster: speed of the posterize filter on a made-up scene; for AV1, HEVC and H.264 which encoders exist (software or hardware, lowest bit rate, size support) and what the app's own `VideoEncoder` really makes from the scene at 5 and 2 kbit/s asked: bytes, real kbit/s, full-picture size, time. The scene is synthetic: real camera noise will cost more bytes.

Tested on a computer, not on a phone: `bash tests/selftest/run.sh` in each repository runs the speed tests against the real DRED and RADE libraries, the FlatRaster filter test, and in the recorder the modem loop through a simulated path. The test shows the loop reports FAILURE for a silent microphone and heavy noise, and CLIPPED for an overloaded one. The Android parts (`SelfTestRun`, `VideoTest`, microphone and speaker, saving files, the page panels) were only built and checked against a page stub. Page tests pass in both.

How "save what the microphone heard" was read: the owner's list in ROADMAP.md stage 0 has "save test clip" and "save what the microphone heard" as two items. The first is the 30 s clip (SAVE TEST CLIP). The second is taken to be the sound recorded during the modem loop, saved as `selftest_mic_*.wav` with a second of silence between runs, so it can be looked at on a computer. Say so if something else was meant.

Not done in stage 0: the self-test does not play RADE through the speaker and listen to it (the data modem loop shows the path; the RADE tab's HEAR AS RADE and two-phone test remain in the lists below); no Bluetooth or USB microphone test; no test of the saved WAV playing back. Other changes: `bash build.sh test` now labels the build with the manifest's version plus "-test" (it said 2.7-test1).

Fix what the first report shows (stage 2 of the older roadmap below, and the 2.7 and 2.8 phone lists) before building features on it. If the report shows TOO SLOW or TIGHT for something, that decides the next work.

**Waiting for the owner: phone test of 2.8** (now `dist/Codec2Recorder-2.8.2.apk`, which is 2.8 plus the TEST tab; installs over 2.7). 2.8 adds RADE voice messages (stage 8, built 2026-11-15) to the DRED recordings of 2.7. Nothing that touches Android audio has run on a phone: recording, playback, saving WAV, compressing files, radio sending, and all of RADE.

RADE phone test (stage 8):

1. RADE tab: RECORD MESSAGE, say a sentence, STOP. PLAY, then HEAR AS RADE. Is HEAR AS RADE understandable? Does it stutter? (On a computer RADE decodes 30 times faster than real time; a phone is not measured.)
2. Two phones, no radio: phone A SEND at about three quarters media volume, phone B LISTEN with its microphone 5 to 30 cm from A's speaker. Does B show "Signal locked" and an SNR, and does a recording "rx_RADE_..." appear in B's list when A finishes? How does it sound?
3. Through a radio: A's speaker at the transmitter's microphone (or VOX), B or a FreeDV station listening. Does FreeDV (PC program, 2.x, RADE V1 mode) decode it? Does the phone decode a FreeDV station? Identify the station in plain voice or CW.
4. LISTEN with Play while listening on earphones.

Phone test list (stage 9, part B, step 10):

1. 2.7 installs over 2.6.
2. Record 30 s of Polish at each level (best, balanced, small, smallest), with and without Denoise and Voice activation. Play, seek, pause.
3. Does playback stutter? On which phone? (Speed on a phone, above all a 32-bit one, is not measured. On a computer one second decodes in 31 ms.)
4. Is the recording level right: not quiet, not distorted? Does the level bar behave? (The ceiling moved from 11000 to 18000 and playback is raised twice, not 3.5 times; see part B results.)
5. Save WAV, share, rename, delete. How long does SAVE WAV take for a 10-minute recording? (No progress is shown.)
6. Recording with the screen off for ten minutes.
7. Compress an existing audio file (COMPRESS AUDIO), for example a WhatsApp voice note.
8. Send a recording phone to phone in Robust; it should join the list on the other phone and play. (Both phones need 2.7.)
9. Which level would you use every day? Is q12 (smallest) still good on your own voice?
10. With Denoise on and the default settings, does speech sound processed or pumping? On a computer the automatic level costs intelligibility with DRED (part B results); if you hear it, try SETTINGS: Rec level off auto, Compressor off.

Live voice with DRED over the 700D modem (part C) is dropped: RADE does it better and FreeDV stations can hear it (stage 8). Next, no phone needed: real-time RADE talk (push to talk, with earphones), or FlatRaster over radio (stage 6). After the phone test: stage 10.

### For the next session, in order

1. **Owner's phone and radio test of 2.8**, lists above and stage 1. Fix what it shows before building more.
2. **Real-time RADE talk** (push to talk), now that record-then-send exists: speech in and modem sound out at once, so it needs earphones on the receiving side and the radio's VOX or a cable on the sending side (stage 4). Build only after the phone test shows RADE works speaker to microphone.
3. **FlatRaster**: give it RADE messages too, or send `.frv` files over the DATAC modes (stage 6). Its own plan is `PLAN.md` in `apk-codec2flatraster`.
4. **Stage 10** after the phone test: write the confirmed DRED and RADE settings into `CLAUDE.md`; decide the name on screen (still "Codec2 Recorder" with no Codec 2 recording in it).
5. **Old branches**: `ccr-02a3eade-8um8m4`, `ccr-2585fd19-vajrqa`, `claude/eager-brahmagupta-wg61pp`, `claude/tender-cray-gfs8aa` and `claude/modest-noether-2xx3jl` are all in `main` or moved to other repositories. Delete them only with the owner's permission.

- `main` holds everything up to 2.8 (2026-11-15). Before stating what exists, still fetch and list all branches.
- Current release: 2.8, in `dist/`. 2.6 was never tested on a phone either (stage 1); its phone test is folded into the one above.
- FlatRaster (apk-codec2flatraster) has the same DRED voice and sound settings since its 0.15.
- The session needs the Android SDK (`bash setup.sh`) and the signing keys to deliver an APK. Without them it can still do the computer steps.

## Roadmap

Each stage ends with something that can be checked. Stages 1 to 3 need the owner's phone and radio; the rest can be prepared on a computer.

| # | Stage | Done when | State |
|---|---|---|---|
| 0 | Radio link built and measured on a computer (2.5, 2.6) | Files and live voice pass simulated channels | Done 2026-11-12 |
| 0a | Project records: every session starts from the current state | `main` holds the current version, and `CLAUDE.md` says where the project is | Done 2026-11-15 except deleting the old branches, which waits for the owner's permission |
| 1 | First phone test of 2.6 | 2.6 installs over 2.4, recording behaves as in 2.4, and a short recording crosses a table from phone to phone in Robust | Waiting for the owner |
| 2 | Fix what the phone shows | A file passes phone to phone in all three speeds; live voice is understandable both ways | Not started |
| 3 | Through a real radio | A file and live voice pass radio to radio; live voice passes between two phones (it is DRED from 2.8, so the FreeDV program on a PC will not decode it) | Not started |
| 4 | Cable instead of air | Send and receive through a headset cable or USB audio, with transmitter keying | Not started |
| 5 | Two-way link | Receiver reports missing frames, sender resends only those; short text messages | Not started |
| 6 | FlatRaster over radio | The same link in apk-codec2flatraster, with a low-bitrate Radio preset | Not started |
| 7 | Side tracks, any time | Offline transcription; background music removal. RNNoise is ruled out (owner, 2026-11-15) | Plans below |
| 8 | RADE: natural-sounding voice, live and as a saved message | RADE measured on a computer through the same simulated channels as 700D, and a decision made | RADE V1 measured 2026-11-15, better than 700D in every channel; record-then-send voice messages and listening built in 2.8. Waiting for the phone and radio test. Real-time talk not built |
| 9 | DRED replaces Codec 2: recordings (2.7, released 2026-11-14), then live voice (2.8) | Part A: measured on a computer. Part B: the app records, plays, exports and sends `.dred`, and Codec 2 is gone. Part C dropped for RADE (stage 8) | Part A done 2026-11-14 and the owner said go. Part B built and checked on a computer 2026-11-14, test build 2.7-test1 waiting for the phone test. Part C: the modem was shown to carry bytes on a computer; nothing built |
| 10 | After 2.7 is confirmed on the phone | DRED settings written into `CLAUDE.md`; app name decided | Not started |

### Stage 0a: project records

Why: on 2026-11-14 a session started from `main`, which held only the first import commit and a plan saying the radio transfer was "Not started". The 2.5 and 2.6 work was on an unmerged branch. The session answered from the old plan. Sessions keep no memory of earlier ones, so the files must carry the state.

1. Bring `main` up to date with the 2.6 work, through a pull request or a direct push with the owner's permission.
2. Add a "Where we are" section to `CLAUDE.md`: current version; that "radio link" means the FreeDV modems (700D, 700E, DATAC1, DATAC3, DATAC4), not HamDRM; the sister repositories (apk-codec2flatraster, Heart Sounds, apk-signing-keys).
3. Add two rules to `CLAUDE.md`: before stating what exists in the project, fetch and list all branches, because the newest work may be unmerged; end every session by updating `PLAN.md` and getting the work into `main`.
4. Check the two leftover branches `ccr-02a3eade-8um8m4` and `ccr-2585fd19-vajrqa` (their last commits say the work moved to other repositories), then delete them with the owner's permission.

### Stage 1: first phone test (owner)

1. Install `dist/Codec2Recorder-2.6.apk` over 2.4. Make one recording with the usual settings and play it: nothing should differ from 2.4.
2. Files tab, TEST TONE on phone A at about three quarters media volume. It should be loud and clean, not rattling.
3. Phone B: Files, RECEIVE, speed Robust. Phone A: same speed, SEND on a short recording. Hold A's speaker about 5 cm from B's microphone.
4. Note what B shows: "Signal locked" or not, SNR, "Got N of M", mic %. Then repeat at 30 cm.
5. SEND ANY FILE with a small text file; look for it in Download/Codec2Recorder on B.
6. Live tab on both, 700D: START on both, TALK on A. Try A with a headset microphone, then without and with "Cancel this phone's own sound".

Report the numbers from step 4 and what was heard in step 6.

### Stage 2: likely fixes, depending on stage 1

- No lock at all: check microphone source (Unprocessed against Voice recognition), add a switch for it; save what the microphone heard to a WAV for a look on a computer.
- Lock but frames lost: speaker distortion (lower the modem level in the app, not only the volume), or echo (closer coupling).
- Mic % near 100: add an input level warning.
- Sending stops with the screen off: add a wake lock.
- Live talk garbled by the phone's own speaker: make the headset route or echo cancelling the default, or add a short "record, then send" mode in the Live tab.

### Stage 3: through a radio

- Transmitter into a dummy load first. Set the level with TEST TONE so ALC barely moves; speech processor off.
- VOX: check the 1 s lead-in tone opens it and the short gaps between bursts don't drop it; make both adjustable if needed.
- Station identification: most licence rules need the call sign in plain form. Add a call sign setting and send it before each data transmission (voice announcement by the operator at first, CW ID later).
- State the bandwidth of the chosen mode on screen (Fast 1700 Hz, Robust 500 Hz, Very robust 250 Hz, 700D about 1.1 kHz, 700E about 1.5 kHz).
- Compare live voice with the FreeDV program on a PC, both directions.

### Stage 4: cable

- Output and input through a wired or USB headset adapter; choose devices explicitly so the modem never goes to the wrong speaker.
- Keying: VOX first, then a USB serial RTS/DTR line.

### Stage 5: two-way link

- Short acknowledgement frames in DATAC13 or DATAC14 from upstream; the receiver lists missing frames, the sender sends only repair frames for them.
- Text messages typed in the app, sent as small files.

### Housekeeping

- `libfdv.so` is about 1.3 MB per processor type, mostly error-correction tables for modes the app doesn't use. Trim without editing upstream files if possible.
- `tests/ui.py` needs Python Playwright, which the cloud sessions don't have; port it to Node like `tests/ui_radio.js`.
- Pack recordings tightly before sending. A `.c2` file pads each frame to whole bytes (700C: 28 bits in 4 bytes, 450: 18 bits in 3 bytes), so the sent size could drop 12.5% for 700C and 25% for 450. Not built.
- Frames are rounded up to whole bursts of four. On the 2.6 kB test in Fast this turned +50% repair into +100% (6 file frames, 12 sent). Check whether the modem allows a shorter last burst.

### Stage 8: RADE

RADE is the FreeDV project's newer voice mode: a neural network turns speech straight into radio symbols, and a neural vocoder (FARGAN) rebuilds it. Looked at on 2026-11-14 from the project's pages and the source of the Android app `pepefrog1234/RADE_decode_Android` (app code LGPL 2.1, RADE and Opus BSD). Nothing below was run or measured here.

| | Our 700D / 700E | RADE V1 |
|---|---|---|
| Speech | Codec 2 700C, 4 kHz audio | Natural, 8 kHz audio |
| Width on air | 1.1 to 1.5 kHz | 1.5 kHz |
| Weak signal | Our simulation: 700D usable at -2 dB in noise | Published: about -2 dB |
| Library | About 1.3 MB per processor type | 3.9 MB for arm64, the only type that app builds |
| Speech sample rate | 8 kHz | 16 kHz in and out; the modem sound is 8 kHz like ours |
| Files | Yes, DATAC modes with repair frames | No: it sends values, not bits, with no checksum |

RADE V2 is in beta test: about 860 Hz wide and about 3 dB more sensitive by the project's simulations. The Android source already holds V2 code.

Open risks: whether RADE survives the speaker-to-microphone path (that app's README says it "works, but USB audio is far more reliable"); speed on older and 32-bit phones; V1 may be replaced by V2.

#### Saving RADE as a file

What goes on the air is 2000 numbers per second: 3 groups of 80 values in each 120 ms modem frame. Anything that can be sent can be saved. Three ways, by size per minute of speech (700C is 6 kB):

| What is saved | Size per minute | State |
|---|---|---|
| The modem sound as 8 kHz WAV | 960 kB | Works with existing code. Playing the file into a radio is a valid RADE transmission |
| The 2000 values per second, at 8 bits each | 120 kB | Our own format, not built |
| The same at 4, 2 or 1 bit each | 60, 30 or 15 kB | Our own format, not built, sound quality unknown |

Reason to expect small sizes can work: RADE is built to survive heavy noise, and at its weakest usable signal the radio channel cannot carry more than about 1.8 kbit/s (Shannon limit for 1.5 kHz at -2 dB in 3 kHz). So a coarse copy of the values should hold what a weak-signal listener hears. How it sounds at each size has to be measured. If it holds up, this is a recording format with natural sound at roughly the size of Codec 2 2400, and it could go through the file link as an exact copy.

Estimates for the coarse copies, not measured. The values are plain numbers with no fixed range (RADE V1 runs with `bottleneck = 3`, so the encoder's last layer is linear). If they are bell-shaped and the decoder treats rounding error like channel noise, the error at 1, 2 and 4 bits is 4.4, 9.3 and 20 dB below the signal. That is roughly like receiving RADE at 3, 8 and 19 dB SNR, where its floor is -2 dB.

At 4 bits (60 kB per minute) Opus at 8 kbit/s is the same size, already in Android, and playable anywhere, so only 1 and 2 bits are worth having. A file is tied to one set of network weights: a V1 file needs the V1 decoder for ever.

Possibly a better tool for small natural-sounding recordings: DRED, the speech coder inside Opus that RADE grew out of. It is built to produce bits and uses the same vocoder (FARGAN). From the Opus 1.5 release page, checked 2026-11-14: one second of speech is carried as redundancy for about 12 to 32 kbit/s extra across 50 packets per second, which works out to about 0.24 to 0.64 kbit/s, or 1.8 to 4.8 kB per minute. It adds about 2 MB to the library and is off unless Opus is built with `--enable-dred`. The same page warns that DRED is not yet standardized and the 1.5 version will not match the final one. It is designed to ride inside normal Opus packets as backup against lost packets, not as a codec of its own; whether it can write a standalone file is not checked. Its sources are in that repository's Opus tree, but the app builds with it off.

#### Results, 2026-11-15

The owner approved downloading and running RADE. Source: `freedv/rade_c` at c8a3dc1 (2026-10-07), the FreeDV project's C port, BSD 2-clause, in `third_party/rade_c` (V1 files only, unchanged; 47 MB of source, most of it network weights). Its README says V2 is not for use on air yet, so V2 is stubbed out (`app/jni/rade_v2_stub.c`), which saves about 3 MB per processor type.

- Built against our Opus 1.6.1, not the Opus commit rade_c uses. One catch: Opus 1.6.1 sizes a convolution buffer in `dnn/nnet.c` for 1024 values and RADE's encoder needs more (found with AddressSanitizer: "buffer overflow detected"). rade_c's own build patches that line; `radeflags.sh` builds a patched copy (2048) and leaves `third_party/opus-1.6.1` unchanged. DRED output is byte-identical with the copy (`JT`).
- One library for both: `libvoice.so` with DRED, RADE V1 and one copy of Opus, 4.9 to 5.0 MB per processor type. APK 14 MB.
- The app's layer (`app/jni/radejni.c`, `Rade.java`) gives sample-identical modem sound and decoded speech to rade_c's `rade_tx_wav` and `rade_rx_wav` on 65 s of speech (`tests/dred/RA.java`). Getting there needed the same input clamping as the tool (a -32768 sample changed everything after it).
- RADE V1 against Codec 2 700C in FreeDV 700D, `tests/rade/compare.py`, 65 s of English speech, STOI against the original, mean of 3 noise seeds (lowest to highest), scored in 5 s pieces each aligned on its own:

| Channel | RADE V1 | Codec 2 700C in 700D |
|---|---|---|
| Clean | 0.85 | 0.73 |
| Noise, SNR 5 dB | 0.84 | 0.73 |
| Noise, SNR 2 dB | 0.83 | 0.73 |
| Noise, SNR 0 dB | 0.81 | 0.35 (0.17 to 0.73) |
| Noise, SNR -2 dB | 0.58 (0.17 to 0.79) | 0.33 (0.16 to 0.67) |
| Noise, SNR -4 dB | 0.75 | 0.14 |
| HF fading, SNR 5 dB | 0.76 (0.61 to 0.83) | 0.47 (0.17 to 0.62) |
| HF fading, SNR 2 dB | 0.53 (0.19 to 0.81) | 0.44 (0.17 to 0.59) |
| Speaker to mic, close, distorted, clocks 100 ppm apart, SNR 15 dB | 0.85 | 0.73 |
| Speaker to mic, echo 5 dB below direct, SNR 10 dB | 0.83 | 0.73 |
| Speaker to mic, echo as loud as direct | 0.60 (0.21 to 0.80) | 0.11 |

  Near its limit (-2 dB, fading at 2 dB, heavy echo) RADE either decodes a whole run well or fails for the whole run; that is why those cells range so widely. -4 dB came out better than -2 dB with these three seeds; more seeds would be needed to say where the edge is. RADE's decoded voice comes out about 0.4 s early in rade_rx_wav (the tool trims its start-up), so scoring has to search both ways.
- Speed on this computer with the app's generic flags: coding 210 times faster than real time, decoding 30 times. Not measured on a phone.
- The receiver reports the sender's end-of-over frame (checked with noise after the message), which is how LISTEN knows a message has ended.

Built in 2.8, RADE tab:

- RECORD MESSAGE: microphone through the recording voice chain and settings, up to 60 s, kept in the app's cache.
- PLAY (as recorded) and HEAR AS RADE (coded and decoded inside the phone).
- SEND: half a second of coded silence (opens a VOX), the message, RADE's end-of-over. Only the speaker runs, so no feedback.
- LISTEN: microphone at 8 kHz (Unprocessed where the phone has it), RADE decoded as it arrives; each message (ended by end-of-over, or 3 s after the signal is lost) is saved to the recordings as `rx_RADE_..._DRED-best.dred`. Play while listening plays it at once, for earphones.
- The 700D live-voice code (Codec 2 over 700D) is removed; the modem library keeps 700D for the tests.

Not done: real-time talk (RADE needs speech in and modem sound out at once; with earphones and a radio's VOX it could work), a waveform check against a real FreeDV station, speed on a phone. The LISTEN logic that ends a message is only exercised through its parts on a computer (`RA` with noise after the message), not as a whole.

#### Steps (as planned on 2026-11-14)

1. Owner approves running the downloaded RADE code on the computer.
2. Build the RADE library from that repository for the computer. Check its output against the app's own test vectors if it has them.
3. Put RADE into `tests/radio/run.py` beside 700D and 700E: the same channels, including speaker to microphone, echo and the 100 ppm clock difference.
4. Save-as-file experiment: store the 2000 values per second at 8, 4, 2 and 1 bit, decode each, and compare with unstored RADE and with Codec 2 at the nearest size. Include noisy speech and a non-speech sound, because a neural decoder can turn them into clean-sounding but wrong speech. Look at whether DRED can do the same job smaller. The owner listens; a number alone will not settle it.
5. Measure decode and encode speed on the computer, then estimate for arm64 and 32-bit ARM.
6. Decide: RADE as a third Live mode, as a "record, then send" voice message, as a recording format, or not at all. A build with RADE would need 16 kHz capture and playback added.

Do stage 1 (first phone test of 2.6) before building any of this into the app.

### Stage 9: DRED recordings

Goal: a new recording format beside the Codec 2 modes. DRED is the neural speech coder inside the Opus library (BSD licence). Expected size is 1.8 to 4.8 kB per minute, against 6 kB for 700C, with a natural-sounding voice that may not sound like the speaker. The owner accepts that as long as it is legible.

#### Part A results, 2026-11-14 (`tests/dred/`)

Done on a computer with Opus 1.6.1 (`opus_1.6.1.orig.tar.xz` from the Ubuntu source pool, sha256 `001ac615b9f8f8994b229ad2b1a5969ed12ab48b0d154d0af1016a5899cd6ba1`, built with `--enable-dred`). Nothing was run on a phone. The owner has not listened yet, so there is no go or no go.

How the file is made. Two ways were tried:

- Public interface only (normal Opus encoder with DRED on, keep one packet per second): rejected. The encoder only fills a whole second of DRED at very high bitrates. At 64 kbit/s it gave 7.5 to 8.8 kB per minute and STOI 0.68 to 0.71; at 16 to 32 kbit/s most of each second was missing.
- DRED on its own: chosen. The test calls the library's internal DRED encoder (`dred_compute_latents`, `dred_encode_silk_frame`) once per second with one fixed quality level q (0 finest, 15 coarsest), and the player uses `dred_ec_decode`, `opus_dred_process` and `opus_decoder_dred_decode`. No normal Opus sound is stored. The Opus sources stay unchanged; our code includes two internal headers.

Test speech: 8 real English voices (JFK from whisper.cpp, 7 radio amateurs from the RADE repository) and 3 Polish voices from the Piper sample set, which are synthetic. No real Polish speech was available here. 144 s in all. "Noisy" is the same speech with pink noise 10 dB below it. Codec 2 was fed the same sound cut to 8 kHz, without the app's voice chain.

Two measures, neither a listening test. STOI is a standard 0 to 1 estimate of intelligibility against the clean original. "Words wrong" is what a small offline English recogniser (Vosk small en-us) gets wrong against its own transcript of the clean original, 185 words, so differences of a few points mean nothing. The recogniser is much weaker than a person: cutting the uncoded sound to 4 kHz already costs it 17%.

| Coder | kB per minute, clean | kB per minute, noisy | STOI clean | STOI noisy | Words wrong, clean | Words wrong, noisy |
|---|---|---|---|---|---|---|
| DRED q0 | 15.6 | 13.4 | 0.88 | | 24% | 39% |
| DRED q4 | 9.7 | 7.7 | 0.88 | 0.79 | 28% | 49% |
| DRED q6 | 7.0 | 5.5 | 0.85 | | 35% | 61% |
| DRED q7 | 5.8 | 4.5 | 0.86 | 0.76 | 44% | 71% |
| DRED q9 | 3.8 | 2.7 | 0.83 | 0.73 | 52% | 74% |
| DRED q10 | 3.1 | 2.2 | 0.80 | | 58% | 86% |
| DRED q12 | 2.1 | 1.5 | 0.77 | 0.66 | 88% | 92% |
| DRED q15 | 1.5 | 1.1 | 0.72 | 0.60 | 100% | 96% |
| Codec 2 3200 | 24.0 | 24.0 | 0.84 | 0.79 | 37% | 56% |
| Codec 2 1300 | 10.5 | 10.5 | 0.79 | 0.72 | 63% | 73% |
| Codec 2 700C | 6.0 | 6.0 | 0.72 | 0.63 | 58% | 80% |
| Codec 2 450 | 4.5 | 4.5 | 0.66 | 0.56 | 86% | 85% |

STOI is over all 11 files where a noisy figure is given, and over the 8 English files in the other rows. DRED size depends on the sound; the table gives the mean, and single files were within about 15% of it.

What this says:

- At the size of 700C (about 6 kB per minute), DRED q7 scores better on both measures: 44% words wrong against 58%.
- DRED q10 matches 700C's word score at half the size (3.1 kB per minute).
- DRED q6 at 7 kB per minute matches Codec 2 3200 at 24 kB per minute.
- Below about 3 kB per minute (q12, q15) the recogniser understands almost nothing, although STOI still looks fair. This is the "clean but wrong" risk: the sound has the rhythm of speech with the wrong sounds in it. Do not offer those levels.
- Even the finest level loses a quarter of the words for this recogniser, so the neural voice itself costs something. Codec 2 3200 loses more.
- Noise hurts DRED about as much as it hurts Codec 2. The app's denoiser was not in this test.

Other checks:

- Joins between the one-second blocks: the spectral error in the 40 ms around a join was 2.4 to 3.8 dB, the same or lower than elsewhere (2.7 to 3.9 dB). Blocks of 0.2 s gave the same STOI and nearly twice the size, so one second is right.
- Level over 144 s: output 0.5 to 0.7 dB below the input at the start, middle and end. No fading.
- Delay through coder and player: 16 ms.
- Speed on a 2.1 GHz Xeon, one thread: coding 536 times faster than real time, playing 123 times. Not measured on a phone.
- Size: the test program with the DRED coder and player is 2.5 MB stripped.
- Non-speech (beeps over hiss): output 9 dB quieter than the input. Listen to it.
- Opus 1.6.1 still marks the DRED format as experimental (version 12 in `dnn/dred_config.h`), so the limit below about format changes stands.

Still open: the owner's listening test, above all on real Polish speech; speed on a phone; how DRED behaves after the app's voice chain.

Listening page for the owner (private link): https://claude.ai/artifact/TcpmJS1rtvv3UL88YYxxJJ. Ten-second clips of two Polish and two English voices at DRED q4, q7, q9, q12 and Codec 2 3200, 1300, 700C, two noisy cases and the non-speech sound.

Known limits:

- Only this app plays the files. An ordinary player ignores DRED. Sharing with others goes through export to WAV, as for `.c2`.
- The format is not final. The Opus 1.5 release page says its DRED will not match the standardized one. The file header must name the library version, and the app must keep that decoder for as long as such files exist.
- DRED works on 16 kHz speech. The app records at 8 kHz and `VoiceChain` is written for 8 kHz.
- A neural decoder can turn noise into clean-sounding but wrong speech.
- About 2 MB more per processor type, by the Opus project's figure.

#### Part A: on a computer

1. Owner approves downloading and running the Opus source. Done 2026-11-14.
2. Take an Opus release that includes the DRED weights. Done: 1.6.1, checksum above.
3. Write `tests/dred/`. Done: `dredtest.c` (coder and player), `c2rt.c` (Codec 2 for comparison), `run.py` (all measurements), `build.sh`.
4. Measure size and check the joins. Done, results above.
5. Compare with Codec 2. Done by STOI and by a recogniser for English. Not done: listening by the owner, real Polish speech.
6. Decide go or no go, and fix the settings. Waiting for the owner's listening. Proposal: offer two levels, q7 ("about the size of 700C, clearer") and q4 ("about the size of 1300, clearest"), and nothing coarser than q9.

#### Owner's decisions, 2026-11-14

- The owner listened to the page and judged DRED good down to q12, and Codec 2 obsolete beside it. Go for the app.
- **Codec 2 is removed from the app completely**, in the same version that brings DRED. No Codec 2 recording, no Codec 2 modes on screen, and the app no longer opens `.c2` files.
- **Live voice moves from Codec 2 to DRED**, carried by the FreeDV modem (part C).

What follows from that, so nobody is surprised:

- Old `.c2` recordings will not play in 2.7. Whoever wants to keep one must save it as WAV with 2.6 before upgrading. The files themselves are not deleted.
- Android does not install an older version over a newer one. Going back from 2.7 to 2.6 means uninstalling, which deletes the recordings stored in the app. So 2.7 is first delivered as a test build that installs beside 2.6 (step 8).
- "Codec 2" here means the voice codec. The FreeDV modem library in `third_party/codec2-1.2` comes from the same project and stays, because the radio link is built on it.
- The settings in `CLAUDE.md` "confirmed good in 2.4" are Codec 2 settings. They stop applying. New DRED settings have to be confirmed on the phone, and `CLAUDE.md` rewritten then.
- Live voice will no longer be heard by the FreeDV program on a PC or by any other station's software. It becomes a mode between two copies of this app.
- The recogniser disagreed with the owner about q12 (88% of words wrong), and the Polish clips were synthetic. q12 is offered; the default is q9 until q12 has been heard on real recordings from the phone.
- The app is still called "Codec2 Recorder". The package `pl.dyktafon` must stay so it installs over older versions; the name on screen is the owner's to change.

#### Part B: DRED replaces Codec 2 in the app (version 2.7)

Written to be carried out by a new session with no memory of this one. Read `CLAUDE.md` first.

Outcome: the app records, plays, exports and sends `.dred` recordings. Codec 2 is gone. Sending files over the radio works as in 2.6. The Live tab is hidden until part C.

Decisions already made:

- DRED on its own, one block per second, fixed quality level, as in `tests/dred/dredtest.c` (`enc2` and `dec2`). That file is the reference: the JNI layer is the same calls.
- Four levels in the app, named by what the user gets, not by q:

| Name in the app | q | About, per minute | Note |
|---|---|---|---|
| DRED best | 4 | 10 kB | Clearest |
| DRED balanced | 7 | 6 kB | |
| DRED small | 9 | 4 kB | Default |
| DRED smallest | 12 | 2 kB | Owner found it good on the test clips; a recogniser did not |

What a new session needs:

- Android SDK and NDK: `bash setup.sh` (about 3 GB; if the download hosts are blocked, say so and stop before step 5).
- Signing: `c2.keystore` and `signing.env` from the private repository `apk-signing-keys`, folder `apk-codec2-recorder`. Without them, do the computer steps and hand over no APK.
- Opus 1.6.1 source: `http://archive.ubuntu.com/ubuntu/pool/main/o/opus/opus_1.6.1.orig.tar.xz`, sha256 `001ac615b9f8f8994b229ad2b1a5969ed12ab48b0d154d0af1016a5899cd6ba1`. The Opus project's own sites were blocked in the session that wrote this; the Ubuntu mirror worked.

Steps. Each ends with a check; do not go on while a check fails.

1. **Opus sources into the repository.** Put the release in `third_party/opus-1.6.1`, upstream files unchanged. Only these are needed: `include/`, `celt/`, `silk/`, `src/`, `dnn/*.c` and `dnn/*.h`, the four `*_sources.mk` files, `COPYING`. Leave out `dnn/torch`, `dnn/training_tf2`, `doc`, `tests`, and the weight files DRED does not use (`bbwenet_data.c`, `lace_data.c`, `nolace_data.c`). The files that get compiled, with their headers, are about 10 MB. Add `COPYING-opus` at the top level and a line in `README.md` under Licences (BSD, three clauses).
   Check: `tests/dred/build.sh` works against this folder (change it to build from the folder directly, as in step 2, so it no longer needs a separate Opus build).

2. **Build without autotools.** The source lists are in the `.mk` files: `OPUS_SOURCES`, `OPUS_SOURCES_FLOAT`, `CELT_SOURCES`, `SILK_SOURCES`, `SILK_SOURCES_FLOAT`, `DEEP_PLC_SOURCES`, `DRED_SOURCES` (158 files). Flags, tried on a computer on 2026-11-14 with gcc:
   `-O2 -DOPUS_BUILD -DVAR_ARRAYS -DHAVE_LRINT -DHAVE_LRINTF -DFLOAT_APPROX -DENABLE_DRED -DENABLE_DEEP_PLC -DENABLE_RES24 -DDISABLE_DEBUG_FLOAT -I. -Iinclude -Icelt -Isilk -Isilk/float -Idnn -Isrc`
   No `config.h`, no processor-specific source files. This gave a 2.5 MB program. On that computer it coded 145 s of speech in 1.0 s and played it in 5.5 s. A file made by this build played correctly on the autotools build and the other way round (same STOI), so files made on one processor type should play on another; check that again in step 9.
   Put the flags in one place, like `fdvflags.sh`.
   Check: the plain build of `dredtest` passes `python3 tests/dred/run.py`, with numbers close to the table in Part A. (`run.py` compares with Codec 2 through `tests/dred/c2rt`; keep `third_party/codec2` in the repository for that comparison until step 6 is done, then delete both.)

3. **File format `.dred`.** Fixed 8-byte header, then blocks.

   | Bytes | Meaning |
   |---|---|
   | 0 to 3 | `44 52 45 44` ("DRED") |
   | 4 | Format version, 1 |
   | 5 | DRED bitstream version of the library, `DRED_EXPERIMENTAL_VERSION`, 12 in Opus 1.6.1 |
   | 6 | Quality level q, 0 to 15 |
   | 7 | Frames of 20 ms per block, 50 |
   | then, repeated | Block length, 2 bytes, big endian, then that many bytes. Length 0 means one block of silence |

   Length in seconds is the number of blocks. A player that meets a bitstream version it does not know must say so and not play noise. Seeking goes to a block, so to the second; build the list of block positions when the file is opened.
   Write `Dred.java` in place of `C2.java`: header, `readHeader`, block index. Pure Java, no Android, so it runs in a computer test.
   Check: `tests/t6/` round trip: make a file from blocks, read it back, seek, reject a wrong magic and an unknown version.

4. **Native layer.** `app/jni/dredjni.c`, from `enc2` and `dec2` in `tests/dred/dredtest.c`:
   - coder: open(q), feed one 20 ms frame of 320 samples, `block()` after every 50 frames returning the bytes, close. On stop, feed silence until the block is complete and then two more frames, as `enc2` does.
   - player: open (starts the Opus decoder with one silent packet and complexity 5, see `start_decoder`), `decode(block)` giving 16000 samples, close.
   Build `libdred.so` in `build.sh` for arm64-v8a, armeabi-v7a and x86_64 with the 16 KB page flag, as `libc2.so` is built now.
   Check on a computer first: a host build of the JNI library, driven from Java like `tests/radio/RT.java`, gives the same `.dred` blocks and the same sound as `dredtest` for one speech file.

5. **Recording at 16 kHz.** Rewrite the loop in `RecService` for DRED.
   - `AudioRecord` at 16 kHz, same audio source and device choice as now. Keep VOICE_RECOGNITION as the default source: that finding was about the microphone, not the codec.
   - Voice chain: `VoiceChain`, `Denoiser`, `Vad` and `Limiter` are written for 8 kHz. Move them to 16 kHz: filter coefficients, frame sizes, the denoiser's bands. A saved noise sample from 2.6 is for 8 kHz and must be discarded.
   - Levels: `CEILING`, `AUTO_PEAK` and the playback boost exist because the Codec 2 decoder overshoots peaks. On the test speech DRED's decoded peak was 1.00 times the input peak (99.9th percentile 0.94). Start with a ceiling near 23000 and no playback boost, and measure.
   - Measure the 16 kHz chain with `tests/dred/run.py` on noisy input, with and without the denoiser, because noise costs DRED a lot.
   - Voice activation: gate the sound before the coder, not the coded blocks. Keep 400 ms of sound as pre-roll and feed it when the gate opens.
   - Pause: stop feeding the coder.
   - File name `stamp_DRED-small.dred` and so on.
   Check: computer test that feeds a speech file through the recording path (without `AudioRecord`) and plays the result back with `dredtest dec2`.

6. **Playing, the list, and taking Codec 2 out.** `MainActivity` handles `.c2` in `play`, `list`, `saveWav`, `compress`, `importFile`, `rename`, `share`, `saveC2`, and `RadioService` decides whether a received file is a recording. Change all of these to `.dred`.
   - Play at 16 kHz through `AudioTrack`; decode one block ahead on the playback thread.
   - `list`: level name from the header, seconds from the block count. A `.c2` file found in the folder is listed as "Made by an older version, can't be played here" with share and delete only, so nothing vanishes silently.
   - Save WAV at 16 kHz. `saveC2` becomes save `.dred`.
   - Import and "open with" accept `.dred` by its header, and refuse `.c2` with a plain sentence.
   - "Compress existing audio files" writes DRED: resample the source to 16 kHz.
   - Radio: a received file with a valid DRED header joins the recordings list. Time on air already comes from the file size.
   - Remove `C2.java`, `app/jni/c2jni.c`, `libc2.so` from `build.sh`, `third_party/codec2` (1.0), `COPYING-codec2` only if nothing of that licence is left (the modem library is LGPL too, so it stays), and the Codec 2 tests `tests/c2test.c`, `tests/t*` that test the codec.
   - `RadioService.live` and the Live tab: hide in 2.7. Take `FREEDV_MODE_700E_EN` out of `fdvflags.sh` if part C will not use it; keep 700D, which part C needs.
   Check: `node tests/ui_radio.js` updated and passing; `tests/radio/run.py` still passes for files; `grep -ri codec2 app/` finds only the modem.

7. **Page.** In `app/assets/index.html`, `MODES` becomes the four DRED levels with size per minute, default DRED small. A stored choice of a Codec 2 mode falls back to the default. Live tab hidden. Interface text in English.

8. **Build and deliver, in two moves.**
   - First a test build that installs beside 2.6: a different application id (`aapt2 link --rename-manifest-package pl.dyktafon.test`) and a different `FilesProvider` authority, or the install fails. Label it "Recorder test". The owner tries it without risking the recordings in 2.6.
   - After the owner's go: the real build, `versionCode` 18, version name 2.7, signed with the real key, in `dist/` in place of 2.6.
   - Update `README.md` (what DRED is, sizes, that only this app plays `.dred`, that `.c2` files no longer play and how to save them as WAV with 2.6 first, licences), `CLAUDE.md` (two libraries are now `libdred.so` and `libfdv.so`; the 2.4 settings paragraph replaced by "DRED settings not yet confirmed on a phone") and this plan.
   - Say plainly what was not run on a phone: everything that touches Android audio.
   Expect about 2.5 MB more for each of the three processor types, less what `libc2.so` took.

9. **Computer checks before handing over.**
   - A file coded by the x86_64 library plays on a second build made with different compiler settings.
   - A 30-minute recording: file size, no drift in length, memory steady.
   - Speed with the generic build flags, as an early warning for slow phones.

10. **Phone test by the owner**, on the test build. Put this list at the top of the plan when it is delivered:
   - The test build installs beside 2.6 and both work.
   - Record 30 s of Polish at each level, with and without Denoise and Voice activation. Play, seek, pause.
   - Does playback stutter? On which phone? (Speed on a phone, above all a 32-bit one, is not measured.)
   - Is the recording level right: not quiet, not distorted? Does the level bar behave?
   - Save WAV, share, rename, delete.
   - Recording with the screen off for ten minutes.
   - Send a recording phone to phone in Robust; it should join the list on the other phone and play.
   - Which level would you use every day? Is q12 still good on your own voice?

Time on air for a 60 s recording with +50% repair, calculated from the burst times measured in stage 0, not measured for these files:

| Recording | Size | Fast | Robust | Very robust |
|---|---|---|---|---|
| Codec 2 700C, for comparison | 6.0 kB | 87 s | 4.4 min | 17 min |
| DRED small (q9) | 3.8 kB | 53 s | 2.7 min | 10.6 min |
| DRED smallest (q12) | 2.1 kB | 35 s | 1.6 min | 6 min |

Risks to watch:

- Speed on old and 32-bit phones. If playback cannot keep up, decode ahead into a buffer before starting to play.
- The DRED format is experimental in Opus 1.6.1. The app must keep this exact library for as long as `.dred` files with bitstream version 12 exist; a newer Opus goes in beside it, not instead of it.
- A neural player can produce clean-sounding wrong words when the input is noisy. Keep the denoiser measurement in step 5.
- With Codec 2 gone there is no second format to fall back on. That is why the test build comes first.

#### Part B results, 2026-11-14

Built: 2.7-test1, `dist/Codec2Recorder-2.7-test1.apk` (package `pl.dyktafon.test`, "Recorder test"). Nothing was run on a phone. All checks below are on a computer (2.1 GHz Xeon, x86_64).

| Step | What was done | Check |
|---|---|---|
| 1 | `third_party/opus-1.6.1`: `include`, `celt`, `silk`, `src`, `dnn/*.c`, `dnn/*.h`, the `*_sources.mk` files, `COPYING`. Left out the folders and weights the plan lists, and `celt/tests`, `silk/tests`. 12 MB. `COPYING-opus`, licence line in `README.md` | `tests/dred/build.sh` builds from this folder |
| 2 | `opusflags.sh`: the flags from the plan and the 158 files read from the `.mk` files | `run.py` on 8 English files (no Polish speech could be fetched): kB per minute 10.0, 6.0, 3.8, 2.2 at q4, 7, 9, 12; STOI 0.87, 0.84, 0.81, 0.75. Close to part A |
| 3 | `Dred.java`: header, `readHeader`, block index; a block cut short at the end is left out, so a recording survives the phone dying | `tests/t6/DT.java`: round trip, seek, cut-off file, wrong magic, unknown format and bitstream version, damaged header and block, old `.c2` |
| 4 | `app/jni/dredjni.c`, `DredLib.java` (coder with the end-of-recording flush, player). `libdred.so` in `build.sh` for the three processor types: 2.4 to 2.5 MB each. NEON is on for both ARM types by default | `tests/dred/JT.java`: the JNI library gives byte-identical blocks and identical sound to `dredtest` at q4, q9, q12 |
| 5 | `VoiceChain`, `Denoiser`, `Limiter`, `Compressor` take the sample rate: same corners and time constants as 2.4, so at 8 kHz they are the 2.4 chain (live voice still uses that). Denoiser window 512 at 16 kHz, so the same 31 Hz bands. Chain frames 40 ms, as 700C had. `Recorder.java`: chain, voice activation gating sound with 400 ms of sound as pre-roll, coder, file; used by `RecService` and file compression. `Resampler` rewritten for any rate up or down. The 8 kHz noise sample from 2.6 is deleted at start | `tests/dred/RS.java` (resampler), `RP.java` (recording path without Android) and `chain.py`, below |
| 6 | `MainActivity`, `RadioService`: play at 16 kHz with a 2 s buffer (one block ahead), seek by the second, list with level and length from the header (cached), save WAV streamed, save `.dred`, import by header, compress to DRED. `.c2` files listed as "Made by an older version" with share and delete only; playing or importing one gives a sentence about 2.6. A received file with a DRED header joins the list. Removed `C2.java`, `c2jni.c`, `third_party/codec2`, `tests/c2test.c`, `tests/t`, `t2`, `t3`, `t4` (8 kHz chain and Codec 2 experiments that no longer compiled), `tests/dred/c2rt.c`. 700E out of `fdvflags.sh`. `COPYING-codec2` stays for the modem | `node tests/ui_radio.js` passes; `tests/radio/run.py` files part: the same as in 2.6 in every row, except HF fading at 0 dB in Very robust, 2 of 3 against 1 of 3 (run to run variation; the data modes were not changed), and nothing decoded from 10 minutes of noise; `grep -ri codec2 app/` finds only the modem, the app name and the old-file handling |
| 7 | Page: four DRED levels, default small; a stored Codec 2 mode falls back; Live tab hidden; OPEN .DRED, SAVE .DRED | `ui_radio.js` |
| 8 | `bash build.sh test`: package `pl.dyktafon.test`, provider `pl.dyktafon.test.files`, label "Recorder test", version name 2.7-test1. Manifest raised to `versionCode` 18, 2.7 for the real build. `README.md`, `CLAUDE.md` | Built and signed with the real key; installs beside 2.6 by package name (not tried on a phone) |
| 9 | Computer checks | Below |

The recording path, `tests/dred/chain.py`, DRED q9, 8 English files with one second of background before and after. STOI against the clean original:

| Input | DRED alone | Recording path, Denoise off | Recording path, Denoise on |
|---|---|---|---|
| Clean | 0.81 | 0.72 | 0.72 |
| Clean, 20 dB quieter | 0.80 | 0.74 | 0.76 |
| Pink noise 10 dB below the speech | 0.70 | 0.67 | 0.69 |
| The same, 20 dB quieter | 0.70 | 0.69 | 0.71 |
| White noise 5 dB below the speech | 0.62 | 0.59 | 0.62 |

- The denoiser helps a little in noise and never hurts. Noise still costs DRED a lot, as in part A.
- The chain itself costs about 0.08 on clean speech. Switching parts off one at a time (clean input, Denoise off): all defaults 0.71; treble off 0.73; lift off 0.72; compressor off 0.74; gate off 0.72; rumble cut at 40 Hz 0.72; all of them off 0.76; all off with fixed gain instead of automatic level 0.81. So the largest single cost is the automatic level, which follows syllable peaks (fall 0.4 per 40 ms frame, rise 0.04). These are the settings confirmed on the phone in 2.4 for Codec 2, so they were kept. STOI against the clean original also counts intended changes (treble, compression) as loss; it is not a listening test. Decide after the owner has listened (phone test item 10). A gentler automatic level is the first thing to try if the owner hears pumping.
- Levels: with the limiter ceiling at 22000 (the plan's starting point) and at 20000, one onset in 80 recordings came out of the decoder at 1.5 times the ceiling and hit full scale. At 18000 none did; the highest decoded peak was 1.26 times the ceiling (22714), the median 0.95. So the DRED ceiling is 18000. Speech then sits at about -26 dBFS, so playback and SAVE WAV raise it twice (+6 dB) through the same look-ahead limiter 2.4 used at 3.5 times.

Step 9 checks:

- Another build: a `dredtest` built with `-O3 -march=native` (AVX2) makes different bytes (float rounding) but its files play on the app's build and the other way round with the same STOI (0.84 and 0.84, 0.64 and 0.64 on three files). Not tried: ARM builds, which need a phone.
- A 30-minute recording through the recording path (`RP.java`, 32 MB Java heap, input streamed): 1801 s coded from 1800 s (the last block is filled out on stop), 123 kB, 4.1 kB per minute; with voice activation 1684 s. No growth in memory. The chain and coder ran 121 times faster than real time.
- Speed with the app's generic flags, 30 minutes through the JNI library: coding 231 times faster than real time, playing 32 times (31 ms per one-second block). The autotools build in part A played 123 times faster because it adds AVX2 code for x86; on ARM the generic build already uses NEON. A phone core several times slower should still keep up; a slow 32-bit phone is the risk. SAVE WAV of 30 minutes on such a phone could take minutes, with no progress bar.

Not done in part B: real Polish speech (no source could be fetched), anything on a phone or on ARM, the "open with" route (the app has no such intent filter; only OPEN .DRED), and Vosk word counts (model not available here).

#### Part C: live voice with DRED over the FreeDV modem (version 2.8)

The owner asked whether the FreeDV modem can send DRED live. On a computer, yes. Tried on 2026-11-14 with `tests/dred/fdvpipe.c`: random bytes in place of Codec 2 voice through the 700D modem of `libfdv`, white noise added, SNR in 3 kHz.

| Channel | Frames intact, of 400 |
|---|---|
| Clean | 400 |
| 5 dB | 398 |
| 2 dB | 395 |
| 0 dB | 389 |
| -2 dB | 321 |

- 700D carries 14 bytes every 160 ms: 700 bit/s, 87.5 bytes per second. About 1.1 kHz wide.
- Almost every damaged frame was flagged by the modem (81 of 86 at -2 dB). Not all, so our own checksum is needed.
- 700E passed nothing in the same test. Not looked into.
- Not tried: fading, the speaker-to-microphone path, real DRED blocks.

Why it fits: DRED small averages about 63 bytes per second and each block stands on its own, so a lost block costs its own second and nothing after it.

Design to build and measure:

1. Block of 48 speech frames (0.96 s) in 6 modem frames, 84 bytes: 1 byte length, up to 81 bytes of DRED, 2 bytes CRC16. The receiver finds where a block starts by trying the CRC at each of the 6 positions, so no marker is sent.
2. Size control: code each block at the finest level from q8 to q15 that fits 81 bytes (`dred_encode_silk_frame` can be called again on the same sound with a coarser level).
3. A block with a bad CRC is played as silence at first; try the decoder's own gap filling second.
4. Expected whole blocks, from the table: about 97% at 5 dB, 93% at 2 dB, 85% at 0 dB, 26% at -2 dB. So about 0 dB is the limit, where Codec 2 voice reached -2 dB. If that matters: half-length blocks, or DRED smallest with repair frames in the spare room. Measure before choosing.
5. Delay: about one second for the block plus the modem.
6. Put it in `tests/radio/run.py` beside the file modes, with the channels from `chan.py`, and score it with STOI against the clean speech, not with the loudness contour.
7. Then `RadioService.live` and the Live tab: tap to talk as now, 16 kHz voice chain from part B.
8. If the speaker-to-microphone path proves too rough for 700D on the phone, fall back to sending the blocks through the Fast or Robust data mode. That is exact, but 4 to 6 seconds late.

On the air this is a mode no other program decodes. Publish its description in this repository, and identify the station in plain voice or CW (stage 3).

### Stage 10: after 2.7 is confirmed

1. `CLAUDE.md`: write down the DRED settings the owner confirmed on the phone.
2. Decide the app's name on screen.
3. Stage 3's "live voice is heard by the FreeDV program on a PC" no longer applies; replace it with "live voice passes between two phones through two radios".

## Status

| Part | State |
|---|---|
| Record, pause, play, seek, rename, delete | DRED in 2.7-test1: built, not yet run on Android |
| Codec 2 modes from 3200 down to 450 | Removed in 2.7. `.c2` files are listed but not played |
| Recording with the screen off | Built, not yet confirmed on Android |
| Share, save .dred, save WAV at 16 kHz, open .dred | Built in 2.7-test1, not yet run on Android |
| Denoise, noise sample, continuous adaptation | Tested on synthetic speech with added noise |
| Voice activation with 400 ms pre-roll | Tested on synthetic speech with added noise |
| Microphone choice, rec level, audio source, treble boost, voice sensitivity and hold, denoise strength | Built, waiting for phone test |
| RNNoise comparison | Ruled out. The owner used RNNoise in another project (ai-film-lab) and found the sound awful (said 2026-11-15; this file had only recorded it as blocked). Version 0.2 (2024) has a larger, retrained model and is reported to keep the voice clearer than 0.1, but it still applies one gain per frequency band, which is what dulls a voice in changing noise. Not looked at here. Don't propose it again unless the owner asks |
| Compress existing audio files through the voice path | DRED, any source rate through the new resampler (tested on a computer with tones), waiting for phone test |
| Rumble cut and consonant lift | Measured on synthetic speech, waiting for phone test |
| Look-ahead limiter and noise gate | Measured on synthetic speech, waiting for phone test |
| Bluetooth microphones | Built, not tested: no Bluetooth headset available in testing |
| Remove background music | Not started, plan below |
| Radio: sending and receiving recordings as files, with repair frames (2.5) | Modem and transport tested on a computer through simulated channels. Android audio part built, not run anywhere |
| Radio: live voice, FreeDV 700D (2.5) | Modem tested on a computer. Android part built, not run anywhere. Hidden in 2.7; 700E no longer built |
| Record, Live and Files tabs (2.5) | Page tested against a stub of the app, not on a phone |
| DRED recordings (stage 9) | In the app from 2.7-test1. Format, JNI library, recording path, resampler, levels, 30-minute run and cross-build playback checked on a computer. Nothing run on a phone |
| Offline transcription, Polish and English | Not started, plan below |

## Radio link: what was built and measured

Decided 2026-11-12: use the FreeDV modems from upstream Codec 2 (LGPL 2.1, as now) instead of HamDRM (GPL-3.0, QAM that needs a clean signal, no Codec 2 voice). Build it here first; FlatRaster copies it later.

Modes, from upstream `README_data.md` (commit 310777b, 2026-03-17). SNR is the project's own figure for a poor fading channel, not measured here.

| Mode | Use | Bandwidth | Net speed | Bytes per frame | Frame | Works at |
|---|---|---|---|---|---|---|
| FreeDV 700D / 700E | Live voice, carries Codec 2 700C | 1.1 to 1.5 kHz | live | | | not yet looked up |
| DATAC1 | Files, good signal | 1700 Hz | 980 bit/s | 510 | 4.18 s | 5 dB |
| DATAC3 | Files, weak signal | 500 Hz | 321 bit/s | 126 | 3.19 s | 0 dB |
| DATAC4 | Files, very weak signal | 250 Hz | 87 bit/s | 54 | 5.17 s | -4 dB |

Each modem frame has LDPC error correction and a CRC16, so a frame arrives whole or not at all.

### Built in 2.5 and 2.6

- `third_party/codec2-1.2`: unchanged upstream library sources, built into `libfdv.so` with only 700D, 700E, DATAC1, DATAC3, DATAC4. The recorder's `libc2.so` (Codec 2 1.0) is untouched, because 1.2 dropped the 450 bit/s mode.
- `Fountain.java`: cuts a file into modem frames and adds any number of repair frames. The receiver rebuilds the file from any k different frames (k = number of plain frames), in any order. Carries name, length and CRC32.
- `RadioLink.java`: 1 s lead-in tone (opens the transmitter's VOX), then bursts of 4 frames, each burst with its own preamble and postamble so the receiver can lock on again after a gap. "Repeat until stopped" keeps making new repair frames.
- `RadioService.java`: send, receive, live voice (tap to talk), test tone. Receives with the Unprocessed microphone source where the phone has it, else Voice recognition. Plays as plain media sound.
- Page: Record (settings folded behind a button, values unchanged), Live, Files.
- 2.6: SEND ANY FILE (text, pictures, anything up to 100 kB) through the same transport. A received file that is not a recording is saved to Download/Codec2Recorder. Text and binary files with non-ASCII names went through the computer test unchanged; the Android file picker and the save to Downloads are not run anywhere.

### Measured on a computer, 2026-11-12 (`tests/radio/run.py`)

Simulated channels, not real ones. SNR is in a 3 kHz band. "Speaker to mic" is a small-speaker response plus room echo with 0.3 s decay.

#### Files: 2.6 kB with 50% repair frames, received complete in N of 3 runs

| Channel | Fast | Robust | Very robust |
|---|---|---|---|
| Clean | 3/3 | 3/3 | 3/3 |
| Noise, SNR 10 dB | 3/3 | 3/3 | 3/3 |
| Noise, SNR 5 dB | 3/3 | 3/3 | 3/3 |
| Noise, SNR 2 dB | 3/3 | 3/3 | 3/3 |
| Noise, SNR 0 dB | 0/3 | 3/3 | 3/3 |
| Noise, SNR -3 dB | 0/3 | 3/3 | 3/3 |
| Noise, SNR -5 dB | 0/3 | 0/3 | 3/3 |
| HF fading, SNR 10 dB | 3/3 | 3/3 | 3/3 |
| HF fading, SNR 5 dB | 3/3 | 3/3 | 3/3 |
| HF fading, SNR 0 dB | 0/3 | 2/3 | 1/3 |
| Speaker to mic, close, distorted, clocks 100 ppm apart, SNR 15 dB | 3/3 | 3/3 | 3/3 |
| Speaker to mic, echo 5 dB below direct, SNR 10 dB | 3/3 | 3/3 | 3/3 |
| Speaker to mic, echo as loud as direct | 0/3 | 0/3 | 2/3 |
| 8 s gap in the middle | 3/3 | 3/3 | 3/3 |
| Time on air, seconds | 52.5 | 119.8 | 444.5 |

Frames decoded from 10 minutes of pure noise: Fast 0, Robust 0, Very robust 0

#### Live voice: time in sync, and how well the decoded loudness contour matches the clean-channel decode (1.00 = same)

| Channel | 700D | 700E |
|---|---|---|
| Clean | 98%, 1.00 | 99%, 1.00 |
| Noise, SNR 5 dB | 98%, 0.99 | 99%, 0.99 |
| Noise, SNR 2 dB | 98%, 0.99 | 99%, 0.99 |
| Noise, SNR 0 dB | 98%, 0.98 | 99%, 0.73 |
| Noise, SNR -2 dB | 98%, 0.88 | 99%, 0.53 |
| HF fading, SNR 5 dB | 98%, 0.79 | 99%, 0.93 |
| Speaker to mic, close, distorted, clocks 100 ppm apart, SNR 15 dB | 98%, 0.99 | 99%, 1.00 |
| Speaker to mic, echo 5 dB below direct, SNR 10 dB | 98%, 0.95 | 99%, 0.98 |
| Speaker to mic, close, with the decoded voice leaking into the mic 6 dB below the signal | 98%, 0.99 | 99%, 0.94 |

What this says:

- The phone must be held close to the radio's microphone. When echo is as loud as the direct sound, files fail in Fast and Robust.
- Distortion, a 100 ppm clock difference and an 8 s gap did not stop a file.
- 700D holds up better in plain noise, 700E in fading.
- The loudness-contour figure shows the voice came through at the right moments. It is not a measure of how clear it sounds.

### Not tested, needs the phone

- Everything in `RadioService`: whether the phone's speaker and microphone pass the modem tones, what the Unprocessed source really does, levels.
- Live talking into the phone itself: the speaker's modem sound reaches the phone's own microphone. Two answers are built, both untried: a headset microphone, or the "Cancel this phone's own sound" switch (Android's echo canceller).
- Live listening without earphones: decoded voice re-enters the microphone. In simulation at 6 dB below the signal it did no harm.
- Any real radio, VOX timing, ALC.

## Side track: offline transcription

**Update 2026-12-26 (the owner asked for Whisper; not started).** Proposed:

- **Engine:** whisper.cpp built into the app with the NDK (like DRED, 16 KB pages, arm64 and the other two processor types). One model covers Polish and English; no internet after a one-time model download.
- **Model:** base, quantised (about 57 MB), as the default; small, quantised (about 180 MB), as an option, since Polish is clearly better on larger models. Downloaded on first use inside the app, with size, progress, checksum and Delete. Sizes to be checked on the model page before building.
- **What is transcribed:** after recording, in the background with progress. Best quality: the cleaned 16 kHz sound that goes into the DRED coder, kept in a temporary file during recording, transcribed, then deleted. Received or imported `.dred` files: decoded, then transcribed (marked as from the coded sound).
- **Result:** text beside the recording (`name.txt`) with timestamps; Copy and Share. Language: Automatic, Polish, English.
- **Android's own offline recogniser** (ROADMAP.md stage 7 suggested trying it first because it adds nothing to the app): not proposed. It is made for live speech rather than saved files, its offline Polish depends on the phone, and it cannot be measured on a computer.
- **Measure first, on a computer, with a rule set before measuring:** words wrong for tiny, base and small on Polish and English, on the original sound, the cleaned sound and the DRED-decoded sound (q4 to q12), and the time per minute of speech. Needs: (1) huggingface.co allowed in the cloud session's network (the models are there; today it is blocked); (2) real Polish speech: the owner's test clips (TEST tab, SAVE TEST CLIP, 30 s each, speaking Polish), one quiet and one with noise. Earlier tests had only synthetic Polish voices.
- Then build (the steps below, with whisper.cpp in place of the open choice), and measure on the phone: speed against the recording's length, battery, and accuracy.

The original plan (2026-11-03) follows; where it says Codec 2, read DRED (recordings are DRED since 2.7).

The user downloads a language model once, inside the app. After that, transcription needs no internet.

### Engine options

Sizes are from the projects' own model pages, checked on 2026-11-03.

| Engine | Model | Download | Languages | Notes |
|---|---|---|---|---|
| Vosk | vosk-model-small-pl-0.22 | 50 MB | Polish | Apache 2.0, one language per model |
| Vosk | vosk-model-small-en-us-0.15 | 40 MB | English | Apache 2.0, described as lightweight for Android |
| whisper.cpp | tiny | 75 MiB | Both, one file | Often more accurate, slower on a phone |
| whisper.cpp | base | 142 MiB | Both, one file | More accurate than tiny, slower still |
| whisper.cpp | small | 466 MiB | Both, one file | Probably too heavy for routine phone use |

### Proposed approach

Start with whisper.cpp base, with tiny as the faster option. One file covers Polish and English, and it needs no live connection to the recording process. Run it after recording, not during it.

Measure Vosk against it before final selection, because Vosk may suit long recordings or older phones better. These accuracy and speed expectations are not yet measured.

### Important design choice

Codec 2 removes detail that speech recognition uses. At 700C and 450, transcribing the decoded file is likely to be noticeably worse than transcribing the original sound.

The app should offer two paths:

1. **Best quality:** while recording, also keep the denoised 8 kHz or 16 kHz audio in a temporary file, transcribe it, then delete it.
2. **Received or imported .c2 files:** decode, then transcribe, and label the result as lower confidence.

### Build steps

1. Add a Models screen with size, download progress, checksum check and delete.
2. Build whisper.cpp for arm64 with the NDK, with 16 KB page support.
3. Add a background transcription job with progress, in a foreground service.
4. Save text next to the recording as `name.txt`, with timestamps, and add copy and share.
5. Add a language choice: Automatic, Polish, English.
6. Measure on a real phone: speed relative to audio length, battery use and accuracy on Polish and English recordings at each Codec 2 mode.

### Acceptance tests

- Works in flight mode after the model is downloaded.
- Polish diacritics are correct in saved text.
- A failed or interrupted download can resume or restart cleanly.
- Recording still works while no model is installed.

### Risks

- Phones with little memory may struggle with base.
- The download needs internet once, so the app would gain the internet permission. It should be used only when the user starts a model download.
- Accuracy on noisy HF audio will be well below clean-speech accuracy.

## Later: background music removal

Noise reduction assumes steady noise. Music changes all the time and overlaps speech in frequency, so this filter can't separate it reliably.

Separating speech from music needs a neural source-separation model, such as Demucs. Run it offline on recordings and files, not live, and download it once like the language models. Size and phone speed still need measuring. A test also needs the user's approval to run downloaded code here.

## Files to keep

`c2.keystore` signs the app. Without it, later versions can't install over the current one.

## Licenses

- Codec 2: LGPL 2.1
- Codec2Recorder (starting point for features and the library setup): MIT
- Vosk and its small models listed here: Apache 2.0

## Learned in Little Kanban (2026-12-27): this app's Voice activation detector misses distant replies

Kanban's long notes now leave out silences over 6 s (`apk-kanban` PLAN.md 24, 0.8.0-beta3). Measured there on real AMI meetings: a detector built on this chain's voice detection and gate alone, held 3 to 5 s, dropped up to 3.5 % of the speech; in ES2002a minute 6 a reply 10 to 14 dB above the room in the raw sound left the detector 2 to 5 dB above its background (after the denoiser) and the pitch check silent. Counting also the microphone level above 180 Hz, 6 dB over the 10th percentile of the last 30 s, kept 99.4 % or more (the rest looked like knocks and breathing). This app's Voice activation (1 s hold, the chain's detector only) is worse than both; if the owner uses it in meetings, that level check is the first thing to measure here.

## Text while recording: 2.10 test (2026-12-28)

The owner: "Is my app-codec2 recorder transcribing? Can we use whisper on the fly?", then, asked Android's recognizer or Whisper: "First try android English and Polish", "Yes... can it do both Polish and English?".

- **What it does.** While recording, the raw microphone sound (before the voice chain) also goes through a pipe to the phone's own on-device speech recognizer (`Words`, Android 13+ for the pipe), as one segmented session; a recognizer that ends is started again while recording goes on (at once, or later and later after a fault, up to 30 times in a row), as in Little Kanban's long notes. Each part heard is written with the time in the recording where it began into `name.md` beside `name.dred` (`Transcript`), rewritten after each part. Paused sound is not sent. The last words show under the clock (`#words`).
- **Languages.** SETTINGS, "Text while recording": Polish or English (default: Polish first, with `EXTRA_ENABLE_LANGUAGE_DETECTION` and `EXTRA_ENABLE_LANGUAGE_SWITCH` over pl-PL and en-US, Android 14+; on Android 13 it is Polish), Polish, English, Off. A language not on the phone: `triggerModelDownload` (both for the first choice) and a notice; that recording has no text.
- **Privacy.** Only `createOnDeviceSpeechRecognizer`; with no on-device recognizer the recording has no text and a notice says so. The app itself still has no internet permission.
- **The list.** MORE shows TEXT (the text in the row, selectable) and SHARE TEXT (plain text to any app) when a recording has text; rename and delete take the text along. Imported or received `.dred` files get no text (Android's recognizer hears live sound; Whisper would be the way for files).
- **Tested on a computer:** `tests/text/run.sh` (the text file: times, empty parts, name), `node tests/ui_radio.js` (the setting, TEXT, SHARE TEXT, the words line), the self-test, the build. **Not tested on a phone:** whether the recognizer accepts the pipe, how well it does Polish, mixed Polish and English and meetings, battery.
- **Phone test** (the owner): 1. SETTINGS, check "Text while recording" is "Polish or English". 2. Record a minute of Polish, then a minute of English, in a quiet room; MORE, TEXT. 3. The same with a conversation or in noise. 4. If the words line stays empty: switch to Polish only, then English only, and say which works; the notice line says if a language is downloading. If Polish or meetings are poor: Whisper next (the side track above).

### 2.10.1 test (2026-12-28): the text visible, a cleaner screen, several files at once

The owner, on 2.10: "I do not see the text functions" (the features stayed hidden until words were heard: TEXT only on a recording with text, the words line only once a word came, the choice inside SETTINGS), then "Declutter the gui. Make it possible to multiselect files."

- A line under the clock always says "Text: Polish or English (change in SETTINGS)" or "Text: off"; while recording it says what the recognizer does (`Words.state`: starting, listening, hearing speech, the language it found on Android 14+, "the recognizer stopped: error N (name); starting it again", downloading a language, or why there is no recognizer), and "Heard: ..." with the last words. A recording with text says "· text" in its row.
- The record screen: clock, level bar (its hint sentence is now the bar's spoken label), the text line, PAUSE and REC, SETTINGS. Compression, Denoise and Voice activation (with its sensitivity and hold) are at the top of SETTINGS.
- COMPRESS AUDIO and OPEN .DRED became one ADD FILE: a file that starts like a .dred file is imported (a .dred file of an unknown version still says why it can't be read), anything else is compressed with the recording settings.
- SELECT: tap recordings to tick them (also with Space or Enter); ALL (again: none), SHARE (one share sheet for all, `shareMany`), DELETE (asks "YES, DELETE n FOREVER"; the texts go with them), DONE. Only on the RECORD tab.
- Tests: `node tests/ui_radio.js` (the line, the cleaner screen, ADD FILE, select, share, delete with cancel), `tests/text/run.sh`, the self-test, the build. Not run on a phone.
- **When the owner tests text again:** read the line under the clock while recording and say what it shows; that names the problem if no words come.

**2026-12-28: no more separate test apps.** The owner: "You are not sending me new versions. It is sabotage", then "Do not do test versions like that I never asked that!!!". The test builds had installed as a second app, "Recorder test", so the owner's Codec2 Recorder stayed 2.9.1 and looked unchanged. 2.10.1 was rebuilt as the normal app (`pl.dyktafon`, versionCode 25, installs over 2.9.1, recordings kept) and is now the only APK in `dist/`. Every later build is delivered the same way (CLAUDE.md rules).

### 2.11 (2026-12-28): Whisper on the phone, and meeting summaries

The owner: "Do you think whisper is better?" (answer: probably, for meetings, noise and mixed Polish and English, at the cost of a download and phone time), then "Apply it do not \"test it\" consider trying realtime", "Do \"small\"", "Also add a functionality to summarise meetings wow", "Google token?". Built without a measurement study, as asked; only the checks the rules need.

- **Whisper**: whisper.cpp 1.9.6 (upstream files in `third_party/whisper.cpp-1.9.6`, only what the build needs), built by CMake per processor type into `build-whisper/` (first build a minute or two, then cached), linked with `app/jni/whisperjni.cpp` into `libwsp.so`; 64-bit ARM also gets `libwsp82.so` (dot product and half floats, armv8.2-a), chosen by /proc/cpuinfo. About 1.2-2 MB each; the APK grew from 14.3 to 17.1 MB.
- **The model is not in the app** (190 MB; GitHub and the APK would not hold it, and the app stays without a download of its own): SETTINGS, GET WHISPER MODEL opens the browser at `ggml-small-q5_1.bin` on Hugging Face; ADD FILE recognises a Whisper model by its first bytes and keeps it as `files/whisper.bin`. REMOVE WHISPER deletes it.
- **Live** (`Scribe`, pure Java): raw microphone sound, cut at pauses (0.6 s of quiet after speech; 3 s ends a stretch anyway; 28 s at most, cut at the quietest moment of the last 4 s). While Whisper keeps up, each phrase is written a few seconds after it was said; while it is behind, stretches grow to 20 s or more (fewer calls, the same text), and what is left is written after STOP (the line under the clock says how much sound is waiting). Stretches with less than 0.6 s of speech are never given to Whisper (it makes up words in silence); "[music]", subtitle credits and the like are dropped. Polish or English: for each stretch Whisper's own language guess decides between the two only (that costs a second pass of the encoder; choosing Polish or English in SETTINGS saves it). The last words written are given as the prompt for the next stretch of the same language.
- **Afterwards**: MORE, MAKE TEXT (or TEXT AGAIN) decodes a recording and gives it to the same Scribe, at most a minute ahead.
- **Summaries** (`Summary`): with the owner's Gemini API key (SETTINGS, GET A KEY opens Google AI Studio), MORE, SUMMARY sends the text of the recording, never the sound, to `gemini-flash-latest` (then `gemini-2.5-flash` if that name is gone) and puts the answer under `## Summary` at the top of name.md, the text under `## Text`. The prompt asks for the language of the text, a few sentences, then key points, decisions, action items, open questions, only from the text. The app gained the INTERNET permission for this alone; without a key nothing is sent. Not tried with a real key: with a made-up key Gemini answered "API key not valid", so the address, model names and request are right.
- Checks run: Whisper small through the app's own JNI code on a computer wrote whisper.cpp's jfk.wav word for word (11 s of speech in 17 s on 4 cores); the cutter with a stand-in (phrases, a 40 s talk cut in two, silence gives nothing, a slow Whisper gets 20 s stretches); the page (`node tests/ui_radio.js`); the self-test; the build. Fixed on the way: a recording that began in mid-speech lost its first phrase (the noise estimate started at the speech level).
- **Not known until the phone**: how fast small runs there (on a recent phone it should keep up; on an older one text comes after STOP), how good its Polish is on the owner's meetings, and summaries with a real key. If small is too slow, base (57 MB) is the fallback: ADD FILE takes any Whisper model.

### 2.11.1 (2026-12-28): Whisper visible

The owner on 2.11: "I do not see it in the app I installed!!! You again mislead me!!!". Right: on the record screen Whisper was only the words "by the phone's recognizer" in the text line; GET WHISPER MODEL was inside SETTINGS and needed the browser and ADD FILE. The same mistake as 2.10. Now: a GET WHISPER button under the clock (until the model is in), the app downloads the model itself (it has the internet permission since 2.11) with the percentage on the button (press again to cancel), and "Version 2.11.1" under the clock so the installed version can be seen. Page test, self-test, text tests, build pass. Not run on a phone.

### 2.11.2 (2026-12-28): the screen is a recorder again

The owner on 2.11.1: the GET WHISPER button in the middle of the screen was put there to show off; "It is to be a recording app. There is a button, there is the list of recordings." Removed: every explanatory sentence (the text line now shows only the words heard while recording, or "Writing text…" while Whisper finishes), the version under the clock, the Whisper button on the main screen. SETTINGS: "Text" (language), GET WHISPER (190 MB) with the percentage while it downloads, REMOVE WHISPER, "Gemini key" and SAVE KEY, the version at the bottom. The model downloads by itself at start on an unmetered network, without a message. Page test, self-test, build pass. Not run on a phone.

### 2.11.3 (2026-12-28): declutter

SETTINGS: Compression, Denoise and Voice activation, Text, Microphone, then MORE SETTINGS for the rest (audio source, level, noise sample, the denoise details, Whisper, Gemini key). MORE on a recording: TEXT (or MAKE TEXT with Whisper), SHARE, SAVE WAV, RENAME, DELETE; the text, when open, has SHARE TEXT, SUMMARY, TEXT AGAIN. SAVE .DRED left out: SHARE gives the same file. Page test, self-test, build pass. Not run on a phone. Kanban 0.8.0-beta4 (Whisper for voice notes) was building on CI at the time.

### 2.11.4 (2026-12-28): Whisper's backlog on storage

The owner asked whether the buffer holds when Whisper falls behind. It never dropped sound, but the queue was in memory (about 230 MB per hour of backlog). Now each waiting stretch is a file in `files/scribe/` (about 115 MB per hour), read back when Whisper takes it; after STOP the service keeps a "Writing the text" notification until Whisper is done, so Android keeps the app; files left by a closed app are written at the next start and their text added to the end of their recording's .md. Text tests (with a check for the leftovers) and self-test pass. Not run on a phone. Kanban 0.8.0-beta5: the same files for long notes; there the long-note service already stayed until the last words, and leftovers are removed at start.

### 2.12 (2026-12-28): emergency recording widget

A 1x1 home-screen widget, a red REC button (`RecWidget`, `res/layout/widget_rec.xml`). One tap opens the app and starts recording at once with the current settings (`MainActivity.quickRec`, page `quickRec()`); a tap while recording only opens the app, so it can't stop a recording by accident. Page check (widget start presses REC), UI test, self-test, build pass; no emulator here, not run on a phone.

### 2.13 (2026-12-29): discreet recording

The owner asked that recording not catch the eye, yet stay unambiguous for him. One short buzz when recording starts, two when it stops; while recording, STOP and PAUSE are dark grey, the clock smaller and grey with a small red dot that blinks once every 4 s, the level bar 3 px and grey (red still on overload); notifications say only "Codec2 Recorder". Android's green microphone dot stays (the system shows it). The REC widget is now a dark circle with a thin grey ring and a small dark-red dot, no text. UI test, self-test, build pass; not run on a phone.

### 2.14 (2026-12-29): rename by tapping the name

The owner: change a recording's name "with a finger". A tap on the name turns it into a text field with SAVE and CANCEL (Enter saves); RENAME is gone from MORE. UI test, self-test, build pass; not run on a phone. Open: the owner found Polish text "weird"; which engine and setting made it is being asked.

### 2.15 (2026-12-29): Whisper large-v3 turbo, Polish first

The owner: Polish text was weird, English sentences and wrong words. Measured on 16 Polish sentences of FLEURS (150 s of read speech) through the app's own JNI on 4 cores: small 20 % of words wrong, medium 5.8 %, large-v3 turbo 4.1 % at about 5 times the time of small (clips padded to 30 s; the app's long stretches cost less per second). The owner chose turbo (575 MB, downloads by itself on Wi-Fi; the small model is used until it is in). English sentences: in "Polish or English" English is taken only when Whisper is clearly sure, and the language found is kept for later stretches (checked again every 5th long one), which also halves the work. Text tests with turbo (jfk.wav exact), UI test, self-test, build pass. Not run on a phone; speed and battery of turbo on the owner's phone unknown. Kanban keeps small.

### 2.15.1 (2026-12-29): the turbo download shows

The owner saw nothing on the button: with the small model on the phone GET WHISPER was hidden, so the quiet download had no visible progress. The button now stays in MORE SETTINGS until turbo is in and shows DOWNLOADING n%. UI test, self-test, build pass; not run on a phone.

### 2.15.2 (2026-12-29): short words with pauses

On the owner's phone (first check of turbo): counting to ten gave no text while recording; MAKE TEXT afterwards worked. Each number had under 0.6 s of speech before a pause, and Scribe dropped each such stretch. Short words are now gathered until there is 0.6 s of speech; a stretch is written if it has 0.32 s of speech. Text tests (with a counting check), UI test, self-test, build pass; not yet run on a phone.

### Whisper: raw sound or the app's chain? (2026-12-29, measured)

The owner asked whether Whisper should hear the sound after the chain (denoise, level, consonant lift, as in QuickFilm; the Recorder's VoiceChain already has the same consonant lift). Measured on a computer: the 16 Polish FLEURS sentences with MS-SNSD noise (Cafe_1 at 5 dB SNR, -30 dBFS; Office_1 at 10 dB SNR, -45 dBFS, a quiet speaker), through `tests/dred/RP.java` (defaults of the page), Whisper large-v3 turbo through the app's JNI, words wrong:

| | cafe | office |
|---|---|---|
| raw (as now) | 10.3 % | 3.4 % |
| chain, Denoise on | 14.1 % | 5.8 % |
| chain, Denoise off | 10.3 % | 5.2 % |

The raw sound is best; the denoiser makes it worse, the rest of the chain does not help. Kept as it is: Whisper hears the raw microphone while recording.

### TinyASR (Telegram) against Whisper (2026-12-30, measured on a computer)

The owner asked what TinyASR (github.com/dkaraush/tinyasr, Apache 2.0; Rust, C API, INT4 Zipformer) offers. Measured with the same material and scoring as the Whisper tables above: the 16 Polish FLEURS dev sentences, clean and in the cafe and office streams, cut the same way (0.3 s before, 0.5 s after), words wrong after the same normalising. Model `pl-cs-sk` (31.8 MB download, 40 MB unpacked, plus Silero VAD 2 MB), file mode, beam 4, 4 Xeon cores:

| | clean | cafe | office | speed | download |
|---|---|---|---|---|---|
| TinyASR pl-cs-sk | 3.8 % | 9.3 % | 3.8 % | 36× real time | 32 MB |
| Whisper large-v3 turbo | 4.1 % | 10.3 % | 3.4 % | about 0.4× | 575 MB |
| Whisper small (Kanban) | 19.6 % | | | about 2× | 190 MB |

- As good as turbo on Polish, about 90 times faster, an 18th of the size. Caveat: 16 sentences only, and FLEURS may be close to its training data (YODAS); the owner's own meetings are the real test.
- Live mode (one thread, 40 ms pieces, cafe): committed words 12.0 % wrong (greedy), half of the words final within 4.7 s, 90 % within 9.2 s (partial words come sooner); 0.34 s of computing per second of sound on one core.
- `tinylid` (4.4 MB) with "pl,en": 16 of 16 Polish sentences right, clean and in the cafe; jfk.wav English (p 0.88). English needs a second model (`en-es-it-pt`, 32 MB); jfk.wav comes out word for word, with punctuation.
- It cross-builds for `aarch64-linux-android` (`rustup target add`, `cargo build --release --features c-api --target aarch64-linux-android`) and links into an NDK library with 16 KB pages. Not run on a phone; the authors give 48× real time on a Galaxy Z Fold7.
- Worth taking even without a switch: pinning the recognizer's thread to the big cores (`tinyasr.h` shows how), end-of-turn detection for the cut points.
- Waiting for the owner's decision: Recorder (replace turbo, or live text beside turbo) and Kanban (replace small). Nothing in the apps has changed.

### 2.16 (2026-12-30): TinyASR in place of Whisper

The owner's "Tak" after the measurement above, models in the APK (his choice: text works at once, no download). Whisper (whisper.cpp, its download, GET/REMOVE WHISPER, the 575 MB file) is gone; Scribe's cutting, spool and resume are unchanged, the engine is `Asr`. Polish model always loaded; the English one when tinylid first hears English (p > 0.7), to keep memory down. Checked on a computer: jfk.wav through the app's JNI and Scribe gives the speech word for word; 16 of 16 Polish FLEURS sentences found as Polish and written with Polish letters; UI test, self-test and build pass. Not run on a phone: speed on the phone, memory, first-start unpacking (77 MB into files/asr/).

### 2.17 (2026-12-30): live words, paragraphs, a tap on a word plays, word hints, a tidier screen

The owner asked for all four TinyASR extras ("Wszystkie"), in the Recorder only, hints from "the recording's name plus a list"; and "lepiej rozplanuj interfejs... wysokość przycisków mniejsza. Declutter".

- `Text` replaces `Scribe` here. While recording: a live TinyASR session (low CPU, 0.17× real time on one Xeon thread) shows the words as they come and writes committed words to name.md at once; the raw sound goes to `files/scribe/<id>.snd` with each 40 ms piece's time in the recording (so pauses voice activation left out keep their times), its note in `<id>.txm`. After STOP: one full pass over that file (file mode, beam 4, paragraphs by tinypar) writes name.md again and `name.words` (`[[seconds,"word"],...]`, `"\n\n"` a new paragraph), then the files go. The notification stays until then. A closed app's leftovers get the full pass at the next start; Whisper's `.pcm` leftovers are deleted. Language: tinylid on the first 5 to 30 s of speech; then one language for the recording (TinyASR has one language a session).
- MAKE TEXT / TEXT AGAIN: the same full pass from the decoded recording, with a percentage on the record screen.
- Word hints: TinyASR's context (title, caption) gets the recording's name when it was given one (not the date name) and the "Names and words" field in MORE SETTINGS.
- The text opens as paragraphs, each with its time; a tap on a word or a time plays the recording from 0.3 s before it (`playAt`). Text made before 2.17 shows as it was.
- Screen: buttons 38 px (list 32), REC 72 px, clock 40 px, empty lines under the clock hidden; each recording is one row, name and details left, PLAY and MORE right.
- Measured through the app's own path (`Text`, JNI, models) on the cafe stream: 9.3 % words wrong, Polish found by itself, 3 paragraphs over 150 s; jfk.wav live and full pass right, word times in the recording.
- Kanban keeps its 2.16 `asrjni.c` API (its `Scribe`); the Recorder's native API changed (`open` with tinypar, `detect`, `live*`, `file*`).
- **Not run on a phone:** speed of the live session beside recording, battery over an hour, a tap on a word.

### Side track: TinyASR word times for QuickFilm (2026-12-31, measured on a computer)

The owner asked whether QuickFilm's Whisper (base int8, aligning his written text to the take for captions, `apk-quickfilm` `js/core/whisper.js`) should become TinyASR. Measured on LibriSpeech dev-clean 1272-128104 (15 utterances, 145 s, 336 words; the same speaker QuickFilm's note used), word times from the Montreal Forced Aligner (`gilkeyio/librispeech-alignments` on huggingface.co) as the reference. Whisper ran QuickFilm's own `whisper.js` in Chromium (onnxruntime-web, 1 thread); TinyASR the Recorder's JNI (English model, file mode, beam 4). Raw times, no snapping to pauses for either.

| | words not his | start error median | p90 | within 0.1 s | mean | time for 145 s |
|---|---|---|---|---|---|---|
| Whisper base, align (QuickFilm) | 0.9 % | 0.09 s | 0.33 s | 52 % | -0.15 s (early) | 74 s (WASM, 1 thread) |
| TinyASR, recognition | 10.1 % | 0.08 s | 0.20 s | 61 % | +0.09 s (late) | 2.7 s (native) |
| TinyASR, his text as the hint | 6.8 % | 0.08 s | 0.20 s | 61 % | +0.09 s | 2.7 s |
| TinyASR, 0.09 s earlier | | 0.05 s | 0.13 s | 81 % | | |

After QuickFilm's own snap to pauses (`Words.snap`, `Words.pauses`, compiled from `apk-quickfilm`): Whisper median 0.08 s, p90 0.24 s, 7 % of words more than 0.25 s off; TinyASR median 0.08 s, p90 0.20 s, 4 %; TinyASR 0.09 s earlier median 0.05 s, p90 0.13 s, 1 % (the snap hardly moves TinyASR's starts). TinyASR's figures are for the 302 words it heard right; the other 34 would get times between their neighbours (not measured).

TinyASR times the words it hears better than Whisper's alignment does, but it hears 7 to 10 % of his words wrong, and those would need times between their neighbours. QuickFilm's 0.02 s figure was against faster-whisper small after snapping, not against a reference. Not measured: phone speed. Decision waits for the owner.

### 2.17.1 (2026-12-31): actionable minutes

The owner: "streszczenie typu minutes of the meeting... zadania i terminy... uściślenie definicji... wątpliwość do rozstrzygnięcia... kto mówił". `Summary.ASK` now asks for: purpose and outcome; action items (task, who or "not assigned", deadline as said plus the date it means, with weekday and year, counted from the recording date; [m:ss]); decisions; definitions stated as precisely as the text allows (what it counts, formula, unit, period, included and left out, and which part is still undefined); open questions (options, who settles them); key points. Tried once with the owner's key on an invented Polish meeting: right sections; the first try put Friday in the wrong year, fixed by the weekday rule. `gemini-2.5-flash` answered 404 ("no longer available to new users"), so the second model is `gemini-3.5-flash-lite`; a busy model (429, 503) also passes to the next. Who spoke: TinyASR's text has no voices; options (a voice model on the phone, the sound to Gemini, Gemini guessing from the text) were put to the owner, who left it out for now.

### 2.18 (2027-01-01): start recording from the Garmin watch

- Holding the right side of the watch face opens Calm Tools, which asks this app to record, with the settings of the screen (`keepQuick`, `quickIntent`). One buzz of the watch: sound is arriving. Two: stopped.
- Requests: `/record/start`, `/record/stop`, `/record/status` with the header `X-Watch`; the answer is `{"on","secs","began"}`. `WatchLink.java` is the same file as in `apk-prisoner-15`, which listens on 8918.
- The waiting service does not open the microphone, so nothing is recorded and Android shows no microphone sign until the watch asks.
- Built on a computer without the NDK: Java, page and manifest from source; the native libraries and text models are those of the 2.17.1 APK, whose sources have not changed.
- Checked on a computer: the link (right key, wrong key, no key, unknown path, too long, stuck client, other address), the screen test. Not checked: a phone, a watch, how long phones of different makers let the service wait.
