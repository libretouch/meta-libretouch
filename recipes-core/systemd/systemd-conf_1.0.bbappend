# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "RAM-only journald configuration for SoundTouch"
DESCRIPTION = "Override journald to use volatile (RAM-only) storage and minimize memory usage."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COREBASE}/meta/COPYING.MIT;md5=3da9cfbcb788c80a0384361b4de20420"

inherit features_check
REQUIRED_DISTRO_FEATURES += "usrmerge"

# Override journald.conf with a RAM-optimized version
FILESEXTRAPATHS:prepend := "${THISDIR}/systemd-conf:"

SRC_URI += " \
    file://journald.conf \
    file://watchdog.conf \
"

FILES:${PN} += "${sysconfdir}/systemd/system.conf.d/90-watchdog.conf"

do_install:append() {
	# Install with higher priority number so our settings override the defaults
	install -D -m0644 ${UNPACKDIR}/journald.conf ${D}${systemd_unitdir}/journald.conf.d/99-meta-libretouch-ram.conf
	install -D -m0644 ${UNPACKDIR}/watchdog.conf ${D}${sysconfdir}/systemd/system.conf.d/90-watchdog.conf
}
