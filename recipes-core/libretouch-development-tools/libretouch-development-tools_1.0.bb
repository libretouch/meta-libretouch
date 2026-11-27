# SPDX-License-Identifier: MIT
SUMMARY = "Development helper scripts for libretouch images"
DESCRIPTION = "Installs scripts used while developing libretouch."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = "file://setup-opkg"

S = "${UNPACKDIR}"

do_install() {
    install -d ${D}${sbindir}
    install -m 0755 ${UNPACKDIR}/setup-opkg ${D}${sbindir}/setup-opkg
}

FILES:${PN} = "${sbindir}/setup-opkg"

COMPATIBLE_MACHINE = "^libretouch-(usb|net)$"
