# SPDX-License-Identifier: GPL-2.0-only
FILESEXTRAPATHS:prepend := "${THISDIR}/files:"

# Fixes lv_linux_drm_set_file() calling lv_display_set_buffers() before
# lv_display_set_resolution(), which trips a DIRECT-mode size assert (and
# silently skips setting the real buffers) on any panel smaller than the
# 800x480 placeholder resolution - e.g. our 128x96 OLED. Upstream bug, see
# https://github.com/lvgl/lvgl/blob/e1c0b21b2723d391b885de4b2ee5cc997eccca91/src/drivers/display/drm/lv_linux_drm.c#L152-L156
SRC_URI += "file://0001-fix-drm-set-resolution-before-buffers.patch"

# Enable LVGL's built-in GIF decoder (src/libs/gif) for libretouch-gif-player.
# Not part of the LVGL_CONFIG_* set handled by meta-oe's lv-conf.inc, so patch
# the generated lv_conf.h ourselves after it runs its own do_configure:append.
LVGL_CONFIG_USE_GIF ?= "1"

# Compile logging in (meta-oe's lv-conf.inc defaults it off) so LVGL's own
# LV_LOG_ERROR/LV_LOG_INFO calls (e.g. "DRM subsystem and buffer mapped
# successfully", or connector/atomic-commit failures) exist to be shown at
# all. Leave LV_LOG_PRINTF off though - that would unconditionally print
# every log line for every LVGL consumer. Instead each app opts in at
# runtime via lv_log_register_print_cb() (libretouch-gif-player does this
# behind a -vv flag).
LVGL_CONFIG_LV_USE_LOG = "1"
LVGL_CONFIG_LV_LOG_PRINTF = "0"
LVGL_CONFIG_LV_LOG_LEVEL = "LV_LOG_LEVEL_INFO"

# meta-oe's default 64KB LVGL heap (lv-conf.inc) is too small for a decoded
# GIF: gifdec allocates sizeof(gd_GIF) + 5*w*h bytes up front (canvas +
# frame buffers), e.g. ~61.6KB alone for a 128x96 GIF, leaving no room for
# anything else. lv_malloc() then fails and gd_open_gif_data() returns NULL
# with no log message (gif_open()'s only unlogged failure branch), which
# just shows up as lv_gif_set_src(): "Couldn't load the source". Match the
# 256KB meta-oe already uses in its own lvgl-demo-fb_9.1.0.bb for the same
# reason.
LVGL_CONFIG_LV_MEM_SIZE = "(256 * 1024U)"

do_configure:append() {
    sed -r -e "s|^([[:space:]]*#define LV_USE_GIF[[:space:]]).*|\1${LVGL_CONFIG_USE_GIF}|" \
        -i "${S}/lv_conf.h"
}
