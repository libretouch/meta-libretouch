# SPDX-License-Identifier: GPL-2.0-only
#
# Size the UBI rootfs volume to the filesystem it carries.
#
# oe-core gives every UBI volume vol_flags=autoresize, so UBI grows it on first
# attach until the partition is used up.  That is right for a rootfs that has
# to hold whatever the device later writes into it, and wrong for this one: it
# is read-only in service, so every PEB the volume takes beyond what the
# filesystem needs is a PEB UBI can no longer spend on relocating a block that
# is wearing out or has gone bad.  A volume sized to fit leaves the rest of the
# partition in UBI's hands, which is where it is worth most.
#
# How large the filesystem is cannot be known before it is built, because UBIFS
# compresses.  So it is built once against the partition's ceiling, measured,
# and built again at the size that measurement implies -- and the volume is
# given exactly that, with no autoresize flag to grow it afterwards.
#
# Requires from the machine: LIBRETOUCH_UBI_LEB_SIZE, LIBRETOUCH_UBI_MAX_LEBS
# and LIBRETOUCH_MKUBIFS_BASE (see conf/machine/include/libretouch-common.inc).

# Slack left in the volume beyond the filesystem, in bytes.  Temporary: it
# exists because the rootfs is still mounted writable, and goes to zero once it
# is not.
LIBRETOUCH_UBI_HEADROOM ?= "5242880"

IMAGE_CMD:ubi () {
	local leb_size=${LIBRETOUCH_UBI_LEB_SIZE}
	local ceiling=${LIBRETOUCH_UBI_MAX_LEBS}
	local ubifs=${IMGDEPLOYDIR}/${IMAGE_NAME}.ubifs
	local config=ubinize-${IMAGE_NAME}.cfg
	local used headroom lebs

	# mkfs.ubifs writes out the LEBs it has used and stops there, so the
	# file it leaves behind is exactly as many of them as the filesystem
	# occupies.  This is the image the ubifs type has already built, at the
	# ceiling -- see IMAGE_TYPEDEP:ubi.
	used=$(expr \( $(stat -c %s $ubifs) + $leb_size - 1 \) / $leb_size)
	headroom=$(expr \( ${LIBRETOUCH_UBI_HEADROOM} + $leb_size - 1 \) / $leb_size)
	lebs=$(expr $used + $headroom)

	if [ $lebs -gt $ceiling ]; then
		bbwarn "UBI rootfs wants $lebs LEBs, capping at the $ceiling the partition can host"
		lebs=$ceiling
	fi

	# Build it again at the size the volume is about to be, so the maximum
	# the superblock records is the maximum the volume can honour.
	mkfs.ubifs -r ${IMAGE_ROOTFS} -o $ubifs ${LIBRETOUCH_MKUBIFS_BASE} -c $lebs

	bbnote "UBI rootfs: $used LEBs used, volume $lebs LEBs of $ceiling available"

	# Same as oe-core's write_ubi_config apart from the last two lines: a
	# fixed vol_size in place of vol_flags=autoresize.
	cat <<EOF > $config
[ubifs]
mode=ubi
image=$ubifs
vol_id=0
vol_type=${UBI_VOLTYPE}
vol_name=${UBI_VOLNAME}
vol_size=$(expr $lebs \* $leb_size)
EOF

	ubinize -o ${IMGDEPLOYDIR}/${IMAGE_NAME}.ubi ${UBINIZE_ARGS} $config

	mv $config ${IMGDEPLOYDIR}/
}
