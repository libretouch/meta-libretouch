# SPDX-License-Identifier: GPL-2.0-only
FILESEXTRAPATHS:prepend := "${THISDIR}/${PN}:"

# The LibreTouch board support, as a patch series against the SRCREV
# u-boot-ti-staging_2026.01.bb pins.  Regenerate the whole series with
# `git format-patch --no-signature -o <this dir> <SRCREV>..HEAD` from the
# devtool workspace; the numbering is the apply order, so keep it.
#
# No .cfg fragment here.  oe-core's u-boot-configure.inc merges every *.cfg in
# SRC_URI over the defconfig named by UBOOT_MACHINE, which means a fragment
# silently outranks whichever defconfig a machine picked -- and the two
# defconfigs differ precisely in the values such a fragment would carry
# (device tree, board config name, boot command).  Each defconfig is complete
# on its own; leave it that way.
# 0001-0007 are fixes and a driver that stand on their own and touch no
# LibreTouch file; 0008 is the board itself, and 0009-0010 build on it.
SRC_URI += " \
    file://0001-am33xx-do-not-call-uart_soft_reset-where-it-is-not-c.patch \
    file://0002-mtd-rawnand-am335x_spl_bch-give-spl_load-a-usable-pa.patch \
    file://0003-spl-put-the-relocated-stack-below-the-malloc-arena-i.patch \
    file://0004-arm-omap2-read-the-device-type-from-the-right-regist.patch \
    file://0005-am33xx-wait-for-a-clock-domain-to-accept-the-transit.patch \
    file://0006-usb-musb-new-take-the-controller-role-from-the-platf.patch \
    file://0007-adc-add-a-one-shot-driver-for-the-TI-AM335x-TSCADC.patch \
    file://0008-board-libretouch-add-the-Bose-SoundTouch-AM335x-boar.patch \
    file://0009-usb-gadget-survive-the-AM335x-ROM-s-RNDIS-handoff-on.patch \
    file://0010-board-libretouch-boot-the-dual-bank-NAND-layout.patch \
    file://0011-board-libretouch-present-the-eFuse-MAC-on-the-RNDIS-.patch \
    file://0012-board-libretouch-write-the-NAND-write-protect-mux-to.patch \
    file://0013-usb-gadget-ether-let-the-board-supply-the-RNDIS-MAC.patch \
"
