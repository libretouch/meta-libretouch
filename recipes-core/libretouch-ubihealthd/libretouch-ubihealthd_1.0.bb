# SPDX-License-Identifier: MIT
SUMMARY = "Run ubihealthd so UBI scrubbing does not wait for a read"
DESCRIPTION = "UBI only repairs a block once a read of it reports corrected \
bits, so data that is never read is never checked and drifts unnoticed. \
ubihealthd walks the physical eraseblocks itself, asking the kernel to read \
each one in turn, which turns UBI's read-triggered scrubbing into a slow \
continuous sweep.  This recipe contributes only the systemd unit; the daemon \
comes from mtd-utils."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = "file://ubihealthd.service"

inherit systemd

SYSTEMD_SERVICE:${PN} = "ubihealthd.service"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

# ubihealthd lives in mtd-utils-ubifs.  It needs the UBI_IOCRPEB ioctl, which
# reached the kernel in 4.11 -- comfortably older than anything we build.
RDEPENDS:${PN} = "mtd-utils-ubifs systemd"

do_install() {
    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${WORKDIR}/ubihealthd.service \
        ${D}${systemd_system_unitdir}/ubihealthd.service
}

FILES:${PN} = "${systemd_system_unitdir}/ubihealthd.service"

COMPATIBLE_MACHINE = "^libretouch-"
