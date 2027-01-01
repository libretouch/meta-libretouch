# SPDX-License-Identifier: GPL-2.0-only
#
# From OBEX, only what fetches the covers that AVRCP names. As it comes, obexd
# also serves files, contacts and messages, which a speaker should not, and
# links libical for that, whose ICU support brings in 37 MB of libraries --
# more than a third of the NAND root filesystem.
FILESEXTRAPATHS:prepend := "${THISDIR}/${PN}:"
SRC_URI += " \
    file://0001-obexd-build-only-the-client-for-cover-art.patch \
    file://0002-player-offer-ObexPort-without-experimental-mode.patch \
    file://0003-obexd-receive-packets-that-fit-one-L2CAP-PDU.patch \
    file://0004-player-allow-to-set-the-position-of-MCP-players.patch \
    file://0005-mcp-update-the-duration-when-the-track-changes.patch \
    file://0006-device-accept-BR-EDR-after-pairing-over-LE.patch \
"
PACKAGECONFIG[obex-profiles] = "--enable-obex,--disable-obex"

# No deprecated tools: hcitool, hciconfig, hcidump, hciattach, sdptool,
# rfcomm, ciptool and gatttool, all superseded by bluetoothctl, btmgmt and
# btmon.  The onboard radio is attached by the kernel (serdev), not hciattach,
# and libretouch-bluetooth-power powers the controller through bluetoothd.
PACKAGECONFIG:remove = "deprecated"

# BlueZ 5.86 installs its own /etc/bluetooth/main.conf: the upstream template,
# every setting commented out.  libretouch-bluetooth-config ships the speaker's
# main.conf (name, loudspeaker class 0x240414, pairing policy) at the same
# path, and with both packages claiming it the template won, so the device
# advertised itself as a "miscellaneous" device that phones do not list.
# libretouch-bluetooth-config owns the file; bluez5 does not install it.
do_install:append() {
    rm -f ${D}${sysconfdir}/bluetooth/main.conf
}
