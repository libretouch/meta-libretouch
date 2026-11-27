# AGENTS.md — meta-libretouch (Yocto layer)

## Layer overview

meta-libretouch is the board-support layer for libretouch, an alternative
firmware for Bose SoundTouch hardware based on TI's **AM3356 (Cortex-A8)** SoC.
It builds a super-minimal initramfs-based Linux image with a production path
(UBI/UBIFS on NAND, packaged as an `.stu` update) and two development paths
(USB storage, and USB-RNDIS network boot).

The device's own U-Boot on NAND (U-Boot 2014.07) is kept as-is and is what boots
our images.

This layer is consumed as a submodule of the top-level **libretouch** build
repository, which holds `build/conf`, the other layers, and the user
documentation. Layer priority is **15**; the Yocto release is **wrynose** (6.0), and
recipes must stay compatible with it.

## Key files

| File | Purpose |
|---|---|
| `conf/distro/libretouch.conf` | Distro derived from Arago; SBOM/licence bookkeeping and the `LIBRETOUCH_RELEASE` source archiver |
| `conf/machine/include/libretouch-common.inc` | Shared by every machine — SoC, kernel/u-boot baseline, flash geometry, serial console, and `LIBRETOUCH_BOARDS` with the device-tree/boot-name maps derived from it |
| `recipes-core/images/libretouch-image.bb` | Minimal rootfs, UBI/UBIFS output for NAND production |
| `recipes-core/images/libretouch-image.bbappend` | USB debugging image additions with WIC output (wic.xz + wic.bmap) |
| `recipes-core/images/libretouch-image-nand.bb` | The `.stu` update package for the production path |
| `recipes-core/images/libretouch-initramfs.bb` | The initramfs every boot method uses |
| `classes/image_types_stu.bbclass`, `files/build_stu.py` | STU packaging |
| `wic/usbimage-2part.wks` | Disk layout: FAT boot partition + ext4 rootfs |

## Machine config notes (`conf/machine/include/libretouch-common.inc`)

