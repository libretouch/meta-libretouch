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
#
# systemd-mime is a newer way back in: it is just the MIME definitions for
# systemd's own file types (journal files and the like), which systemd
# RRECOMMENDS and which hard-depend on shared-mime-info-data -- 6.6 MB in all
# for desktop file managers this device does not have.
BAD_RECOMMENDATIONS += " \
    udev-hwdb \
    shared-mime-info \
    systemd-mime \
"

# glibc recommends ldconfig as well as systemd; see the systemd bbappend for
# why the image does without it.
BAD_RECOMMENDATIONS += "ldconfig"

# The NAND image never installs a package after it is built.  FORCE_RO_REMOVE
# takes out what a read-only image removes anyway -- shadow, base-passwd,
# update-rc.d and update-alternatives -- without making the rootfs read-only.
# passwd falls back to busybox, so the root password can still be set as
# docs/install-flash.md describes; login and su stay with shadow-base.
FORCE_RO_REMOVE:libretouch-nand = "1"
BAD_RECOMMENDATIONS += "${@oe.utils.conditional("INIT_MANAGER", "sysvinit", "", "busybox-syslog", d)}"

inherit core-image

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

# systemd-network-generator turns ip= on the kernel command line into networkd
# configuration.  Nothing here is configured that way: the network boot passes
# no ip= at all, and the stock bootloader passes an empty "ip=" on a NAND boot,
# which the generator rejects -- failing the unit and leaving the system
# "degraded" on every boot.
ROOTFS_POSTPROCESS_COMMAND += "mask_network_generator; "
mask_network_generator () {
	install -d ${IMAGE_ROOTFS}${sysconfdir}/systemd/system
	ln -sf /dev/null ${IMAGE_ROOTFS}${sysconfdir}/systemd/system/systemd-network-generator.service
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
	linux-firmware-libretouch-bluetooth-usb \
"

# Several drivers (sound, wireless/BT, USB ethernet gadgets) were switched
# from built-in (=y) to loadable (=m) in the kernel configuration.  The image
# only installs packagegroup-core-boot, which never pulls in packagegroup-base
# / MACHINE_EXTRA_RRECOMMENDS, so those kernel-module-* packages were being
# built but never installed into the rootfs.  The kernel-modules meta-package
# (auto-generated by kernel-module-split, RRECOMMENDS every kernel-module-*
# package for this kernel) fixes that.
#
# Here rather than in the bbappend or the NAND image: a device with no sound
# driver is not a debug inconvenience, it is a brick.
IMAGE_INSTALL += " kernel-modules"

# --- Playback stack --------------------------------------------------------
#
# What makes the box a speaker rather than a board that boots.  Batahola owns
# the audio path, libretouch-ctrl drives it from the buttons, the IR remote
# and the display, libretouch-displayd owns the panel, and libretouch-http
# serves the REST API and browser app; see libretouch-ctrl_git.bb and
# display-server.md.
#
# This belongs to every machine, which is why it is here and not in the
# bbappend: everything in the bbappend is gated on the development machines,
# so anything listed there is absent from the image that actually ships.
#
# PipeWire is named explicitly rather than left to Batahola's RDEPENDS so the
# module set is visible here.  It is what the configuration loads: ALSA,
# Bluetooth and the filter graph.  Network audio, the PulseAudio server and
# video stay out; the pipewire bbappend keeps its recommendations from
# bringing them back.
IMAGE_INSTALL += " \
	pipewire \
	pipewire-modules-access \
	pipewire-modules-adapter \
	pipewire-modules-client-device \
	pipewire-modules-client-node \
	pipewire-modules-filter-chain \
	pipewire-modules-link-factory \
	pipewire-modules-metadata \
	pipewire-modules-profiler \
	pipewire-modules-protocol-native \
	pipewire-modules-rt \
	pipewire-modules-session-manager \
	pipewire-modules-spa-device-factory \
	pipewire-modules-spa-node-factory \
	pipewire-spa-plugins-alsa \
	pipewire-spa-plugins-audioconvert \
	pipewire-spa-plugins-audiomixer \
	pipewire-spa-plugins-bluez5 \
	pipewire-spa-plugins-codec-bluez5-aac \
	pipewire-spa-plugins-codec-bluez5-aptx \
	pipewire-spa-plugins-codec-bluez5-faststream \
	pipewire-spa-plugins-codec-bluez5-g722 \
	pipewire-spa-plugins-codec-bluez5-hfp-cvsd \
	pipewire-spa-plugins-codec-bluez5-hfp-lc3-a127 \
	pipewire-spa-plugins-codec-bluez5-hfp-lc3-swb \
	pipewire-spa-plugins-codec-bluez5-hfp-msbc \
	pipewire-spa-plugins-codec-bluez5-lc3 \
	pipewire-spa-plugins-codec-bluez5-opus \
	pipewire-spa-plugins-codec-bluez5-opus-g \
	pipewire-spa-plugins-codec-bluez5-sbc \
	pipewire-spa-plugins-dbus \
	pipewire-spa-plugins-filter-graph \
	pipewire-spa-plugins-filter-graph-plugin-builtin \
	pipewire-spa-plugins-journal \
	pipewire-spa-plugins-support \
	wireplumber \
	batahola \
	batahola-plugin-aux \
	batahola-plugin-bluetooth \
	batahola-plugin-http-stream \
	libretouch-ctrl \
	libretouch-http \
	libretouch-bluetooth-config \
"


#DEPENDS += " tisdk-tiny-initramfs"

# --- NAND -----------------------------------------------------------------
#
# There is one image recipe, not two. The output format follows the machine,
# so building this for libretouch-nand produces the Update.stu container that
# a stock device is flashed from (see classes/image_types_stu.bbclass); the
# separate libretouch-image-nand.bb that used to exist added nothing a machine
# override cannot say, and being a `require` of this file rather than an
# append target of it, it silently missed the bbappend entirely.
#
# NAND boot reads the device tree out of this rootfs:
#     ubifsload ${loadaddr} /boot/${variant}_${module_type}.dtb
# U-Boot fills in variant/module_type from the manufacturing data, so the file
# has to be named the way that product expects (spotty_sm2.dtb on a
# SoundTouch 20). LIBRETOUCH_BOOT_DTBS (see libretouch-common.inc) maps built
# DTBs to those names, one pair per product -- installing all of them is what
# lets a single image boot on any board of the family. The list also carries
# common_<module>.dtb, the module's boot-only tree: the name the bootloader
# asks for when the manufacturing data says nothing it recognises, and the one
# it retries with when the product's own tree is not in here. The files are
# copied, not symlinked, because U-Boot 2014.07's UBIFS reader is what has to
# open them.
# Via a variable rather than `do_rootfs[depends]:append:libretouch-nand`:
# bitbake applies overrides to variables, not to varflags, and the latter
# parses as an unparsed line rather than being ignored.
LIBRETOUCH_ROOTFS_DEPENDS = ""
LIBRETOUCH_ROOTFS_DEPENDS:libretouch-nand = "virtual/kernel:do_deploy"
do_rootfs[depends] += "${LIBRETOUCH_ROOTFS_DEPENDS}"
ROOTFS_POSTPROCESS_COMMAND:append:libretouch-nand = " install_boot_dtbs;"
install_boot_dtbs() {
    install -d ${IMAGE_ROOTFS}/boot
    # The same trees under the names of the kernel, which nothing asks for.
    rm -rf ${IMAGE_ROOTFS}/boot/dtb
    for pair in ${LIBRETOUCH_BOOT_DTBS}; do
        src=`echo $pair | cut -d: -f1`
        dst=`echo $pair | cut -d: -f2`
        install -m 0644 ${DEPLOY_DIR_IMAGE}/$src ${IMAGE_ROOTFS}/boot/$dst
    done
}

# Playback, keys and display first, the rest of multi-user.target after them.
IMAGE_INSTALL += "libretouch-boot"
SYSTEMD_DEFAULT_TARGET = "libretouch-first-stage.target"

# Committing a boot slot is only meaningful for a system installed into the
# device's Ping/Pong NAND layout. The USB and netboot machines run from ext4
# or NFS and have no slot to commit, and shipping a NAND writer on a
# development image that is routinely booted on a device whose flash must not
# be touched is a hazard with no upside. The tool already refuses to act when
# /proc/cmdline names no Ping/Pong rootfs, so this is the second of two
# independent guards.
IMAGE_INSTALL:append:libretouch-nand = " libretouch-slot-finalize"

# Netboot is the attended hardware-test image.  Pair this with the uinput
# module from libretouch-debug.cfg so SSH-driven tests can exercise the same
# evdev long-press path as the physical keypad.  Production NAND images get
# neither the module nor these tools.
IMAGE_INSTALL:append:libretouch-net = " evemu-tools"

export IMAGE_BASENAME = "libretouch-image${ARAGO_IMAGE_SUFFIX}"

# No IMAGE_FSTYPES here: the output format follows the boot medium, so every
# machine assigns it.  A recipe-level assignment would be parsed after the
# machine conf and silently replace it.
