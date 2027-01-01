# SPDX-License-Identifier: GPL-2.0-only
FILESEXTRAPATHS:prepend := "${THISDIR}/${PN}:"
SRC_URI += " \
    file://0001-ARM-dts-ti-add-complete-SoundTouch-20-SM2-support.patch \
    file://0002-regulator-add-ON-Semiconductor-NCP6922C-PMIC-driver.patch \
    file://0003-input-add-SoundTouch-20-input-support.patch \
    file://0004-drm-ssd130x-support-SSD132x-panel-offsets-and-timing.patch \
    file://0005-drm-solomon-preserve-boot-image-on-request.patch \
    file://0006-usb-musb-add-GPIO-muxed-OTG-support-and-suspend-hand.patch \
    file://0007-ARM-ti-add-SM2-suspend-support.patch \
    file://0008-ASoC-add-SoundTouch-20-SM2-audio-support.patch \
    file://0009-ARM-dts-ti-add-lisa_scm-and-the-SCM-USB-A-host-port.patch \
    file://0010-ASoC-libretouch-serve-the-SCM-module-from-the-same-m.patch \
    file://0011-ARM-dts-ti-wire-up-lisa-scm-USB-roles-ethernet-and-a.patch \
    file://0012-net-usb-preserve-legacy-CDC-behavior-for-DM870.patch \
    file://0013-ARM-dts-ti-add-mojo_sm2-and-rhino_sm2.patch \
    file://0014-ARM-dts-ti-stop-claiming-GPMC_WPN-for-NAND-on-SM2.patch \
    file://0015-ASoC-ti-davinci-mcasp-quieten-the-LibreTouch-diagnos.patch \
    file://0016-ASoC-libretouch-keep-Rhino-converters-active.patch \
    file://0017-ASoC-aic3256-preserve-firmware-power-policy.patch \
    file://0018-ASoC-aic3256-commit-adaptive-volume-buffers.patch \
    file://0019-ASoC-aic3256-publish-the-playback-volume-dB-scale.patch \
    file://0020-ASoC-libretouch-let-mute-settle-before-resetting-the-converters.patch \
    file://0021-ASoC-aic3256-write-consecutive-registers-in-one-go.patch \
    file://0022-Bluetooth-hci_ll-load-the-firmware-at-the-operational.patch \
    file://0023-ARM-dts-ti-keep-the-OLED-lit-while-the-kernel-starts.patch \
    file://0024-Bluetooth-hci_event-use-P-256-keys-without-Secure-Co.patch \
"
# Kernel configuration for the libretouch machines is declared by the machine
# confs: one shared baseline (LIBRETOUCH_KERNEL_DEFCONFIG) plus whatever
# fragments a machine lists in LIBRETOUCH_KERNEL_FRAGMENTS.  Machine knowledge
# lives there, not here.  Fragments are merged in list order, so a later one can
# override an earlier one.
KERNEL_DEFCONFIG = "${@'file://' + d.getVar('LIBRETOUCH_KERNEL_DEFCONFIG') if d.getVar('LIBRETOUCH_KERNEL_DEFCONFIG') else 'file://defconfig'}"
SRC_URI += "${@' '.join('file://' + f for f in (d.getVar('LIBRETOUCH_KERNEL_FRAGMENTS') or '').split())}"
KERNEL_CONFIG_FRAGMENTS += "${@' '.join(d.getVar('UNPACKDIR') + '/' + f for f in (d.getVar('LIBRETOUCH_KERNEL_FRAGMENTS') or '').split())}"

# meta-ti's do_configure starts from ${UNPACKDIR}/defconfig unconditionally, and
# its ti33x/defconfig outranks anything we could ship under that plain name in
# the FILESPATH lookup -- hence the distinct file name plus this copy.
# Machines without LIBRETOUCH_KERNEL_DEFCONFIG (e.g. beaglebone) are unaffected.
do_configure:prepend() {
	if [ -n "${LIBRETOUCH_KERNEL_DEFCONFIG}" ] && [ -e ${UNPACKDIR}/${LIBRETOUCH_KERNEL_DEFCONFIG} ]; then
		install -m 0644 ${UNPACKDIR}/${LIBRETOUCH_KERNEL_DEFCONFIG} ${UNPACKDIR}/defconfig
	fi
}

# Disable creation of srcipk package
CREATE_SRCIPK:forcevariable = "0"

# uImage build calls mkimage directly from the kernel Makefile;
# ensure the host tool is available in the sysroot.
DEPENDS += "u-boot-tools-native"

# === Device tree names the bootloader asks for ===
#
# U-Boot loads <variant>_<module_type>.dtb, the two words it read off the board
# joined with an underscore, while the kernel builds and deploys them
# hyphenated.  The NAND and USB images rename on the way in -- see
# LIBRETOUCH_BOOT_DTBS in libretouch-common.inc -- but the netboot machines have
# no image to rename anything in: their TFTP server is handed the deploy
# directory as it stands.  So put a copy of each tree there under the name
# U-Boot asks for as well, and every boot path ends up spelling it the same way.
do_deploy:append() {
	for pair in ${LIBRETOUCH_BOOT_DTBS}; do
		src=$(echo $pair | cut -d: -f1)
		dst=$(echo $pair | cut -d: -f2)
		if [ -e "${DEPLOYDIR}/$src" ]; then
			install -m 0644 "${DEPLOYDIR}/$src" "${DEPLOYDIR}/$dst"
		else
			bbwarn "LIBRETOUCH_BOOT_DTBS names $src, which was not deployed"
		fi
	done
}

# No kernel image in the root filesystem.  kernel-base RRECOMMENDS it, so every
# image that carries modules would otherwise get /boot/uImage too -- 3.4 MB of
# XZ that does not compress any further, and that no boot path reads: NAND
# boots the kernel from its own MTD partition, the network boot over TFTP and
# the USB boot from the FAT partition.  The device trees under /boot, which the
# stock bootloader does read on a NAND boot, are kernel-devicetree's and stay.
RRECOMMENDS:${KERNEL_PACKAGE_NAME}-base = ""
