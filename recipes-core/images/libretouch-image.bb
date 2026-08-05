# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Arago TI SDK super minimal base image for initramfs"

DESCRIPTION = "Image meant for basic boot of linux kernel. Intended as\
 bare system, this image does not package the kernel in the\
 standard /boot folder in rootfs. Instead, it provides a base\
 rootfs allowing kernel to be deployed elsewhere\
 (tftp/separate boot partition/jtag log etc..) and boot\
 the image.\
"

ARAGO_TINY_IMAGE_EXTRA_INSTALL ?= ""

LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

COMPATIBLE_MACHINE = "ti-soc"

# opkg and its solver cost ~1 MB and, per the comment on
# libretouch-development-tools in the bbappend, have no business on the NAND
# image used for normal booting.  The USB development roots keep it.
IMAGE_FEATURES:append:libretouch-usb = " package-management"
IMAGE_FEATURES:append:libretouch-net = " package-management"

# 4KB per 1 inode should be enough
EXTRA_IMAGECMD:ext2.gz += "-i 4096"

IMAGE_INSTALL = " \
    packagegroup-core-boot \
    ${CORE_IMAGE_EXTRA_INSTALL} \
"

IMAGE_LINGUAS = ""

TOOLCHAIN_HOST_TASK:append = " nativesdk-buildtools-perl-dummy"
SDK_PACKAGE_ARCHS += "buildtools-dummy-${SDKPKGSUFFIX}"

BAD_RECOMMENDATIONS += " \
    libulm-dev \
    gdbserver-c6x-dev \
    coreutils \
    coreutils-dev \
"

# The two biggest packages in the image, and nothing hard-depends on either.
#
# udev-hwdb (8.6 MB) is the USB/PCI/input vendor-ID database systemd and
# usbutils use to decorate device properties.  Both only RRECOMMEND it, and on
# fixed hardware nothing reads it.
#
# shared-mime-info (2.7 MB) is recommended by libglib-2.0-0, which bluez5 pulls
# in, and it hard-depends on libstdc++6 and libxml2 -- so refusing the one
# recommendation drops 5.2 MB.  It is the freedesktop MIME database behind
# GIO's content-type guessing; no BlueZ code path needs it.
BAD_RECOMMENDATIONS += " \
    udev-hwdb \
    shared-mime-info \
"
BAD_RECOMMENDATIONS += "${@oe.utils.conditional("INIT_MANAGER", "sysvinit", "", "busybox-syslog", d)}"

inherit core-image remove-net-rules

IMAGE_FEATURES:remove = "splash"
IMAGE_FEATURES:append = " allow-empty-password allow-root-login empty-root-password ssh-server-dropbear"

# debugfs is retained for field diagnostics.  The other standard systemd
# diagnostic mounts are unused by the production image and trigger module
# loads during early boot.
ROOTFS_POSTPROCESS_COMMAND += "mask_unused_systemd_mounts; "
mask_unused_systemd_mounts () {
	install -d ${IMAGE_ROOTFS}${sysconfdir}/systemd/system
	ln -sf /dev/null ${IMAGE_ROOTFS}${sysconfdir}/systemd/system/sys-kernel-tracing.mount
	ln -sf /dev/null ${IMAGE_ROOTFS}${sysconfdir}/systemd/system/sys-kernel-config.mount
	ln -sf /dev/null ${IMAGE_ROOTFS}${sysconfdir}/systemd/system/sys-fs-fuse-connections.mount
}

# The ramoops region in the device tree keeps the console log and any oops
# across a reset, but pstore is a filesystem and nothing here mounts it --
# systemd ships no sys-fs-pstore.mount.  The kernel creates the mount point
# itself (pstore_init_fs -> sysfs_create_mount_point), so an fstab line is all
# that is missing; systemd generates the unit from it.
ROOTFS_POSTPROCESS_COMMAND += "mount_pstore; "
mount_pstore () {
	printf 'pstore\t/sys/fs/pstore\tpstore\tdefaults\t0 0\n' \
		>> ${IMAGE_ROOTFS}${sysconfdir}/fstab
}

# alsa-utils is named by sub-package rather than as the whole meta-package,
# which drags in all fifteen tools and 4 MB with them: alsaloop pulls
# libsamplerate0 (1.4 MB), the alsaconf scripts pull bash (731 KB, wanted by
# nothing else here), and speaker-test is another 1.2 MB.  aplay/arecord,
# amixer and alsactl are what the audio path actually uses; alsactl still
# RRECOMMENDS alsa-states, and libasound2 still pulls alsa-conf, so neither
# needs listing.  alsamixer is here for interactive bring-up -- it costs the
# ncurses stack, which nothing else in this image needs.
IMAGE_INSTALL += " \
	${ARAGO_TINY_IMAGE_EXTRA_INSTALL} \
	usbutils \
	e2fsprogs \
	dosfstools \
	libgpiod \
	util-linux-lsblk \
	util-linux-rtcwake \
	libubootenv-bin \
	libretouch-network-config \
	libretouch-firmware \
	alsa-utils-aplay \
	alsa-utils-amixer \
	alsa-utils-alsamixer \
	alsa-utils-alsactl \
	alsa-lib \
	libretouch-audio-config \
	iw \
	wpa-supplicant \
	i2c-tools \
	mtd-utils \
	mtd-utils-ubifs \
	libretouch-nandcheck \
	libretouch-ubihealthd \
	packagegroup-base-bluetooth \
	packagegroup-base-wifi \
"


#DEPENDS += " tisdk-tiny-initramfs"

export IMAGE_BASENAME = "libretouch-image${ARAGO_IMAGE_SUFFIX}"

# No IMAGE_FSTYPES here: the output format follows the boot medium, so every
# machine assigns it.  A recipe-level assignment would be parsed after the
# machine conf and silently replace it.
