# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "LVGL test program that plays an animated GIF on the SoundTouch OLED display"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://libretouch-gif-player.c \
    file://libretouch.gif \
"

DEPENDS = "lvgl libdrm"

# The animation to try it with.
FILES:${PN} += "${datadir}/libretouch/libretouch.gif"

inherit pkgconfig

S = "${UNPACKDIR}"

do_compile() {
    # LVGL's DRM headers include <xf86drmMode.h>, which needs libdrm's own
    # include directory, so libdrm's cflags are passed alongside lvgl's.
    # libdrm is also linked directly so the drmMode* symbols used by
    # liblvgl.so's DRM/KMS driver resolve in the final executable.
    ${CC} ${CFLAGS} `pkg-config --cflags lvgl libdrm` \
        -o libretouch-gif-player libretouch-gif-player.c \
        `pkg-config --libs lvgl libdrm` ${LDFLAGS}
}

do_install() {
    install -d ${D}${bindir}
    install -m 0755 libretouch-gif-player ${D}${bindir}/libretouch-gif-player

    install -d ${D}${datadir}/libretouch
    install -m 0644 ${UNPACKDIR}/libretouch.gif \
        ${D}${datadir}/libretouch/libretouch.gif
}

COMPATIBLE_MACHINE = "^libretouch-"
