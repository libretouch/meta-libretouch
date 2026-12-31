# SPDX-License-Identifier: GPL-2.0-only
#
# Everything shared by every libretouch machine: the SoC, the kernel and U-Boot
# baselines, the console, the NAND/UBI geometry, and the list of boards an image
# supports.  All SoundTouch boards use the same AM3356, the same 128 MB of DRAM
# and the same NAND partition map, and both processor modules run the same
# U-Boot, so all of that belongs here rather than in any one machine.
#
# Machines therefore differ by boot method alone -- libretouch-nand,
# libretouch-usb, libretouch-net -- and each one requires this file.

require conf/machine/include/ti-soc.inc
SOC_FAMILY:append = ":ti33x"

DEFAULTTUNE ?= "armv7athf-neon"
require conf/machine/include/arm/armv7a/tune-cortexa8.inc

require conf/machine/include/ti-bsp.inc


KERNEL_IMAGETYPE = "uImage"

# === Kernel configuration ===
# Every machine is the same SoC on the same mainboard, so they share one
# baseline: linux-ti-staging/libretouch-defconfig, which replaces meta-ti's ti33x
# defconfig (that one only points at multi_v7_defconfig).  Boot-method and
# board differences are expressed as fragments merged on top -- each machine
# conf appends the ones it needs to LIBRETOUCH_KERNEL_FRAGMENTS, so the kernel
# bbappend needs no knowledge of machines at all.
#
# Both variables are consumed by linux-ti-staging_6.18.bbappend.  They are not
# KERNEL_DEFCONFIG/KERNEL_CONFIG_FRAGMENTS directly because those would also
# apply to every other kernel recipe in the tree (meta-ti's 6.6 recipe, which
# has no idea about our files, is parsed too and would fail).
LIBRETOUCH_KERNEL_DEFCONFIG ?= "libretouch-defconfig"

# Everything the platform needs is in the defconfig itself; NAND boot adds no
# fragments at all.  The other machines append theirs in their own confs --
# including libretouch-nfs.cfg, which puts back the NFS client the defconfig
# deliberately leaves out.
LIBRETOUCH_KERNEL_FRAGMENTS ?= ""

KERNEL_DEVICETREE_PREFIX = ""

# === Boards ===
# The boards an image supports, named exactly as the kernel names their device
# trees: <product codename>-<processor module>.  One machine serves all of them
# regardless of the module, because the bootloader is the same binary on both
# and picks the tree at run time from the board's own manufacturing data.  So
# adding a product is one word here plus its <codename>-<module>.dts.
#
# Codenames must not contain a "-": the underscored name U-Boot asks for is
# derived from these by replacing the separator.
LIBRETOUCH_BOARDS ?= "spotty-sm2 mojo-sm2 rhino-sm2 lisa-scm"

# The processor modules those boards carry, in order of first appearance.
LIBRETOUCH_MODULES ?= "${@' '.join(dict.fromkeys(b.rpartition('-')[2] for b in (d.getVar('LIBRETOUCH_BOARDS') or '').split()))}"

# === Device trees ===
# "common" is a product codename like any other as far as the boot path is
# concerned: it is what U-Boot puts in ${variant} when the board's
# manufacturing data names no product it can use, and common-<module>.dts is
# that module's boot-only tree, which every board carrying it can boot.  Adding
# those trees to the list here rather than special-casing them below is what
# keeps the naming uniform all the way from the kernel Makefile to the
# bootloader command.  They are deliberately not part of LIBRETOUCH_BOARDS,
# because they are not products and have no business in the .stu board tag.
LIBRETOUCH_BOOT_BOARDS ?= "${LIBRETOUCH_BOARDS} ${@' '.join('common-' + m for m in (d.getVar('LIBRETOUCH_MODULES') or '').split())}"

# kernel-devicetree.bbclass builds and deploys every entry.
KERNEL_DEVICETREE = "${@' '.join('ti/omap/' + b + '.dtb' for b in (d.getVar('LIBRETOUCH_BOOT_BOARDS') or '').split())}"

