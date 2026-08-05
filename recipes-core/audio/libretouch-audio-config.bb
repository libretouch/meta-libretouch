# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "ALSA configuration for the SM2 audio stack"
DESCRIPTION = "Configure ALSA plug plugin for 46.875 kHz sample rate conversion and provide AIC3256 DSP firmware"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = "file://asound.conf \
           file://libretouch-audio.conf \
"

S = "${WORKDIR}"

do_install() {
    install -d ${D}${sysconfdir}
    install -m 0644 ${WORKDIR}/asound.conf ${D}${sysconfdir}/asound.conf
    install -d ${D}${sysconfdir}/modules-load.d
    install -m 0644 ${WORKDIR}/libretouch-audio.conf \
        ${D}${sysconfdir}/modules-load.d/libretouch-audio.conf
}

FILES:${PN} = " \
    ${sysconfdir}/asound.conf \
    ${sysconfdir}/modules-load.d/libretouch-audio.conf \
"

CONFFILES:${PN} = " \
    ${sysconfdir}/asound.conf \
    ${sysconfdir}/modules-load.d/libretouch-audio.conf \
"
