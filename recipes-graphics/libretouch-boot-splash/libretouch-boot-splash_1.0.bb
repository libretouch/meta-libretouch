# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Show the libretouch boot splash on the OLED"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://libretouch-boot-splash \
    file://libretouch-boot-splash.service \
"

inherit systemd

SYSTEMD_SERVICE:${PN} = "libretouch-boot-splash.service"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

RDEPENDS:${PN} = "libretouch-gif-player libdrm-tests systemd"

do_install() {
    install -d ${D}${sbindir}
    install -m 0755 ${WORKDIR}/libretouch-boot-splash \
        ${D}${sbindir}/libretouch-boot-splash

    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${WORKDIR}/libretouch-boot-splash.service \
        ${D}${systemd_system_unitdir}/libretouch-boot-splash.service
}

COMPATIBLE_MACHINE = "^libretouch-"
