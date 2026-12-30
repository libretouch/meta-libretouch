# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "ALSA configuration for the SM2 audio stack"
DESCRIPTION = "Configure ALSA plug plugin for 46.875 kHz sample rate conversion and provide AIC3256 DSP firmware"
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = "file://asound.conf \
           file://libretouch-audio.conf \
           file://10-libretouch-rate.conf \
           file://10-libretouch-features.conf \
           file://10-libretouch-pipewire-features.conf \
           file://20-libretouch-alsa.conf \
           file://10-libretouch-rate.toml \
           file://20-libretouch-volume.toml \
           file://30-libretouch-bass.conf \
           file://30-libretouch-bass.toml \
           file://40-libretouch-routing.toml \
           file://10-libretouch-wireplumber-state.conf \
           file://aux.toml \
           file://71-libretouch-sound.rules \
           file://ucm2/libretouch/libretouch.conf \
           file://ucm2/libretouch/HiFi.conf \
"

S = "${UNPACKDIR}"

do_install() {
    # UCM.  alsa-lib looks the card up twice: once under the card's driver
    # name in conf.d, once by the path the conf.d entry points at.  Both have
    # to exist or the lookup fails with -2, which is what PipeWire was hitting
    # before it fell back to its generic profile.
    install -d ${D}${datadir}/alsa/ucm2/libretouch
    install -m 0644 ${UNPACKDIR}/ucm2/libretouch/libretouch.conf \
        ${D}${datadir}/alsa/ucm2/libretouch/libretouch.conf
    install -m 0644 ${UNPACKDIR}/ucm2/libretouch/HiFi.conf \
        ${D}${datadir}/alsa/ucm2/libretouch/HiFi.conf
    install -d ${D}${datadir}/alsa/ucm2/conf.d/libretouch
    ln -sf ../../libretouch/libretouch.conf \
        ${D}${datadir}/alsa/ucm2/conf.d/libretouch/libretouch.conf

    # Gives the card the name WirePlumber and Batahola know it by.
    install -d ${D}${nonarch_base_libdir}/udev/rules.d
    install -m 0644 ${UNPACKDIR}/71-libretouch-sound.rules \
        ${D}${nonarch_base_libdir}/udev/rules.d/71-libretouch-sound.rules

    install -d ${D}${sysconfdir}
    install -m 0644 ${UNPACKDIR}/asound.conf ${D}${sysconfdir}/asound.conf
    install -d ${D}${sysconfdir}/modules-load.d
    install -m 0644 ${UNPACKDIR}/libretouch-audio.conf \
        ${D}${sysconfdir}/modules-load.d/libretouch-audio.conf

    # The 46875 Hz codec rate again, for the two consumers that cannot read
    # asound.conf: the PipeWire graph and the Batahola sink.  Kept here rather
    # than in their own recipes so the number lives in one place -- three
    # copies that can disagree is how a 0.16% pitch error gets shipped.
    install -d ${D}${sysconfdir}/pipewire/pipewire.conf.d
    install -m 0644 ${UNPACKDIR}/10-libretouch-rate.conf \
        ${D}${sysconfdir}/pipewire/pipewire.conf.d/10-libretouch-rate.conf
    install -m 0644 ${UNPACKDIR}/10-libretouch-pipewire-features.conf \
        ${D}${sysconfdir}/pipewire/pipewire.conf.d/10-libretouch-features.conf
    # The bass setting's filter, and Batahola pointed through it.
    install -m 0644 ${UNPACKDIR}/30-libretouch-bass.conf \
        ${D}${sysconfdir}/pipewire/pipewire.conf.d/30-libretouch-bass.conf

    install -d ${D}${sysconfdir}/wireplumber/wireplumber.conf.d
    install -m 0644 ${UNPACKDIR}/10-libretouch-features.conf \
        ${D}${sysconfdir}/wireplumber/wireplumber.conf.d/10-libretouch-features.conf
    install -m 0644 ${UNPACKDIR}/20-libretouch-alsa.conf \
        ${D}${sysconfdir}/wireplumber/wireplumber.conf.d/20-libretouch-alsa.conf

    install -d ${D}${sysconfdir}/batahola/config.d
    install -m 0644 ${UNPACKDIR}/10-libretouch-rate.toml \
        ${D}${sysconfdir}/batahola/config.d/10-libretouch-rate.toml
    # The volume law, trim, startup level and Bluetooth volume handling:
    # what 0..100% means on this speaker.
    install -m 0644 ${UNPACKDIR}/20-libretouch-volume.toml \
        ${D}${sysconfdir}/batahola/config.d/20-libretouch-volume.toml
    install -m 0644 ${UNPACKDIR}/30-libretouch-bass.toml \
        ${D}${sysconfdir}/batahola/config.d/30-libretouch-bass.toml
    # One source at a time: what this processor can keep up with.
    install -m 0644 ${UNPACKDIR}/40-libretouch-routing.toml \
        ${D}${sysconfdir}/batahola/config.d/40-libretouch-routing.toml

    # A state directory for WirePlumber, so the route levels it saves
    # survive a restart instead of coming back at its default.
    install -d ${D}${systemd_system_unitdir}/wireplumber.service.d
    install -m 0644 ${UNPACKDIR}/10-libretouch-wireplumber-state.conf \
        ${D}${systemd_system_unitdir}/wireplumber.service.d/10-libretouch-state.conf

    # The aux plugin's own settings.  Not a config.d drop-in: plugin settings
    # are one whole file per plugin, and Batahola ships plugins.d empty, so
    # without this the plugin runs on its reference board's node name and
    # rate.  Here rather than in the batahola recipe because the node name is
    # derived from the UCM profile installed above -- the two have to move
    # together.
    install -d ${D}${sysconfdir}/batahola/plugins.d
    install -m 0644 ${UNPACKDIR}/aux.toml \
        ${D}${sysconfdir}/batahola/plugins.d/aux.toml
}

