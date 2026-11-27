# SPDX-License-Identifier: GPL-2.0-only
FILESEXTRAPATHS:prepend := "${THISDIR}/files:"

# meta-oe configures LVGL through Kconfig: lv-conf.inc concatenates its
# defconfig with every *.cfg in SRC_URI and generates lv_conf.h from the
# result.  Everything this layer changes is in libretouch.cfg:
#
# - LV_USE_GIF: LVGL's built-in GIF decoder (src/libs/gif), for
#   libretouch-gif-player.
#
# - LV_MEM_SIZE_KILOBYTES=256: the default 64 KB heap is too small for a
#   decoded GIF.  gifdec allocates sizeof(gd_GIF) + 5*w*h bytes up front
#   (canvas + frame buffers), e.g. ~61.6 KB alone for a 128x96 GIF, leaving no
#   room for anything else.  lv_malloc() then fails and gd_open_gif_data()
#   returns NULL with no log message, which only shows up as lv_gif_set_src():
#   "Couldn't load the source".
#
# - LV_USE_LOG at INFO, without LV_LOG_PRINTF: compiles LVGL's own
#   LV_LOG_ERROR/LV_LOG_INFO calls in (e.g. "DRM subsystem and buffer mapped
#   successfully", or connector/atomic-commit failures) so they exist to be
#   shown at all, without printing every line for every LVGL consumer.  Each
#   app opts in at runtime via lv_log_register_print_cb()
#   (libretouch-gif-player does this behind a -vv flag).
#
# The DRM resolution-before-buffers fix this layer used to carry against
# 9.1.0 is upstream as of 9.4.0.
SRC_URI += "file://libretouch.cfg"