# Both the NAND and the USB boot paths let the bootloader choose the tree:
#     ubifsload ${loadaddr} /boot/${variant}_${module_type}.dtb
#     fatload usb 0:1 ${loadaddr} ${variant}_${module_type}.dtb
# where U-Boot fills in ${variant} from the manufacturing data and
# ${module_type} from the SoC's module strap (e.g. "spotty" + "sm2" ->
# spotty_sm2.dtb).  That is what makes one image serve every board.
#
# Each entry is "<dtb built by the kernel>:<name the bootloader asks for>" --
# the same two words, hyphenated as the kernel names its trees and underscored
# as U-Boot asks for them.  The name on the left is the basename, without the
# ti/omap/ prefix, because kernel-devicetree.bbclass strips it when deploying.
LIBRETOUCH_BOOT_DTBS ?= "${@' '.join('{b}.dtb:{u}.dtb'.format(b=b, u=b.replace('-', '_')) for b in (d.getVar('LIBRETOUCH_BOOT_BOARDS') or '').split())}"

# The .stu rootfs revision carries a board tag naming the products an image is
# good for; the original updater's own images use the same "+"-joined form,
# e.g. "sm2/spotty+mojo+binky".  Ours serve both modules, so the tag is one
# such group per module: "sm2/spotty+scm/lisa".
STU_BOARD_TAG ?= "${@'+'.join('%s/%s' % (m, '+'.join(b.rpartition('-')[0] for b in (d.getVar('LIBRETOUCH_BOARDS') or '').split() if b.rpartition('-')[2] == m)) for m in (d.getVar('LIBRETOUCH_MODULES') or '').split())}"

UBOOT_ARCH = "arm"

# One defconfig for every board and both processor modules.  The modules route
# the UART3 console to different balls, and the SPL has to mux those before it
# can print anything -- but it reads the module strap out of the SoC to decide,
# so that difference never reaches the build.  libretouch-net replaces this with
# the netboot defconfig, which is a different boot method, not a different board.
UBOOT_MACHINE = "am335x_libretouch_config"

UBOOT_ENTRYPOINT = "0x80008000"
UBOOT_LOADADDRESS = "0x80008000"

SPL_BINARY = "MLO"
UBOOT_SUFFIX = "img"

# Use the expected value of the ubifs filesystem's volume name in the kernel
# and u-boot.
UBI_VOLNAME = "rootfs"

EXTRA_IMAGEDEPENDS += "virtual/bootloader u-boot-mkimage"


MACHINE_ESSENTIAL_EXTRA_RRECOMMENDS += "amx3-cm3"

# === Wireless firmware ===
# An SM2 module carries the WiFi/BT companion itself, so its firmware is needed
# on every SM2 board -- but it arrives through libretouch-firmware, which
# RDEPENDS on meta-ti's wl18xx-fw (WiFi), bt-fw (the TIInit_*.bts the WiLink BT
# loads over HCI) and wlconf.  Nothing here recommends linux-firmware-wl12xx:
#
#   - it is the wrong part.  That package ships wl12*, i.e. WiLink 6/7
#     (wl1251/wl1271) firmware; the module carries a WiLink 8, declared
#     "ti,wl1835-st" in the device tree and driven by CONFIG_WL18XX.
#   - it drags in linux-firmware-wlcommon, which ships its own
#     ti-connectivity/wl127x-nvs.bin and wl1271-nvs.bin -- the same two paths
#     libretouch-firmware installs its NVS placeholder at.  opkg fails
#     do_rootfs on the clash (check_data_file_clashes).  As a recommendation it
#     was usually dropped before ever being installed, so the collision only
#     surfaced when an unrelated change to the image's package set let it
#     through: latent, not fixed.
#
# An SCM board has no SDIO-attached radio -- its wireless companion is on SPI0
# -- and wants none of this either.

# List common SoC features, may need to add touchscreen for specific machines
MACHINE_FEATURES = "apm usbgadget usbhost vfat ext2 alsa"

# oe-core's base.bbclass unconditionally backfills "pulseaudio" into
# DISTRO_FEATURES unless it's listed here (see oe.utils.features_backfill()
# and DISTRO_FEATURES_BACKFILL in bitbake.conf). Arago's distro conf opts out
# of "ptest x11" only, so pulseaudio would silently end up enabled and
# recipes like mpg123 prefer it over alsa, requiring a running pulseaudio
# daemon we don't ship. We only want direct ALSA output on this device.
# An append, so it survives Arago's plain assignment of the same variable.
DISTRO_FEATURES_OPTED_OUT:append = " pulseaudio"

