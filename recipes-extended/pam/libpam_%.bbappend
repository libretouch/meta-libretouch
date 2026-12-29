# SPDX-License-Identifier: GPL-2.0-only
#
# systemd is built without logind here (see systemd_%.bbappend), so there is
# no session to register, and every login would log a failure.
do_install:append() {
	sed -i '/pam_systemd\.so/d' ${D}${sysconfdir}/pam.d/common-session
}
