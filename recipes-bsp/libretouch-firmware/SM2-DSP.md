# Regenerating the shared SM2 DSP configuration

`files/sm2_simple.pfw` is the editable TI PurePath Studio project and
`files/libretouch-sm2-normal.cfg` is its Rate44 export. Mojo and Rhino use
this program through board-named firmware links. Spotty uses a variant with a
speaker voicing, described in [the Spotty voicing section](#spotty-voicing).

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

## Spotty voicing

`files/spotty_sm2.pfw` is the shared graph plus a static speaker voicing on
miniDSP_A, and `files/libretouch-spotty-sm2-normal.cfg` is its Rate44 export.
It is installed as `spotty_sm2_normal.cfg`. miniDSP_D, the volume block and
the analog DAC branch are unchanged, so a change to the shared graph must be
made in both projects.

The voicing sits between `DSP_D_DSP_A_1` and `I2S_Out_1`, after the volume:

```
DSP_D_DSP_A_1 L ── Voicing_L (10 biquads) ── Makeup_L ── I2S_Out_1 L
DSP_D_DSP_A_1 R ── Voicing_R (alias of Voicing_L) ── Makeup_R ── I2S_Out_1 R
```

- Biquads 1 and 2 form a 50 Hz third-order Butterworth subsonic high-pass:
  first order at 50 Hz, then second order at 50 Hz with Q 1.0.
- Biquads 3 to 10 are an equaliser fitted to the design goal below: one low
  shelf, two high shelves and five peaking sections. Cuts come before boosts.
- `Makeup_L`/`Makeup_R` are Shift_Scale gains (Coef × 2^Shift) that bring
  1 kHz to −6 dB.

The design goal is the small-signal response relative to 1 kHz:

| Hz | 20 | 31.5 | 50 | 63 | 80 | 125 | 200 | 315 | 500 | 1k | 2k | 3.15k | 5k | 8k | 10k | 14k | 16k | 20k |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dB | −7.4 | +3.9 | +10.7 | +10.0 | +14.1 | +10.3 | +5.2 | +1.2 | −0.8 | 0 | +1.0 | +5.6 | +7.1 | +13.3 | +14.4 | +9.8 | +15.4 | +19.2 |

`spotty_sm2_voicing.py` holds the full table, does the fit and prints the
values. The export matches the design goal within 0.9 dB from 20 Hz to
20 kHz.

The codec runs both cores at 46875 Hz, while PurePath computes its filter
types for the 44.1 kHz of the Rate44 image. The biquads are therefore of type
**Custom**, with coefficients designed for 46875 Hz.

**Gain staging.** Every node inside the biquad chain stays below −0.5 dBFS
for a full-scale input. The makeup gain then puts 1 kHz at −6 dB, so the
loudest boost, about +20 dB relative to 1 kHz near 20 kHz, ends about +14 dB
above full scale for a full-scale input. With the default −24 dB volume trim
(`20-libretouch-volume.toml`), the voicing peaks 10 dB below full scale at
full volume. A trim above −14 dB lets loud treble or bass clip at the output.

Coefficient allocation on miniDSP_A:

| Coefficients | Use |
| --- | --- |
| 30–79 | `Voicing_L` biquads 1–10, five words each (N0, N1, N2, D1, D2); `Voicing_R` shares them |
| 80, 81 | `Makeup_L`, `Makeup_R` |

To change the voicing:

1. Edit the design goal or the section layout in `spotty_sm2_voicing.py` and
   run `./spotty_sm2_voicing.py design`. It needs numpy and scipy.
2. In `spotty_sm2.pfw`, enter the printed words into the ten Custom
   instances of `Voicing_L`, and the Shift and Coef values into `Makeup_L`
   and `Makeup_R`.
3. Generate code and export the `main` image at Rate44, as above, into
   `files/libretouch-spotty-sm2-normal.cfg`.
4. Validate both the shared contract and the voicing:

   ```sh
   ./verify_sm2_cfg.py files/libretouch-spotty-sm2-normal.cfg
   ./spotty_sm2_voicing.py check files/libretouch-spotty-sm2-normal.cfg
   ```

Perform the first hardware test of a new voicing at low volume.
