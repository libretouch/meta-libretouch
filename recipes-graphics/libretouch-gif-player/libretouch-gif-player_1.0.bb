# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "LVGL test program that plays an animated GIF on the SoundTouch OLED display"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://libretouch-gif-player.c \
    file://libretouch.gif \
"

DEPENDS = "lvgl libdrm"

FILES:${PN} += "${datadir}/libretouch/boot-splash.gif"

inherit pkgconfig

S = "${WORKDIR}"

do_compile() {
    # liblvgl.so compiles in DRM/KMS support but its own cmake link step
    # doesn't add -ldrm (its config header is patched in after cmake's
    # configure step already decided the link libraries), leaving drmMode*
    # symbols undefined in liblvgl.so. Link libdrm here directly so the
    # final executable resolves them.
    ${CC} ${CFLAGS} `pkg-config --cflags lvgl` \
        -o libretouch-gif-player libretouch-gif-player.c \
        `pkg-config --libs lvgl libdrm` ${LDFLAGS}
}

do_install() {
    install -d ${D}${bindir}
    install -m 0755 libretouch-gif-player ${D}${bindir}/libretouch-gif-player

    install -d ${D}${datadir}/libretouch
    install -m 0644 ${WORKDIR}/libretouch.gif \
        ${D}${datadir}/libretouch/boot-splash.gif
}

COMPATIBLE_MACHINE = "^libretouch-"
