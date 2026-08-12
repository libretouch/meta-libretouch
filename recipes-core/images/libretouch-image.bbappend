# SPDX-License-Identifier: GPL-2.0-only
#
# Diagnostic add-ons for the development images, and nothing else.
#
# There is one image recipe for every machine, so the separation here is by
# machine, not by file: every addition below is gated on libretouch-usb and
# libretouch-net, and libretouch-nand -- the image a real device runs, shipped
# as the Update.stu container -- gets none of it.
#
# The rule for adding things: if a device would be broken without it, it does
# not belong in this file.  Put it in libretouch-image.bb, where every machine
# gets it.  The playback stack and kernel-modules used to be here and were
# therefore missing from the only image that ships.

# A writable overlay dropped in from the build directory.  Purely a
# development convenience, so the shipping image does not get it.
ROOTFS_POSTPROCESS_COMMAND:append:libretouch-usb = " copy_my_files;"
ROOTFS_POSTPROCESS_COMMAND:append:libretouch-net = " copy_my_files;"
copy_my_files() {
    if [ -d "${TOPDIR}/my-files" ]; then
        cp -r "${TOPDIR}/my-files/"* "${IMAGE_ROOTFS}/"
    fi
}

# Hardware pokers.  libdrm-tests carries modetest, which is the only way to
# drive the panel by hand -- note that it takes DRM master, so it will fail
# while libretouch-displayd is running, and stopping that service is the
# supported way to get it.
LIBRETOUCH_DEBUG_TOOLS = " \
    libdrm-tests \
    mpg123 \
    libgpiod-tools \
    evtest \
    devmem2 \
"

# The PipeWire graph is otherwise unobservable from the device: batahola logs
# what it resolved, but nothing shows what the graph actually contains, and
# diagnosing a source that never appears (or a volume that lands on the wrong
# object) means reading node names and params directly.  pipewire-tools brings
# pw-dump, pw-cli and pw-top; wpctl arrives with wireplumber, which the base
# image already installs.
LIBRETOUCH_DEBUG_TOOLS += " pipewire-tools"

# The LVGL GIF player is a bring-up tool for poking the panel by hand; nothing
# starts it, and libretouch-displayd plays the boot animation itself from the
# same artwork.  Dropping this line also drops lvgl, worth ~2 MB, once the
# display server is trusted on hardware.
LIBRETOUCH_DEBUG_TOOLS += " lvgl libretouch-gif-player"

# Package management is useful on the USB and netboot development roots and
# must not be present in the NAND image used for normal booting.
LIBRETOUCH_DEBUG_TOOLS += " libretouch-development-tools"

# The one place the gate is applied.  Collecting the additions into a variable
# first means a new tool cannot be added without a machine override by
# accident -- which is how the playback stack ended up in the wrong image.
IMAGE_INSTALL:append:libretouch-usb = " ${LIBRETOUCH_DEBUG_TOOLS}"
IMAGE_INSTALL:append:libretouch-net = " ${LIBRETOUCH_DEBUG_TOOLS}"
