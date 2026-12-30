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
    file://libretouch-http-order.conf \
    file://libretouch-after-web.conf \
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

    # The order of the second stage: the wired network, the web page, and
    # then the rest, which takes the processor for some ten seconds.
    install -D -m 0644 ${UNPACKDIR}/libretouch-http-order.conf \
        ${D}${systemd_system_unitdir}/libretouch-http.service.d/libretouch-order.conf
    for unit in libretouch-coldplug systemd-resolved systemd-timesyncd; do
        install -D -m 0644 ${UNPACKDIR}/libretouch-after-web.conf \
            ${D}${systemd_system_unitdir}/$unit.service.d/libretouch-order.conf
    done
}

FILES:${PN} = "${systemd_system_unitdir}"

RDEPENDS:${PN} = "systemd"
