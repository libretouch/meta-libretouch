# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Common initramfs root helper for SoundTouch USB boot and netboot"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = "file://init.sh"

S = "${UNPACKDIR}"

do_install() {
    install -d ${D}${base_sbindir}
    install -m 0755 ${UNPACKDIR}/init.sh ${D}${base_sbindir}/libretouch-init.sh
}

# Package the script
FILES:${PN} = "${base_sbindir}/libretouch-init.sh"

# Nothing build-time specific
COMPATIBLE_MACHINE = "^libretouch-(usb|net)$"
