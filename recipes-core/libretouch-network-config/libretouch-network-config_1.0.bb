# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "systemd-networkd configuration for SoundTouch"
DESCRIPTION = "Installs a .network unit for eth0 with DHCP enabled and keeps \
the SCM DM870 CDC-ECM interface under its kernel-assigned eth0 name."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://10-bco.link \
    file://20-wired.network \
    file://10-dhcp-client-id.conf \
"

S = "${UNPACKDIR}"

# systemd_unitdir, not systemd_system_unitdir: .link and .network files are read
# from <unitdir>/network by systemd-udevd and systemd-networkd, whereas
# systemd_system_unitdir is where service units go and neither daemon looks
# there for these.
LIBRETOUCH_NETWORK_DIR = "${systemd_unitdir}/network"

# The drop-in goes beside the file it extends, in ${sysconfdir}, because that is
# where the distro installs 60-usb.network itself.
LIBRETOUCH_USB_NETWORK_DROPIN = "${sysconfdir}/systemd/network/60-usb.network.d"

do_install() {
    install -d ${D}${LIBRETOUCH_NETWORK_DIR}
    install -m 0644 ${UNPACKDIR}/10-bco.link ${D}${LIBRETOUCH_NETWORK_DIR}/10-bco.link
    install -m 0644 ${UNPACKDIR}/20-wired.network ${D}${LIBRETOUCH_NETWORK_DIR}/20-wired.network

    install -d ${D}${LIBRETOUCH_USB_NETWORK_DROPIN}
    install -m 0644 ${UNPACKDIR}/10-dhcp-client-id.conf ${D}${LIBRETOUCH_USB_NETWORK_DROPIN}/10-dhcp-client-id.conf
}

FILES:${PN} = " \
    ${LIBRETOUCH_NETWORK_DIR}/10-bco.link \
    ${LIBRETOUCH_NETWORK_DIR}/20-wired.network \
    ${LIBRETOUCH_USB_NETWORK_DROPIN}/10-dhcp-client-id.conf \
"

# Network config is useful on any machine we run systemd on
COMPATIBLE_MACHINE = "^libretouch-"
