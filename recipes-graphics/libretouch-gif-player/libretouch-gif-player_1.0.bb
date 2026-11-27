# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "LVGL test program that plays an animated GIF on the SoundTouch OLED display"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://libretouch-gif-player.c \
    file://libretouch.gif \
"

DEPENDS = "lvgl libdrm"

# The artwork is packaged separately from the player.  libretouch-displayd
# decodes the GIF itself and needs only the asset; without this split it would
# have to depend on an LVGL/DRM player it never runs, which also drags lvgl
# into an image that otherwise has no use for it.
PACKAGE_BEFORE_PN = "libretouch-boot-splash-image"
FILES:libretouch-boot-splash-image = "${datadir}/libretouch/boot-splash.gif"

inherit pkgconfig

S = "${UNPACKDIR}"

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
    install -m 0644 ${UNPACKDIR}/libretouch.gif \
        ${D}${datadir}/libretouch/boot-splash.gif
}

COMPATIBLE_MACHINE = "^libretouch-"
