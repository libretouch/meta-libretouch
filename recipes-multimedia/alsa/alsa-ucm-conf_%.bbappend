# SPDX-License-Identifier: GPL-2.0-only
#
# Only UCM's own machinery.  alsa-lib hard-depends on alsa-ucm-conf, which is
# some 650 files of profiles for other people's hardware -- Intel, Qualcomm,
# SOF, USB headsets.  The one card here is described by libretouch-audio-config
# (ucm2/libretouch and conf.d/libretouch), which needs only the top-level
# ucm.conf and the private lib/ that ucm.conf includes.  conf.d and
# conf.virt.d go too: everything in them points into the vendor trees.
do_install:append() {
	cd ${D}${datadir}/alsa/ucm2
	for entry in *; do
		case "$entry" in
		ucm.conf|lib) ;;
		*) rm -rf "$entry" ;;
		esac
	done
	test -f ucm.conf
	test -d lib
}
