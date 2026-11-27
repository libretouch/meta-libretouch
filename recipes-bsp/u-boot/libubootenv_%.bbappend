# SPDX-License-Identifier: GPL-2.0-only
# Ship a board-correct /etc/fw_env.config so fw_printenv/fw_setenv
# (libubootenv-bin, in libretouch-image.bb's IMAGE_INSTALL) can find the
# U-Boot environment's NAND.U-Boot-Env MTD partition instead of failing with
# "Cannot parse config file" / "no config file".

FILESEXTRAPATHS:prepend := "${THISDIR}/${PN}:"

SRC_URI += "file://fw_env.config"

do_install:append() {
	install -d ${D}${sysconfdir}
	install -m 0644 ${UNPACKDIR}/fw_env.config ${D}${sysconfdir}/fw_env.config
}

FILES:${PN}-bin += "${sysconfdir}/fw_env.config"
