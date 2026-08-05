# SPDX-License-Identifier: GPL-2.0-only
# Ensure mkimage host tool is available during u-boot compilation.
# The AM335x U-Boot build process (SPL, u-boot.img creation) requires
# mkimage, which is provided by u-boot-tools-native.
DEPENDS += "u-boot-tools-native"

# The board support itself is version-specific -- the patches are against
# 2025.01 -- and lives in u-boot-ti-staging_2025.01.bbappend, device tree
# included.  Nothing version-independent needs a file of its own.

# USB-RNDIS peripheral boot loads the file straight into SRAM and jumps to
# it with no header-parsing step, unlike MMC boot which consumes the
# GP-headered SPL_BINARY ("MLO"). Publish the raw, headerless SPL under a
# distinct deploy name so do_install/do_deploy's default MLO packaging is
# left untouched.
do_compile:append:libretouch-net() {
	cp ${B}/spl/u-boot-spl.bin ${B}/u-boot-spl-rndis.bin
}
