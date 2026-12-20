# Regenerating the shared SM2 DSP configuration

`files/sm2_simple.pfw` is the editable TI PurePath Studio project and
`files/libretouch-sm2-normal.cfg` is its Rate44 export. Mojo and Rhino use
this program through board-named firmware links. Spotty uses its own program
with speaker processing, described in [the Spotty program
section](#spotty-program).

The graph splits the playback input before `Volume_ZeroX_1`:

- the unattenuated branch feeds the codec's analog DAC outputs;
- `Volume_ZeroX_1` feeds `I2S_Out` through the miniDSP_D-to-miniDSP_A path.

This separation lets the Linux driver use the DSP coefficient block for
runtime volume without attenuating Rhino's analog path. Keep the volume at
physical DAC coefficient 2 and reserve coefficients 3 through 9 for the rest
of the driver's eight-word update. Moving those controls requires a matching
driver change.

The project's **System Settings Code** is a common SM2 hardware shell. Keep
these values when changing the signal-processing graph:

| Page/register | Value | Purpose |
| --- | ---: | --- |
| P0/R52 | `0x10` | Codec GPIO/MFP5 function |
| P1/R2 | `0x01` | Analog power configuration |
| P1/R9 | `0x3c` | Power HPL, HPR, LOL and LOR |
| P1/R10 | `0x49` | Output common mode |
| P1/R12–15 | `0x08` | Route LDAC/RDAC to the four analog outputs |
| P1/R16–17 | `0x00` | Unmute HPL/HPR at 0 dB |
| P1/R18–19 | `0x05` | Unmute LOL/LOR at +5 dB |
| P1/R52,54,55,57 | `0x04,0x10,0x40,0x10` | Valid miniDSP_A input routes |

To regenerate the device file:

1. Open `sm2_simple.pfw`, select configuration `main`, and make the desired
   graph changes.
2. Confirm the split still bypasses `Volume_ZeroX_1` only for the analog DAC
   branch, and preserve the coefficient allocation and System Settings Code.
3. Build the project and export the `main` image at Rate44. PurePath names the
   result `base_main_Rate44.cfg`.
4. Replace `files/libretouch-sm2-normal.cfg` with that export. PurePath may
   rewrite the System Settings Code into the generated file; do not omit the
   common hardware shell above.
5. From this directory, validate it:

   ```sh
   ./verify_sm2_cfg.py files/libretouch-sm2-normal.cfg
   ```

The validator deliberately fails if the board-level setup, adaptive controls,
or coefficient allocation changes. If an intentional graph edit moves the
volume block, update the driver and validator in the same commit. Always
perform the first hardware test at low volume.

## Spotty program

`files/spotty_sm2.pfw` is Spotty's own PurePath project and
`files/libretouch-spotty-sm2-normal.cfg` its Rate44 export, installed as
`spotty_sm2_normal.cfg`. It keeps the shared program's interface: `I2S_In_1`,
`Volume_ZeroX_1` with the driver's eight-word block, `Volume_1`–`Volume_7`,
and `I2S_Out_1`. The speaker is driven only from `I2S_Out_1`, so the analog
DAC branch of the shared graph is left out.

The project is generated, not drawn: `spotty_sm2_dsp.py` computes every filter
and time constant for the 46875 Hz the codec runs both cores at (PurePath
would compute them for 44.1 kHz) and writes a PurePath script that builds the
graph.

### Signal flow

```
miniDSP_D
  I2S in ── Volume_ZeroX_1 ─┬─ bass band 60 Hz ── treble band 5.45 kHz ── to miniDSP_A
                            └─ level detector ── two gain computers (DRC)
miniDSP_A
  global gain ── 50 Hz high-pass + voicing EQ ── 250 Hz crossover
    ├─ high band L, R ── peak limiter (linked) ── 70 Hz phase match
    └─ bass, mono (L+R)/2 ── 70 Hz split
          ├─ below 70 Hz: hard clip
          └─ 70–250 Hz: peak limiter ── saturation
          recombined, phase-matched to the high band
  L = high L + bass, R = high R + bass ── peak limiter (linked) ── makeup ── I2S out
```

| Block | Design |
| --- | --- |
| Gain | +10.81 dB at 1 kHz from I2S input to output at full volume |
| Voicing | 50 Hz third-order Butterworth high-pass, then eight sections fitted to the design goal below (within 0.9 dB) |
| Loudness | Boost at 60 Hz (Q 1.5) and 5.45 kHz (Q 0.43), from the playback level S = volume (dB) + programme level (the 10 ms average of \|L\| + \|R\|, held). Bass: 0 dB above S = −27.5, 0.25 dB/dB down to −51.5, then 0.43 dB/dB, at most +13 dB. Treble: 0 dB above −47.5, 0.17 dB/dB down to −67.5, then 0.4 dB/dB, at most +6 dB. The boost drops within about 50 ms when the playback gets louder and rebuilds at about 0.3 dB/s (complete within about 30 s) when it gets quieter. |
| Crossover | 250 Hz, eighth order: a common section, then a 4th-order Butterworth high-pass at 329.9 Hz or low-pass at 189.5 Hz; the bands sum flat within 0.01 dB |
| Bass split | 70 Hz fifth-order doubly-complementary split from all-passes; the high band gets the matching all-pass |
| Sub-bass | Hard clip at −23 dBFS (output-referred), low-passed again at 70 Hz |
| Upper bass | Peak limiter at −8 dBFS, 30 dB/s release, then saturation above −11 dBFS (slope 0.89) |
| High band | Peak limiter at −5 dBFS, 90 dB/s release |
| Output | Peak limiter at −5.5 dBFS, 50 dB/s release: the output never exceeds −5.5 dBFS |
| Global gain | Falls at 5 dB/s (to at most −6 dB) while any limiter reduces by more than 0.25–0.94 dB, recovers at 4.5 dB/s; starts at −6 dB after the program loads |

The limiters have an instant attack: the gain follows the held peak of the
same sample, so they do not overshoot. All levels are dBFS at the I2S output.

The voicing design goal, relative to 1 kHz:

| Hz | 20 | 31.5 | 50 | 63 | 80 | 125 | 200 | 315 | 500 | 1k | 2k | 3.15k | 5k | 8k | 10k | 14k | 16k | 20k |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dB | −7.4 | +3.9 | +10.7 | +10.0 | +14.1 | +10.3 | +5.2 | +1.2 | −0.8 | 0 | +1.0 | +5.6 | +7.1 | +13.3 | +14.4 | +9.8 | +15.4 | +19.2 |

**Gain staging.** Everything from the miniDSP_A input to the makeup runs
30.1 dB below the output, which gives the voicing boosts headroom; the
limiters decide the output level. Because the output never exceeds
−5.5 dBFS, no volume trim can make it clip.

### Building blocks

PurePath's scripting interface builds the graph from TI components; a few
of them are used in ways worth knowing:

- **Loudness gains.** `DRC_Stereo_Control` applies one gain to both its
  inputs and measures the louder of its two *outputs*. Input 1 gets a
  constant far below any level of interest, input 2 the level detector, so
  output 1 is the constant times the gain. Because the DRC measures after its
  own gain, a slope k is programmed as k/(1+k), and the knees move by the gain
  there. The boost is capped by holding the detector at the level where the
  cap is reached.
- **Limiters.** The held peak of the signal, scaled into the 1/64…1 range of
  `Inverse`, gives the gain directly; the output carries a fixed factor of 2
  that the following stages take back.
- **Per-rate values.** Biquad words and the DRC's per-sample time
  coefficients are per-rate values that the scripting interface does not
  set; `finish` writes them into the project. It also lets the right channel
  and repeated all-passes share coefficients (`alias_of`), packs the
  coefficient memory, and names the blocks after the generator's keys.

The program uses 983 of 1024 instructions on miniDSP_D and 977 on
miniDSP_A.

### Regenerating

Needs numpy and PurePath Studio. `C:\work` stands for any directory PurePath
can reach.

```sh
./spotty_sm2_dsp.py script base.pfw graph.py 'C:\work\base.pfw' 'C:\work\graph.pfw'
gde.exe /script=C:\work\graph.py          # builds and saves graph.pfw and graph.log
./spotty_sm2_dsp.py finish graph.pfw graph.log spotty_sm2.pfw
./spotty_sm2_dsp.py genscript gen.py 'C:\work\spotty_sm2.pfw'
gde.exe /script=C:\work\gen.py            # generates base_main_Rate44.cfg
cp base_main_Rate44.cfg files/libretouch-spotty-sm2-normal.cfg
cp spotty_sm2.pfw files/spotty_sm2.pfw
./spotty_sm2_dsp.py check files/spotty_sm2.pfw files/libretouch-spotty-sm2-normal.cfg
```

Tick *Always save when generating code* in PurePath once, or the second run
stops at a dialog. `check` runs `verify_sm2_cfg.py` and compares every
biquad word in both coefficient buffers with the design. To change the
voicing goal, edit `TARGET`, run `./spotty_sm2_dsp.py fit` (needs scipy) and
copy the result into `EQ`.

Perform the first hardware test of a new program at low volume.