# Descriptions of the GLib libraries for scripting languages.  Nothing on the
# device reads them.
DISTRO_FEATURES_OPTED_OUT:append = " gobject-introspection-data"

# === Image output formats ===
# Which formats an image is built in follows the boot medium, so each machine
# assigns IMAGE_FSTYPES outright and no image recipe sets it.
#
# One entry cannot be handled that way: bitbake.conf parses the distro conf
# *after* the machine conf, and Arago's appends tar.xz.md5sum -- which also
# drags a tar.xz along with it.  Only an override operator can undo that, since
# those are applied when the variable is expanded rather than at assignment.
# Dropping it here leaves the machines with the final say under any distro.
IMAGE_FSTYPES:remove = "tar.xz.md5sum"


# The console is UART3.  The device's on-flash U-Boot environment hardcodes
# "console=ttyO3,115200n8" and must not be modified, so the kernel has to
# provide ttyO3 -- i.e. the omap-serial driver, not 8250_omap (which would
# enumerate the same UART as ttyS3).  CONFIG_SERIAL_OMAP is set in
# libretouch-defconfig for that reason.
SERIAL_CONSOLES = "115200;ttyO3"

# UBI information.  Note that this is board and kernel specific.  Changes
# in your kernel port may require changes in these variables.  For more
# details about this board please see
# http://processors.wiki.ti.com/index.php/UBIFS_Support

# do ubiattach /dev/ubi_ctrl -m 7 -O 2048
# From dmesg:
# UBI: smallest flash I/O unit:    2048
# UBI: logical eraseblock size:    126976 bytes
#
# NAND.File-System-Ping/Pong are 96 MiB = 768 PEBs each, and an autoresized
# rootfs volume gets whatever UBI has left after two deductions.
#
# The first is fixed overhead: 2 PEBs for the layout volume, one held by the
# EBA layer and one by wear levelling -- 4 in all.
#
# The second is the bad-eraseblock reserve, and it is figured from the whole
# 256 MiB chip (2048 PEBs), not from this partition: bad blocks are not spread
# evenly, so the worst case puts the chip's entire allowance inside whichever
# partition is being attached.  That is
# 2048 * MTD_UBI_BEB_LIMIT(20) / 1024 = 40 PEBs.  UBI then hands one of them
# back for every block already bad, which leaves the volume the same size on a
# pristine part as on a worn one:
#
#     768 - 4 - (40 - bad) - bad = 724 LEBs
#
# That 724 is a ceiling, not the size the rootfs volume is given.  The volume
# is sized to the filesystem plus a little slack by image_types_ubi_sized, so
# what is left of the partition stays in UBI's hands for wear levelling and bad
# block replacement rather than being locked up in a volume that will not use
# it.  The ceiling is what the measuring pass is built against and what that
# sizing is capped at.
#
# Every product shares this partition map, so one image's geometry serves all
# of them.
LIBRETOUCH_UBI_LEB_SIZE = "126976"
LIBRETOUCH_UBI_MAX_LEBS = "724"

# Spelled apart from the -c so that image_types_ubi_sized can build the same
# filesystem again at a different maximum without editing a flag out of a
# string.
LIBRETOUCH_MKUBIFS_BASE = "-F -m 2048 -e ${LIBRETOUCH_UBI_LEB_SIZE}"

MKUBIFS_ARGS ?= "${LIBRETOUCH_MKUBIFS_BASE} -c ${LIBRETOUCH_UBI_MAX_LEBS}"

# do ubiattach /dev/ubi_ctrl -m 7 -O 2048
# from dmesg:
# UBI: smallest flash I/O unit:    2048
# UBI: physical eraseblock size:   131072 bytes (128 KiB)
# UBI: sub-page size:              512
# UBI: VID header offset:          2048 (aligned 2048)
#   The on-flash UBI was created with -O 2048, so we must match it.
UBINIZE_ARGS ?= "-m 2048 -p 128KiB -s 512 -O 2048"