FILES:${PN} = " \
    ${sysconfdir}/asound.conf \
    ${sysconfdir}/modules-load.d/libretouch-audio.conf \
    ${sysconfdir}/pipewire/pipewire.conf.d/10-libretouch-features.conf \
    ${sysconfdir}/pipewire/pipewire.conf.d/10-libretouch-rate.conf \
    ${sysconfdir}/pipewire/pipewire.conf.d/30-libretouch-bass.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/10-libretouch-features.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/20-libretouch-alsa.conf \
    ${sysconfdir}/batahola/config.d/10-libretouch-rate.toml \
    ${sysconfdir}/batahola/config.d/20-libretouch-volume.toml \
    ${sysconfdir}/batahola/config.d/30-libretouch-bass.toml \
    ${sysconfdir}/batahola/config.d/40-libretouch-routing.toml \
    ${sysconfdir}/batahola/plugins.d/aux.toml \
    ${systemd_system_unitdir}/wireplumber.service.d/10-libretouch-state.conf \
    ${datadir}/alsa/ucm2/libretouch \
    ${datadir}/alsa/ucm2/conf.d/libretouch \
    ${nonarch_base_libdir}/udev/rules.d/71-libretouch-sound.rules \
"

# UCM describes the board, not a preference, so it ships under ${datadir}
# and is deliberately absent from CONFFILES: an update should replace it.

CONFFILES:${PN} = " \
    ${sysconfdir}/asound.conf \
    ${sysconfdir}/modules-load.d/libretouch-audio.conf \
    ${sysconfdir}/pipewire/pipewire.conf.d/10-libretouch-features.conf \
    ${sysconfdir}/pipewire/pipewire.conf.d/10-libretouch-rate.conf \
    ${sysconfdir}/pipewire/pipewire.conf.d/30-libretouch-bass.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/10-libretouch-features.conf \
    ${sysconfdir}/wireplumber/wireplumber.conf.d/20-libretouch-alsa.conf \
    ${sysconfdir}/batahola/config.d/10-libretouch-rate.toml \
    ${sysconfdir}/batahola/config.d/20-libretouch-volume.toml \
    ${sysconfdir}/batahola/config.d/30-libretouch-bass.toml \
    ${sysconfdir}/batahola/config.d/40-libretouch-routing.toml \
    ${sysconfdir}/batahola/plugins.d/aux.toml \
"
