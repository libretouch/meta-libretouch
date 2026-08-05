# SPDX-License-Identifier: GPL-2.0-only
#
# The "stu" image type: an Update.stu containing the clean-room network
# installer, kernel uImage, and UBI root filesystem.  It installs through both
# the device's network update path and its bootloader's USB-stick updater.
# MLO and U-Boot are never included, so it cannot touch the bootloader.
#
# This lives in a class rather than in one image recipe so that "stu" is an
# image type like any other: a machine can name it in IMAGE_FSTYPES
# (libretouch-nand does) and any image built for that machine can produce it.  The libretouch distro
# adds this class to IMAGE_CLASSES, which image.bbclass inherits into every
# image recipe.

# The container wraps the raw UBI rootfs, so building one always builds the
# other -- a machine only has to ask for "stu".
IMAGE_TYPEDEP:stu = "ubi"

# The leading component is not cosmetic: the on-flash U-Boot updater rejects a
# package whose ubi.img revision has a major version of 7 or lower, printing
# "Version is not valid for SM2 board" instead of writing anything.  Released
# firmware images are 27.x, so ours start above that and an update is never
# mistaken for a downgrade.
STU_VERSION ?= "28.0.0.0.0"

# Normally derived from LIBRETOUCH_BOARDS by libretouch-common.inc, which is
# parsed first and therefore wins; this is only the fallback for a machine that
# sets neither.
STU_BOARD_TAG ?= "${MACHINE}"

# Not fetched through SRC_URI, so it is addressed in the layer directly.
STU_BUILDER ?= "${LIBRETOUCH_LAYERDIR}/files/build_stu.py"
STU_INSTALLER ?= "${DEPLOY_DIR_IMAGE}/SoftwareUpdateInstaller"

# Only images that actually produce a .stu need the interpreter.
DEPENDS += "${@bb.utils.contains('IMAGE_FSTYPES', 'stu', 'python3-native', '', d)}"

do_image_stu[depends] += "virtual/kernel:do_deploy"
do_image_stu[depends] += "libretouch-software-update-installer:do_deploy"
do_image_stu[file-checksums] += "${STU_BUILDER}:True"
do_image_stu[vardeps] += "STU_VERSION STU_BOARD_TAG STU_INSTALLER"

IMAGE_CMD:stu () {
	python3 ${STU_BUILDER} \
		-o ${IMGDEPLOYDIR}/${IMAGE_NAME}.stu \
		--installer ${STU_INSTALLER} \
		--kernel ${DEPLOY_DIR_IMAGE}/${KERNEL_IMAGETYPE} \
		--rootfs ${IMGDEPLOYDIR}/${IMAGE_LINK_NAME}.ubi \
		--version ${STU_VERSION} \
		--board-tag ${STU_BOARD_TAG}
}