- **SoC**: TI AM3356 (`ti33x`) with Cortex-A8 NEON
- **Kernel**: uImage + FIT image
- **Serial console**: UART3 at 115200, named `ttyO3` (omap-serial, not
  8250_omap's `ttyS3`) because the device's unmodifiable U-Boot env passes
  `console=ttyO3`
- **Flash**: UBIFS with custom NAND geometry (128 KiB PEB, 2048 sub-page)
- Every product uses the same SoC, the same 128 MB of DRAM and the same NAND
  partition map, so all of that lives here rather than in any one machine.

Be mindful of the UBI geometry when changing flash-related settings, and keep
machine changes in `conf/machine/*.conf` and
`conf/machine/include/libretouch-*.inc`. Include order is
`libretouch-common.inc` → machine conf.

## Machines

Machines are named after the **boot method**, not the product and not the
processor module: one machine serves every board. `KERNEL_DEVICETREE` builds and
deploys every board's device tree, and the bootloader loads the one named by the
board's own manufacturing data (`${variant}_${module_type}.dtb`).

Nothing in the build has to know which module a board carries. U-Boot reads the
module strap out of the SoC (`libretouch_module_is_sm2()`, an eFuse bit) early
enough for the SPL to mux the console from it — that is the only difference
between the modules that reaches the bootloader — and puts the answer in
`${module_type}`. One U-Boot defconfig, `am335x_libretouch`, therefore serves
both, and `am335x_libretouch_usbnet` is its netboot counterpart.

`libretouch-common.inc` declares one list, `LIBRETOUCH_BOARDS` — the boards an
image supports, spelled `<product codename>-<module>` exactly as the kernel
names their device trees — and derives `LIBRETOUCH_MODULES`,
`KERNEL_DEVICETREE`, `LIBRETOUCH_BOOT_DTBS` and `STU_BOARD_TAG` from it. Adding
a product is one word in that list plus its `<codename>-<module>.dts`.

`common` is a codename like any other as far as the device trees are concerned:
`LIBRETOUCH_BOOT_BOARDS` is `LIBRETOUCH_BOARDS` plus `common-<module>` for every
module the list mentions, and `common-<module>.dts` is that module's boot-only
tree. U-Boot puts `common` in `${variant}` whenever the board's manufacturing
data names nothing usable, and retries with `common_${module_type}.dtb` when the
product's own tree is not on the medium. Those entries are kept out of
`LIBRETOUCH_BOARDS` proper because they are not products and have no place in
the `.stu` board tag.

Both modules put the micro-USB service port and the USB-A socket on `usb0`
behind the same external mux (`microbdet` reports which is in use, `microbsel`
switches it), so USB boot works the same way on both. SCM additionally enables
`usb1`, a second controller SM2 leaves unused. It goes to the on-board "BCO"
co-processor — an SMSC JukeBlox DM870, which presents a CDC-ECM interface
(`5432:1234`) and is the streaming/network front end on the lisa products. It
needs no board glue beyond `dr_mode = "host"`. `libretouch-common.dtsi` disables
`usb1` for SM2's sake, which is why `scm-common.dtsi` turns it back on.

There are three machines, one per boot method, and each of them serves every
board of either module:

- **libretouch-nand**: For booting from NAND flash, using the original STU
  update file format
- **libretouch-usb**: For booting via USB flash drive — MLO and U-Boot from NAND
  flash; kernel, DTBs and initramfs from a FAT partition; rootfs on a second
  partition (ext4)
- **libretouch-net**: Boots completely over USB RNDIS and TFTP — first
  u-boot-spl, then u-boot, then kernel etc. It works, and it is the only way of
  recovering a bricked device, so keep it working: a change that breaks this
  machine removes the recovery path for every other one.

## Important size limits

- DRAM is only 128 MB, starting at address 0x80000000
- Onboard SRAM is very small; MLO including stack, data and bss must fit

## DTS

When editing `.dts` files, remember that properties must come before subnodes.

## Devtool

For packages set up with devtool, **NEVER** modify the patches in this layer.
**ALWAYS** modify the code in the build repository's `build/workspace/sources/*`
and create a git commit there; bitbake picks that up automatically. Only fold
the result back into `recipes-*/.../*.patch` once the change is final and the
package has been reset out of the workspace.

## Building

bitbake is run from the root of the top-level libretouch repository, inside the
build container its `docs/build.md` describes. How that container is entered is
a property of the developer's machine, not of this layer:

```sh
source setup-environment
MACHINE=libretouch-usb bitbake linux-ti-staging
```

- If you are not asked to work on something on your own, do not build yourself,
  the user will do that.
- If you build yourself, keep console output small — use `tail`.
- All other layers in the build repository's `sources/` are **upstream** and must
  never be edited. Fixes belong here, in a `.bbappend` or a patch.

## Hardware safety

**Never flash anything on the device without explicit approval.** This covers
every write to NAND — `nandwrite`, `flash_erase`, `ubiformat`, `ubiupdatevol`,
`fw_setenv`, `saveenv` at the U-Boot prompt, an STU update, a `dd` to
`/dev/mtd*`, or any other U-Boot command that does one of these. Ask first, every time, for every partition. Approval for one write
is not approval for the next. Read-only inspection needs no approval.

The device's on-flash MLO and U-Boot *can* be rewritten, but as a matter of
policy they are left alone. Our own MLO and U-Boot do boot `spotty_sm2` from
NAND, Ping/Pong selection included, but they implement no `sweup` and none of
the keypad emergency functions, so a device carrying them has lost the stock
installation, update and recovery routes. A bad write to those partitions is
recoverable only through the USB-RNDIS path — which works, but is slow and
involved.

## Clean implementation

meta-libretouch is a clean implementation. No binaries and no copyrighted
material from the original firmware shall ever be added — this includes device
trees, codec configurations and firmware blobs. The miniDSP configurations under
`recipes-bsp/libretouch-firmware/files/` are built from scratch with TI PurePath
Studio and the project files are shipped alongside them; keep it that way.

**NEVER** mention reverse-engineering in any file you write unless
**explicitly** requested.

## Other tools

- Do not look for files outside the workspace unless asked to do so
- Never use `find` on the root path
- Be careful when searching for files in the build folder, it has a huge number
  of files
