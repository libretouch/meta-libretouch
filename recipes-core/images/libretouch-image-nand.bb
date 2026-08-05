# SPDX-License-Identifier: GPL-2.0-only
require recipes-core/images/libretouch-image.bb

SUMMARY = "Full root filesystem for internal NAND flash"
DESCRIPTION = "The complete libretouch system as installed on the device's \
NAND flash: the base rootfs plus the applications and kernel modules a \
finished device runs, and the per-product device trees the on-flash U-Boot \
loads at boot. \
 \
The output format is the machine's choice, not this recipe's -- the \
libretouch-nand machine asks for the bootloader-native Update.stu container, \
which wraps the UBI rootfs built from here.  See classes/image_types_stu.bbclass for that \
container and files/build_stu.py for the generator it wraps."

ROOTFS_POSTPROCESS_COMMAND += " copy_my_files "
copy_my_files() {
    if [ -d "${TOPDIR}/my-files" ]; then
        cp -r "${TOPDIR}/my-files/"* "${IMAGE_ROOTFS}/"
    fi
}

# NAND boot reads the device tree out of this rootfs:
#     ubifsload ${loadaddr} /boot/${variant}_${module_type}.dtb
# U-Boot fills in variant/module_type from the manufacturing data, so the file
# has to be named the way that product expects (spotty_sm2.dtb on a
# SoundTouch 20).  LIBRETOUCH_BOOT_DTBS (see libretouch-common.inc) maps built
# DTBs to those names, one pair per product -- installing all of them is what
# lets a single image boot on any board of the family.  The list also carries
# common_<module>.dtb, the module's boot-only tree: that is the name the
# bootloader asks for when the manufacturing data says nothing it recognises,
# and the one it retries with when the product's own tree is not in here.  The
# files are copied, not symlinked, because U-Boot 2014.07's UBIFS reader is
# what has to open them.
do_rootfs[depends] += "virtual/kernel:do_deploy"
ROOTFS_POSTPROCESS_COMMAND += " install_boot_dtbs "
install_boot_dtbs() {
    install -d ${IMAGE_ROOTFS}/boot
    for pair in ${LIBRETOUCH_BOOT_DTBS}; do
        src=`echo $pair | cut -d: -f1`
        dst=`echo $pair | cut -d: -f2`
        install -m 0644 ${DEPLOY_DIR_IMAGE}/$src ${IMAGE_ROOTFS}/boot/$dst
    done
}

IMAGE_INSTALL += " libdrm-tests mpg123"
IMAGE_INSTALL += " lvgl libretouch-gif-player"
IMAGE_INSTALL += " libretouch-boot-splash"
IMAGE_INSTALL += " kernel-modules"

# Committing a boot slot is only meaningful for a system installed into the
# device's Ping/Pong NAND layout, which is what this image is.  It is
# deliberately not in libretouch-image.bb: the USB and netboot machines run
# from ext4 or NFS and have no slot to commit, and shipping a NAND writer on a
# development image that is routinely booted on a device whose flash must not
# be touched is a hazard with no upside.  The tool already refuses to act when
# /proc/cmdline names no Ping/Pong rootfs, so this is the second of two
# independent guards.
IMAGE_INSTALL += " libretouch-slot-finalize"
