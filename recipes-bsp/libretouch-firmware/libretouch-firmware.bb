# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Board firmware bundle for the SoundTouch boards"
DESCRIPTION = "Installs a zero-filled WiLink NVS placeholder (wl127x-nvs.bin) and \
 declares runtime dependencies on the meta-ti connectivity firmware packages \
 (wl18xx-fw, bt-fw, wlconf) for all machines. \
 \
 It also installs the clean libretouch miniDSP configurations loaded by the \
 AIC3256 codec driver through the DT 'firmware-name' property: one per \
 processor module, one for each board with a voicing of its own, plus a link \
 per board under the name that board's device tree asks for. \
 They are clean-room implementations built from scratch with TI PurePath Studio. \
 The PurePath project files are also contained for reference (*.pfw)."

# The recipe metadata and NVS placeholder are MIT licensed. The generated
# miniDSP configuration is GPL-2.0-only.
LICENSE = "MIT & GPL-2.0-only"
LIC_FILES_CHKSUM = " \
    file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302 \
    file://${COMMON_LICENSE_DIR}/GPL-2.0-only;md5=801f80980d171dd6425610833a22dbe6 \
"

# NVS calibration data.  One machine serves every board of a module family, so
# a board needing its own wl127x-nvs.bin would have to be told apart at runtime
# rather than at build time; the placeholder below is shared for now.
SRC_URI = " \
    file://wl127x-nvs.bin \
    file://libretouch-sm2-normal.cfg \
    file://sm2_simple.pfw \
    file://libretouch-spotty-sm2-normal.cfg \
    file://spotty_sm2.pfw \
    file://libretouch-scm-normal.cfg \
"

# The miniDSP programs are per processor module, not per product.  The codec
# does the same job on every board that drives the module's own converter
# chain, and the SCM program differs from the SM2 one in a single register, so
# there are two programs rather than a dozen.  Each board still gets a link
# under the name its device tree asks for: that keeps the per-product name free
# for a real tuning later -- drop the file in, the link goes away -- without
# duplicating the same program under it today.
#
# spotty_sm2 has such a tuning: its own program with speaker voicing,
# loudness compensation, mono bass and limiters (see SM2-DSP.md).  It is
# installed under its own name and linked like the others.
#
# Three boards are deliberately absent.  bardeen_sm2 and binky_sm2 do not
# enable the AIC3256 at all, and burns_sm2 drives its own amplifier, so none of
# them should quietly load a program written for the module's converters.
LIBRETOUCH_DSP_BOARDS_SM2 ?= "mojo_sm2 rhino_sm2"
LIBRETOUCH_DSP_BOARDS_SCM ?= "spotty_scm mojo_scm lisa_scm taigan_scm"

S = "${UNPACKDIR}"

do_compile() {
    :
}

do_install() {
    install -d ${D}${nonarch_base_libdir}/firmware/ti-connectivity
    install -d ${D}${nonarch_base_libdir}/firmware

    install -m 0644 ${S}/wl127x-nvs.bin \
        ${D}${nonarch_base_libdir}/firmware/ti-connectivity/wl127x-nvs.bin
    ln -sf wl127x-nvs.bin \
        ${D}${nonarch_base_libdir}/firmware/ti-connectivity/wl1271-nvs.bin

    install -m 0644 ${S}/libretouch-sm2-normal.cfg \
        ${D}${nonarch_base_libdir}/firmware/libretouch-sm2-normal.cfg
    install -m 0644 ${S}/libretouch-scm-normal.cfg \
        ${D}${nonarch_base_libdir}/firmware/libretouch-scm-normal.cfg
    install -m 0644 ${S}/libretouch-spotty-sm2-normal.cfg \
        ${D}${nonarch_base_libdir}/firmware/libretouch-spotty-sm2-normal.cfg
    ln -sf libretouch-spotty-sm2-normal.cfg \
        ${D}${nonarch_base_libdir}/firmware/spotty_sm2_normal.cfg

    # $board, not braces: bitbake would expand a braced name at parse time.
    for board in ${LIBRETOUCH_DSP_BOARDS_SM2}; do
        ln -sf libretouch-sm2-normal.cfg \
            ${D}${nonarch_base_libdir}/firmware/$board\_normal.cfg
    done
    for board in ${LIBRETOUCH_DSP_BOARDS_SCM}; do
        ln -sf libretouch-scm-normal.cfg \
            ${D}${nonarch_base_libdir}/firmware/$board\_normal.cfg
    done
}

# The wildcard covers both programs and every board link, so the board lists
# above stay the only place a new board has to be named.
FILES:${PN} = " \
    ${nonarch_base_libdir}/firmware/*.cfg \
    ${nonarch_base_libdir}/firmware/ti-connectivity/wl127x-nvs.bin \
    ${nonarch_base_libdir}/firmware/ti-connectivity/wl1271-nvs.bin \
"

# Runtime dependencies on meta-ti firmware packages (all machines)
RDEPENDS:${PN} = " \
    wl18xx-fw \
    bt-fw \
    wlconf \
"
