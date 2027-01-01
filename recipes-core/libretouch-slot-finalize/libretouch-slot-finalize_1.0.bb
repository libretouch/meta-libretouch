# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Try and commit a new system on the device's Ping/Pong NAND layout"
DESCRIPTION = "Makes every reset lead back to the previous system until the new one has proved to work, using the slot signatures the bootloader reads."
LICENSE = "GPL-2.0-only"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/GPL-2.0-only;md5=801f80980d171dd6425610833a22dbe6"

SRC_URI = " \
    file://libretouch-slot-finalize.c \
    file://libretouch-slot-finalize.service \
    file://libretouch-slot-begin.service \
    file://libretouch-slot-check \
"

S = "${UNPACKDIR}"

inherit systemd

SYSTEMD_SERVICE:${PN} = "libretouch-slot-begin.service libretouch-slot-finalize.service"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

do_compile() {
    ${CC} ${CFLAGS} ${LDFLAGS} -o libretouch-slot-finalize \
        libretouch-slot-finalize.c
}

do_install() {
    install -d ${D}${sbindir} ${D}${systemd_system_unitdir}
    install -m 0755 libretouch-slot-finalize \
        ${D}${sbindir}/libretouch-slot-finalize
    install -d ${D}${libexecdir}/libretouch
    install -m 0755 ${UNPACKDIR}/libretouch-slot-check \
        ${D}${libexecdir}/libretouch/libretouch-slot-check
    install -m 0644 ${UNPACKDIR}/libretouch-slot-begin.service \
        ${UNPACKDIR}/libretouch-slot-finalize.service \
        ${D}${systemd_system_unitdir}/
}

FILES:${PN} = " \
    ${sbindir}/libretouch-slot-finalize \
    ${libexecdir}/libretouch/libretouch-slot-check \
    ${systemd_system_unitdir}/libretouch-slot-begin.service \
    ${systemd_system_unitdir}/libretouch-slot-finalize.service \
"

RDEPENDS:${PN} = "busybox systemd wireplumber"

# NAND machines only.  This writes kernel slot signatures in NAND, so it has no
# business being buildable -- let alone installable -- for the USB and netboot
# machines, which boot devices whose flash is meant to stay as it is.
# libretouch-image installs it for that machine only.
COMPATIBLE_MACHINE = "^libretouch-nand"
