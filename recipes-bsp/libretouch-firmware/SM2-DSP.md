# Regenerating the shared SM2 DSP configuration

`files/sm2_simple.pfw` is the editable TI PurePath Studio project and
`files/libretouch-sm2-normal.cfg` is its Rate44 export. Spotty, Mojo and Rhino
use this same program through board-named firmware links.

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
