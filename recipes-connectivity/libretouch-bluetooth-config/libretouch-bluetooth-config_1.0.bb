# SPDX-License-Identifier: MIT
SUMMARY = "BlueZ configuration and pairing agent for the libretouch speaker"
DESCRIPTION = "oe-core's bluez5 installs no main.conf, so bluetoothd runs on \
compiled defaults that describe a general-purpose computer: class 0x000100, \
not pairable, discoverable for 180 seconds if something asks.  This recipe \
supplies a main.conf describing a loudspeaker, and the pairing agent BlueZ \
needs before it will complete a pairing at all -- without one bluetoothd \
answers 'No agent available' and nothing in this image registers one. \
\
The audio path itself needs nothing here: WirePlumber enables the a2dp_sink \
role by default and the bluez5 SPA plugin carries the codecs, so a paired \
phone appears as a PipeWire node that Batahola's bluetooth plugin picks up."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = " \
    file://main.conf \
    file://libretouch-bt-agent \
    file://libretouch-bt-agent.service \
    file://50-libretouch-bluetooth.conf \
"

S = "${WORKDIR}"

inherit systemd

SYSTEMD_SERVICE:${PN} = "libretouch-bt-agent.service"
SYSTEMD_AUTO_ENABLE:${PN} = "enable"

# bluetoothctl lives in bluez5; the agent script is a wrapper around it and is
# nothing without it.  bluez5 is already pulled in by
# packagegroup-base-bluetooth, but naming it here keeps this recipe honest if
# that ever changes.
RDEPENDS:${PN} = "bluez5"

do_install() {
    # bluez5 ships input.conf and network.conf but no main.conf, so this file
    # collides with nothing and does not need a bbappend.
    install -d ${D}${sysconfdir}/bluetooth
    install -m 0644 ${WORKDIR}/main.conf ${D}${sysconfdir}/bluetooth/main.conf

    install -d ${D}${libexecdir}
    install -m 0755 ${WORKDIR}/libretouch-bt-agent ${D}${libexecdir}/libretouch-bt-agent

    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${WORKDIR}/libretouch-bt-agent.service \
        ${D}${systemd_system_unitdir}/libretouch-bt-agent.service

    # Not a WirePlumber bbappend: /etc is the documented override location for
    # drop-ins, so this stays out of the way of the package's own /usr copies.
    install -d ${D}${sysconfdir}/wireplumber/wireplumber.conf.d
    install -m 0644 ${WORKDIR}/50-libretouch-bluetooth.conf \
        ${D}${sysconfdir}/wireplumber/wireplumber.conf.d/50-libretouch-bluetooth.conf
}

FILES:${PN} = " \
    ${sysconfdir}/bluetooth/main.conf \
    ${libexecdir}/libretouch-bt-agent \
    ${systemd_system_unitdir}/libretouch-bt-agent.service \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/50-libretouch-bluetooth.conf \
"

CONFFILES:${PN} = " \
    ${sysconfdir}/bluetooth/main.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/50-libretouch-bluetooth.conf \
"

# WirePlumber reads the drop-in; without it installed the file is inert.
RDEPENDS:${PN} += "wireplumber"

COMPATIBLE_MACHINE = "^libretouch-"
