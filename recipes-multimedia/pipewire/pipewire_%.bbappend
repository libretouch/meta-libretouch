# SPDX-License-Identifier: GPL-2.0-only
#
# meta-multimedia's default PACKAGECONFIG is written for a desktop.  Most of
# it arrives unconditionally -- see the last line of PACKAGECONFIG:class-target
# in pipewire_1.6.x.bb -- so it applies to an appliance that only ever moves
# stereo PCM between an ALSA codec, BlueZ and a few network sources.
#
# Subtracting rather than restating the list on purpose: the parts worth
# keeping (alsa, bluez, systemd, udev) are chosen by DISTRO_FEATURES in the
# original, and restating it here would freeze that logic and silently drop
# whatever a future upgrade adds.
#
#   vulkan     Arago turns this on distro-wide (arago.conf: DISTRO_FEATURES
#              :append = " vulkan"), which reaches PipeWire through the
#              'alsa vulkan pulseaudio' filter and drags in vulkan-headers and
#              vulkan-loader.  It builds a compute plugin for video effects;
#              there is no GPU path here and no video to apply it to.
#   gstreamer  pulls gstreamer1.0 and -plugins-base for the pipewiresrc/sink
#   gsettings  elements and a GSettings schema store.  Nothing reads either.
#   flatpak    sandbox portal support; no sandbox here.
#   jack       a JACK server and libjack, for a DAW this device is not.
#   libcamera  camera and video capture stacks.
#   v4l2
#   libusb     USB device probing for camera/MIDI enumeration.
#   avahi      mDNS, and raop needs OpenSSL with it -- both only serve
#   raop       AirPlay discovery, which Batahola does not implement.
#   webrtc-echo-cancelling
#              webrtc-audio-processing (-1 on 1.0.x, -2 from 1.6, and this
#              tree's meta-oe has no -2), for conferencing echo cancellation
#              on a device with no microphone.
#
# Deliberately kept: alsa (the sink binds an ALSA device), bluez and its
# codecs (the Batahola Bluetooth plugin needs A2DP), systemd and
# systemd-system-service (this runs as a system service, see the wireplumber
# bbappend), udev (device discovery), volume, and pw-cat/sndfile/readline,
# which are how pw-play and pw-cli let you prove the graph works by hand
# during bring-up.  Drop that last group once the audio path is trusted.
#
# bluez-aac is not in the recipe's own default because upstream gates it on
# the bare "commercial" licence flag, which the distro deliberately does not
# grant -- see libretouch.conf. aptX arrives with the recipe default.
PACKAGECONFIG:append = " bluez-lc3 bluez-aac"

PACKAGECONFIG:remove = " \
    vulkan \
    gstreamer \
    gsettings \
    flatpak \
    jack \
    libcamera \
    v4l2 \
    libusb \
    avahi \
    raop \
    webrtc-echo-cancelling \
"

# The image names the modules and plugins it needs; see libretouch-image.bb.
RRECOMMENDS:${PN}:remove:class-target = "pipewire-modules-meta pipewire-spa-plugins-meta"
