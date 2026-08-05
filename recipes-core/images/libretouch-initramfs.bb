# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Minimal initramfs for SoundTouch USB boot and netboot"
DESCRIPTION = "Ultra-minimal initramfs that probes for USB storage (/dev/sda2) \
 and, failing that, an NFS root (if nfsroot= is on the kernel command line), \
 mounts whichever is found, and switches root. Falls back to a BusyBox shell \
 if neither is found, which is how USB-RNDIS netboot (libretouch-net) gets \
 its rescue/debug shell. Shared by the USB boot (libretouch-usb) and USB-RNDIS \
 netboot (libretouch-net) machines."

LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

inherit core-image

IMAGE_FEATURES:remove = "package-management"
# No docs, locales, or splash in an initramfs
IMAGE_FEATURES:remove = "splash doc locale-api"
IMAGE_LINGUAS = ""

# Keep license bookkeeping out of the size-constrained initramfs. The distro
# enables COPY_LIC_* for normal rootfs images; the license texts ship in the
# normal rootfs and alongside the release, not in RAM.
COPY_LIC_MANIFEST = "0"
COPY_LIC_DIRS = "0"

# Suppress firmware and other bloat recommended by the BSP layer
# (amx3-cm3, prueth-fw, etc. are not needed in initramfs)
BAD_RECOMMENDATIONS += " \
    amx3-cm3 \
    prueth-fw \
    pruhsr-fw \
    pruprp-fw \
"

INITRAMFS_FSTYPES = "cpio cpio.zst"
IMAGE_FSTYPES = "${INITRAMFS_FSTYPES}"

# Absolute minimum needed: busybox + our init helper + the USB storage
# and NFS-root stacks. We hand-pick instead of using packagegroup-core-boot
# to avoid pulling in udev, sysvinit, PRU firmware, and other bloat that we
# don't need in an initramfs.
PACKAGE_INSTALL = " \
    base-passwd \
    base-files \
    busybox \
    busybox-syslog \
    busybox-udhcpc \
    netbase \
    libretouch-init \
    libretouch-firmware \
    kernel-module-phy-am335x-control \
    kernel-module-phy-am335x \
    kernel-module-cppi41 \
    kernel-module-musb-hdrc \
    kernel-module-musb-dsps \
    kernel-module-usb-storage \
    kernel-module-g-ether \
    kernel-module-usb-f-ecm \
    kernel-module-usb-f-ecm-subset \
    kernel-module-sd-mod \
    kernel-module-ext4 \
    kernel-module-ti-cpsw \
    kernel-module-nfs \
    kernel-module-nfsv3 \
    kernel-module-jbd2 \
    kernel-module-mbcache \
    mtd-utils-ubifs \
"

# --- Full kernel module set + handover to the rootfs ------------------------
# When the machine sets LIBRETOUCH_INITRAMFS_MODULE_HANDOVER (libretouch-usb does,
# see its machine conf), the initramfs carries *every* module of this kernel
# and the init script mounts them over the new root's /lib/modules after
# switch_root, so the running system uses the modules that were loaded with
# this kernel rather than whatever the rootfs happens to carry.  Off by
# default: libretouch-net pulls its initramfs over TFTP-on-RNDIS, where the
# extra ~8 MB is transfer time on the one path that can unbrick the device.
LIBRETOUCH_INITRAMFS_MODULE_HANDOVER ?= "0"

# kernel-modules is the meta-package kernel-module-split generates; it
# RRECOMMENDS every kernel-module-* package built from this kernel.
PACKAGE_INSTALL += "${@oe.utils.conditional('LIBRETOUCH_INITRAMFS_MODULE_HANDOVER', '1', 'kernel-modules', '', d)}"

# The init script is shared with the machines that don't do this, so it keys
# off a marker file rather than knowing about machines.
ROOTFS_POSTPROCESS_COMMAND += "${@oe.utils.conditional('LIBRETOUCH_INITRAMFS_MODULE_HANDOVER', '1', 'mark_module_handover; ', '', d)}"
mark_module_handover () {
    install -d ${IMAGE_ROOTFS}${sysconfdir}
    touch ${IMAGE_ROOTFS}${sysconfdir}/modules-handover
}

do_assemble_fitimage_initramfs[depends] += "libretouch-initramfs:do_image_complete"

# This is the image name used by kernel do_bundle_initramfs
export IMAGE_BASENAME = "libretouch-initramfs"

# Remove /boot to save space
ROOTFS_POSTPROCESS_COMMAND += "empty_boot_dir; "
empty_boot_dir () {
    rm -rf ${IMAGE_ROOTFS}/boot/*
}

# Ensure /init exists and points to our init script.
# The default /init from sysvinit would start the full init system,
# but for initramfs we want our custom script.
ROOTFS_POSTPROCESS_COMMAND += "setup_init; "
setup_init () {
    # Remove any existing /init
    rm -f ${IMAGE_ROOTFS}/init
    # Install our init script as /init
    install -m 0755 ${IMAGE_ROOTFS}${base_sbindir}/libretouch-init.sh ${IMAGE_ROOTFS}/init
}

inherit deploy

# Re-add do_populate_lic which image.bbclass deletes (we need the
# recipeinfo for do_populate_lic_deploy of the parent usb image).
addtask populate_lic after do_patch before do_build

COMPATIBLE_MACHINE = "^libretouch-(usb|net)$"

DEPENDS += "u-boot-tools-native"

do_deploy() {
    # Wrap the cpio with a uImage header so U-Boot bootm can parse it
    mkimage -A arm -O linux -T ramdisk -C none \
      -n "SoundTouch Initramfs" \
      -d ${IMGDEPLOYDIR}/${IMAGE_LINK_NAME}.cpio \
      ${DEPLOY_DIR_IMAGE}/initramfs.bin
}

addtask deploy after do_image_complete before do_build
