# SPDX-License-Identifier: MIT
SUMMARY = "BlueZ and WirePlumber configuration for the libretouch speaker"
DESCRIPTION = "Without a main.conf of its own, bluetoothd runs on compiled \
defaults that describe a general-purpose computer: class 0x000100, \
not pairable, discoverable for 180 seconds if something asks.  This recipe \
supplies a main.conf describing a loudspeaker.  The pairing agent and its \
displayed passkey are owned by libretouch-ctrl so pairing UI and BlueZ policy \
cannot get out of sync. \
\
The WirePlumber policy exposes A2DP and BAP sink roles.  A startup wrapper \
selects one Bluetooth controller and enables BlueZ's experimental BAP and ISO \
interfaces only when that controller reports CIS Peripheral support, allowing \
an ISO-capable USB adapter to upgrade devices with an older onboard radio."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://main.conf \
    file://50-libretouch-bluetooth.conf \
    file://libretouch-bluetoothd \
    file://libretouch-bluetooth-power \
    file://10-libretouch-controller.conf \
    file://70-libretouch-bluetooth.rules \
"

S = "${UNPACKDIR}"

do_install() {
    # BlueZ 5.86 installs a commented-out main.conf template at this path;
    # the bluez5 bbappend removes it so that this file is the only owner.
    install -d ${D}${sysconfdir}/bluetooth
    install -m 0644 ${UNPACKDIR}/main.conf ${D}${sysconfdir}/bluetooth/main.conf

    # Not a WirePlumber bbappend: /etc is the documented override location for
    # drop-ins, so this stays out of the way of the package's own /usr copies.
    install -d ${D}${sysconfdir}/wireplumber/wireplumber.conf.d
    install -m 0644 ${UNPACKDIR}/50-libretouch-bluetooth.conf \
        ${D}${sysconfdir}/wireplumber/wireplumber.conf.d/50-libretouch-bluetooth.conf

    # Select one controller and gate BlueZ's experimental BAP/ISO interfaces
    # on the controller's actual CIS Peripheral feature bit.
    install -d ${D}${libexecdir}
    install -m 0755 ${UNPACKDIR}/libretouch-bluetoothd \
        ${D}${libexecdir}/libretouch-bluetoothd
    install -m 0755 ${UNPACKDIR}/libretouch-bluetooth-power \
        ${D}${libexecdir}/libretouch-bluetooth-power
    install -d ${D}${systemd_system_unitdir}/bluetooth.service.d
    install -m 0644 ${UNPACKDIR}/10-libretouch-controller.conf \
        ${D}${systemd_system_unitdir}/bluetooth.service.d/10-libretouch-controller.conf
    install -d ${D}${nonarch_base_libdir}/udev/rules.d
    sed 's,@BINDIR@,${base_bindir},' ${UNPACKDIR}/70-libretouch-bluetooth.rules \
        > ${D}${nonarch_base_libdir}/udev/rules.d/70-libretouch-bluetooth.rules
    chmod 0644 ${D}${nonarch_base_libdir}/udev/rules.d/70-libretouch-bluetooth.rules
}

FILES:${PN} = " \
    ${sysconfdir}/bluetooth/main.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/50-libretouch-bluetooth.conf \
    ${libexecdir}/libretouch-bluetoothd \
    ${libexecdir}/libretouch-bluetooth-power \
    ${systemd_system_unitdir}/bluetooth.service.d/10-libretouch-controller.conf \
    ${nonarch_base_libdir}/udev/rules.d/70-libretouch-bluetooth.rules \
"

CONFFILES:${PN} = " \
    ${sysconfdir}/bluetooth/main.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/50-libretouch-bluetooth.conf \
"

# WirePlumber reads the drop-in; without it installed the file is inert.
# busctl, for libretouch-bluetooth-power.
RDEPENDS:${PN} += "bluez5 wireplumber systemd"

COMPATIBLE_MACHINE = "^libretouch-"
