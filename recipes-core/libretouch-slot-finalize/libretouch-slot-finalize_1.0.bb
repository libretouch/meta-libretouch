# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Commit a successful boot on the device's Ping/Pong NAND layout"
DESCRIPTION = "Promotes the kernel slot just booted to the active one and demotes the previously active slot, using the slot signatures the bootloader reads."
LICENSE = "GPL-2.0-only"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/GPL-2.0-only;md5=801f80980d171dd6425610833a22dbe6"

SRC_URI = " \
    file://libretouch-slot-finalize.c \
    file://libretouch-slot-finalize.service \
"

S = "${UNPACKDIR}"

inherit systemd

SYSTEMD_SERVICE:${PN} = "libretouch-slot-finalize.service"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

do_compile() {
    ${CC} ${CFLAGS} ${LDFLAGS} -o libretouch-slot-finalize \
        libretouch-slot-finalize.c
}

do_install() {
    install -d ${D}${sbindir} ${D}${systemd_system_unitdir}
    install -m 0755 libretouch-slot-finalize \
        ${D}${sbindir}/libretouch-slot-finalize
    install -m 0644 ${UNPACKDIR}/libretouch-slot-finalize.service \
        ${D}${systemd_system_unitdir}/libretouch-slot-finalize.service
}

FILES:${PN} = " \
    ${sbindir}/libretouch-slot-finalize \
    ${systemd_system_unitdir}/libretouch-slot-finalize.service \
"

RDEPENDS:${PN} = "systemd"

# NAND machines only.  This writes kernel slot signatures in NAND, so it has no
# business being buildable -- let alone installable -- for the USB and netboot
# machines, which boot devices whose flash is meant to stay as it is.
# libretouch-image-nand.bb is the only image that installs it.
COMPATIBLE_MACHINE = "^libretouch-nand"
