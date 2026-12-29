# SPDX-License-Identifier: MIT
SUMMARY = "Run ubihealthd so UBI scrubbing does not wait for a read"
DESCRIPTION = "UBI only repairs a block once a read of it reports corrected \
bits, so data that is never read is never checked and drifts unnoticed. \
ubihealthd walks the physical eraseblocks itself, asking the kernel to read \
each one in turn, which turns UBI's read-triggered scrubbing into a slow \
continuous sweep.  This recipe contributes the systemd units and the attach \
helper that put one sweep on every root filesystem slot, not just the one the \
running system booted from; the daemon comes from mtd-utils."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://ubihealthd@.service \
    file://libretouch-ubi-attach.service \
    file://libretouch-ubi-attach.timer \
    file://libretouch-ubi-attach \
    file://99-libretouch-ubi-scrub.rules \
"

S = "${UNPACKDIR}"

inherit systemd

# Only the attach helper is enabled here.  The scrubbers are template instances
# pulled in by udev once a device exists, so there is nothing static to enable
# for them and nothing left running on a machine that attaches none.
# The attach helper waits for its timer: it scans a whole slot, which would
# only slow the boot down.
SYSTEMD_SERVICE:${PN} = "libretouch-ubi-attach.timer"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

# ubihealthd, ubiattach and ubidetach all live in mtd-utils-ubifs.  ubihealthd
# needs the UBI_IOCRPEB ioctl, which reached the kernel in 4.11 -- comfortably
# older than anything we build.
RDEPENDS:${PN} = "mtd-utils-ubifs systemd"

do_install() {
    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${UNPACKDIR}/ubihealthd@.service \
        ${D}${systemd_system_unitdir}/ubihealthd@.service
    install -m 0644 ${UNPACKDIR}/libretouch-ubi-attach.service \
        ${D}${systemd_system_unitdir}/libretouch-ubi-attach.service
    install -m 0644 ${UNPACKDIR}/libretouch-ubi-attach.timer \
        ${D}${systemd_system_unitdir}/libretouch-ubi-attach.timer

    install -d ${D}${sbindir}
    install -m 0755 ${UNPACKDIR}/libretouch-ubi-attach \
        ${D}${sbindir}/libretouch-ubi-attach

    # /lib/udev/rules.d rather than /etc: this rule comes with the package, and
    # the /etc copy is where an installation overrides one.
    install -d ${D}${nonarch_base_libdir}/udev/rules.d
    install -m 0644 ${UNPACKDIR}/99-libretouch-ubi-scrub.rules \
        ${D}${nonarch_base_libdir}/udev/rules.d/99-libretouch-ubi-scrub.rules
}

FILES:${PN} = " \
    ${systemd_system_unitdir}/ubihealthd@.service \
    ${systemd_system_unitdir}/libretouch-ubi-attach.service \
    ${systemd_system_unitdir}/libretouch-ubi-attach.timer \
    ${sbindir}/libretouch-ubi-attach \
    ${nonarch_base_libdir}/udev/rules.d/99-libretouch-ubi-scrub.rules \
"

COMPATIBLE_MACHINE = "^libretouch-"
