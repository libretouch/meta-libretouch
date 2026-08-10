# Regenerating the Rhino DSP configuration

`files/rhino_sm2.pfw` is the editable TI PurePath Studio project and
`files/rhino_sm2_normal.cfg` is its Rate44 export used on the device.

The Linux driver owns runtime playback volume through the codec DAC attenuation
registers.  The DSP graph must therefore start at unity gain.  In PurePath,
keep `Volume_ZeroX_1` at `0 dB`; do not restore its earlier `-74 dB` initial
value.  The corresponding generated coefficient is `0x400000` in both DAC
coefficient banks.

The project's **System Settings Code** also contains the Rhino hardware shell.
Keep these values when changing the signal-processing graph:

| Page/register | Value | Purpose |
| --- | ---: | --- |
| P0/R52 | `0x10` | Codec GPIO function |
| P1/R2 | `0x01` | Analog power configuration |
| P1/R9 | `0x3c` | Power HPL, HPR, LOL and LOR |
| P1/R10 | `0x49` | Output common mode |
| P1/R12–15 | `0x08` | Route LDAC/RDAC to the four analog outputs |
| P1/R16–17 | `0x00` | Unmute HPL/HPR at 0 dB |
| P1/R18–19 | `0x05` | Unmute LOL/LOR at +5 dB |

To regenerate the device file:

1. Open `rhino_sm2.pfw`, select configuration `main`, and make the desired
   graph changes.
2. Confirm `Volume_ZeroX_1` is `0 dB` and the System Settings Code still
   contains the table above.
3. Build the project and export the `main` image at Rate44.  PurePath names the
   result `base_main_Rate44.cfg`.
4. Replace `files/rhino_sm2_normal.cfg` with that export.
5. From this directory, validate it:

   ```sh
   ./verify_rhino_sm2_cfg.py files/rhino_sm2_normal.cfg
   ```

The validator deliberately fails if the unity coefficient moves or the Rhino
hardware shell is lost.  If a graph edit intentionally changes coefficient
allocation, confirm the new unity-gain location in PurePath and update the
validator in the same commit.  Always perform the first hardware test at low
volume.
