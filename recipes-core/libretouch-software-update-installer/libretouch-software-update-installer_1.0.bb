# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Clean-room installer for network software updates"
DESCRIPTION = "Speaks the device's software-update IPC, validates the streamed STU, and writes only the inactive kernel and rootfs NAND slots."
LICENSE = "GPL-2.0-only"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/GPL-2.0-only;md5=801f80980d171dd6425610833a22dbe6"

SRC_URI = "file://software-update-installer.c"

S = "${UNPACKDIR}"

# The executable runs in the userspace already on the device, before libretouch
# is installed, so it must not depend on that userspace's dynamic loader or its
# libc version.
do_compile() {
    ${CC} ${CFLAGS} -static -o SoftwareUpdateInstaller software-update-installer.c ${LDFLAGS}
}

do_install() {
    install -d ${D}${libexecdir}/libretouch
    install -m 0755 SoftwareUpdateInstaller ${D}${libexecdir}/libretouch/SoftwareUpdateInstaller
}

inherit deploy

do_deploy() {
    install -d ${DEPLOYDIR}
    install -m 0755 SoftwareUpdateInstaller ${DEPLOYDIR}/SoftwareUpdateInstaller
    ${STRIP} ${DEPLOYDIR}/SoftwareUpdateInstaller
}
addtask deploy after do_compile before do_build

FILES:${PN} = "${libexecdir}/libretouch/SoftwareUpdateInstaller"
COMPATIBLE_MACHINE = "^libretouch-"
