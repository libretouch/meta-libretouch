# SPDX-License-Identifier: MIT
SUMMARY = "Two-stage boot: playback, keys and display before everything else"
DESCRIPTION = "Installs the default target, which holds only what makes the \
box a speaker, and the service that starts multi-user.target after it."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://libretouch-first-stage.target \
    file://libretouch-second-stage.service \
    file://libretouch-coldplug.service \
"

S = "${UNPACKDIR}"

inherit allarch systemd

# The target is made the default by SYSTEMD_DEFAULT_TARGET in the image, and
# pulls in the second stage by itself.
SYSTEMD_SERVICE:${PN} = "libretouch-coldplug.service"

do_install() {
    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${UNPACKDIR}/libretouch-first-stage.target \
        ${UNPACKDIR}/libretouch-second-stage.service \
        ${UNPACKDIR}/libretouch-coldplug.service \
        ${D}${systemd_system_unitdir}/
}

FILES:${PN} = "${systemd_system_unitdir}"

RDEPENDS:${PN} = "systemd"
