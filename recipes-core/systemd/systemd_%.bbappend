FILESEXTRAPATHS:prepend := "${THISDIR}/systemd:"

# PID 1 otherwise retries a NETLINK_NETFILTER socket for every unit start;
# without nfnetlink in the kernel each attempt is a failing modprobe that
# blocks PID 1, about 10 s of boot on this hardware.  See the patch.
SRC_URI += "file://0001-core-only-open-nfnetlink-when-a-unit-has-NFTSet-entr.patch"

SRC_URI += "file://libretouch-coldplug.conf"

do_install:append() {
	# systemd 258 started importing path_id for every platform device, for
	# the sake of rules that used to get ID_PATH as a side effect of
	# 60-drm.rules.  The rules here that want ID_PATH -- ALSA, input, DRM --
	# import it themselves, and this board has over 400 platform devices,
	# each paying for a sysfs walk it does not need.  pci and usb keep it.
	local rules=${D}${nonarch_libdir}/udev/rules.d
	sed -i 's/^SUBSYSTEM=="pci|usb|platform", IMPORT{builtin}="path_id"$/SUBSYSTEM=="pci|usb", IMPORT{builtin}="path_id"/' \
		$rules/50-udev-default.rules
	grep -q '^SUBSYSTEM=="pci|usb", IMPORT{builtin}="path_id"$' $rules/50-udev-default.rules

	# mtd_probe looks for a SmartMedia/xD FTL on every read-only MTD node
	# -- 13 forks at coldplug, on raw NAND that never carries one.
	rm $rules/75-probe_mtd.rules $rules/../mtd_probe

	install -d ${D}${systemd_system_unitdir}/systemd-udev-trigger.service.d
	install -m 0644 ${UNPACKDIR}/libretouch-coldplug.conf \
		${D}${systemd_system_unitdir}/systemd-udev-trigger.service.d/
}

FILES:udev += "${systemd_system_unitdir}/systemd-udev-trigger.service.d"
