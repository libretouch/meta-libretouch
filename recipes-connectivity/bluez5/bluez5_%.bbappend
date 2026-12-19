# SPDX-License-Identifier: GPL-2.0-only
#
# No OBEX.  obexd is BlueZ's file-transfer and phonebook daemon; a speaker only
# sinks audio, and nothing here talks to it.  The bluez5 package hard-depends
# on bluez5-obex, and obexd links libical, whose ICU support brings in 37 MB of
# libicudata/libicuuc/libicui18n -- more than a third of the NAND root
# filesystem, enough that it no longer fits its partition.
PACKAGECONFIG:remove = "obex-profiles"

# No deprecated tools either: hcitool, hciconfig, hcidump, hciattach, sdptool,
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
