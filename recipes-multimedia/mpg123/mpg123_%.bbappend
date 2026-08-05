# SPDX-License-Identifier: GPL-2.0-only
# mpg123.bb prefers pulseaudio over alsa whenever both are in DISTRO_FEATURES
# (see PACKAGECONFIG_ALSA/PACKAGECONFIG in the recipe), which is what our
# distro has. That builds mpg123 with --with-default-audio=pulse, so the
# player refuses to output anywhere without a running pulseaudio daemon.
# We only want direct ALSA output on-device, so pin it explicitly.
PACKAGECONFIG = "alsa"
