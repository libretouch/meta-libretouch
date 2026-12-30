# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "libretouch device control daemon"
DESCRIPTION = "The daemon that turns the hardware into playback control: it \
reads the keypad, the GPIO buttons and the IR remote, holds the amplifier \
standby line, draws the front display through libretouch-displayd, and issues \
commands to Batahola over the D-Bus control interface.  It also owns BlueZ's \
pairing agent so the confirmation passkey follows the same display policy. \
It runs unprivileged \
and reaches \
the daemon as a member of the batahola-control group, which may drive \
playback but may not impersonate the daemon or a plugin."

LICENSE = "GPL-3.0-or-later"
LIC_FILES_CHKSUM = "file://LICENSE;md5=1ebbd3e34237af26da5dc08a4e440464"

# libretouch-ctrl talks to Batahola over D-Bus only and builds without any of
# its crates, so this is the only checkout.  (The RDEPENDS on batahola below is
# about the running system, not the build.)
SRC_URI = "git://github.com/libretouch/libretouch-ctrl.git;protocol=https;branch=main;destsuffix=libretouch-ctrl"

# AUTOREV: active development, no tags.  Pin it for a release.
SRCREV = "${AUTOREV}"
PV = "0.1.0+git"

# AUTOREV puts git hashes in PKGV, and hashes do not sort: buildhistory's
# version-going-backwards check runs vercmp over them, so a commit whose hash
# happens to start lower than the last one "goes backwards".  It fires about
# half the time, and no amount of committing makes it pass -- the check is
# asking a question the version scheme cannot answer.
#
# Demoted rather than silenced: once SRCREV is pinned for a release the
# versions become orderable again, and a real regression should still be
# visible.  Drop both lines at that point.
ERROR_QA:remove = "version-going-backwards"
WARN_QA:append = " version-going-backwards"

S = "${UNPACKDIR}/libretouch-ctrl"

# The browser app libretouch-http serves.  The image does not run npm: the
# app's built files come from the tarball the repository's web workflow
# publishes, by URL and checksum -- or, while developing, from a local
# build of web/ (npm run build) named by LIBRETOUCH_WEB_DIR, which wins.
# With neither, libretouch-http runs without the app; the API still works.
LIBRETOUCH_WEB_TARBALL ??= "https://github.com/libretouch/libretouch-ctrl/releases/download/web-latest/libretouch-web-0.0.0%2Bg1dc0eada9942.tar.gz"
LIBRETOUCH_WEB_SHA256 ??= "fcfa62791d4aa807274d2dfa2ec169e423775c831e0cc3f4dc5b97d54c76a135"
LIBRETOUCH_WEB_DIR ??= ""
SRC_URI += "${@'%s;name=web;subdir=web-dist' % d.getVar('LIBRETOUCH_WEB_TARBALL') if d.getVar('LIBRETOUCH_WEB_TARBALL') else ''}"
SRC_URI[web.sha256sum] = "${LIBRETOUCH_WEB_SHA256}"
do_install[file-checksums] += "${@'%s:True' % d.getVar('LIBRETOUCH_WEB_DIR') if d.getVar('LIBRETOUCH_WEB_DIR') else ''}"

inherit cargo rust-licenses systemd useradd

# Compiled in: the display fonts, and the logos of the sources.
RUST_LICENSES_EXTRA = " \
    Dosis=crates/libretouch-ctrl-daemon/fonts/LICENSE.dosis \
    Helvetica=crates/libretouch-ctrl-daemon/fonts/LICENSE.helvetica \
    Material-Design-Icons=spdx:Apache-2.0 \
"

# See batahola_git.bb: crates are fetched from crates.io at build time rather
# than vendored, and --frozen (= --locked --offline) is therefore replaced by
# --locked.
CARGO_DISABLE_BITBAKE_VENDORING = "1"
do_compile[network] = "1"
CARGO_BUILD_FLAGS = "-v --locked --target ${RUST_HOST_SYS} ${BUILD_MODE} --manifest-path=${CARGO_MANIFEST_PATH}"

# This workspace also sets strip = "symbols" in [profile.release]; see the
# same override in batahola_git.bb.  OE strips these itself and needs the
# symbol table to build libretouch-ctrl-dbg from.
export CARGO_PROFILE_RELEASE_STRIP = "false"

# The daemon talks DRM to the display and evdev to the input devices; both are
# reached through the kernel uAPI headers, and gpiod is a pure-rust v2 ioctl
# wrapper, so there is no library to link against beyond libc.
#
# ca-certificates-native is needed only because the crates are fetched at
# build time: cargo_common.bbclass aims cargo's [http] cainfo at the native
# sysroot's bundle, and without one the crates.io TLS handshake fails.
DEPENDS += "ca-certificates-native"

# The crates live in ${CARGO_HOME}, outside ${S} and ${B}, so the default
# DEBUG_PREFIX_MAP does not cover them.  rustc's own remap takes all of
# ${WORKDIR}, but crates with C or assembly parts (ring) are built by cc-rs
# with the target gcc and CFLAGS, and those objects would keep the build
# path in their debug info and fail the buildpaths QA check.  This maps them
# to where rustc already puts the Rust side.
#
# Set as the :toolchain-gcc override because rust-common.bbclass empties that
# override (dropping gcc.bbclass's -fcanon-prefix-map, Yocto bug 15976), and a
# plain assignment loses to it.  -fcanon-prefix-map stays out.
DEBUG_PREFIX_MAP_EXTRA:toolchain-gcc = "-ffile-prefix-map=${CARGO_HOME}=${TARGET_DBGSRC_DIR}/sources/cargo_home"

# --- Users -----------------------------------------------------------------
#
# libretouch-gpio owns the gpiochip nodes (see the udev rule); batahola-control
# is created by the batahola recipe and is what lets this daemon issue
# transport commands without being able to claim a Batahola bus name.  The
# dependency is what guarantees that group exists before this user joins it.
USERADD_DEPENDS = "batahola"
USERADD_PACKAGES = "${PN} libretouch-displayd libretouch-http"

# libretouch-display gates who may draw on the panel; the bus policy grants
# the interface to this group rather than to a named user, so a second client
# needs a group membership rather than an edit to the policy file.  It is
# created by the displayd package because that package owns the policy, and
# libretouch-ctrl depends on displayd, which is what orders the two preinsts.
GROUPADD_PARAM:libretouch-displayd = "--system libretouch-display"

# libretouch-control gates org.libretouch.Control1, the bus interface of
# this daemon that libretouch-http uses; the policy grants it to the group.
GROUPADD_PARAM:${PN} = "--system libretouch-ctrl; --system libretouch-gpio; --system libretouch-led; --system libretouch-control; --system libretouch-wifi"

USERADD_PARAM:libretouch-http = "--system --home /var/lib/libretouch-http --no-create-home \
                                 --shell /sbin/nologin --user-group \
                                 --groups batahola-control,libretouch-control \
                                 --comment 'libretouch HTTPS API' libretouch-http"
# `video` is gone: this daemon no longer opens the DRM card -- see the
# display server -- so it has no business with /dev/dri.
USERADD_PARAM:${PN} = "--system --home /var/lib/libretouch-ctrl --no-create-home \
                       --shell /sbin/nologin --gid libretouch-ctrl \
                       --groups batahola-control,input,libretouch-gpio,libretouch-display,libretouch-led,libretouch-wifi \
                       --comment 'libretouch control daemon' libretouch-ctrl"

do_install() {
    install -d ${D}${bindir}
    install -m 0755 ${B}/target/${CARGO_TARGET_SUBDIR}/libretouch-ctrl ${D}${bindir}/

    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${S}/packaging/systemd/libretouch-ctrl.service \
        ${D}${systemd_system_unitdir}/libretouch-ctrl.service

    install -d ${D}${nonarch_libdir}/sysusers.d
    install -m 0644 ${S}/packaging/sysusers/libretouch-ctrl.conf \
        ${D}${nonarch_libdir}/sysusers.d/libretouch-ctrl.conf

    install -d ${D}${nonarch_libdir}/tmpfiles.d
    install -m 0644 ${S}/packaging/tmpfiles/libretouch-ctrl.conf \
        ${D}${nonarch_libdir}/tmpfiles.d/libretouch-ctrl.conf

    # /lib/udev/rules.d rather than /etc: the rule ships with the package, and
    # the /etc copy is where an installation overrides one.  Same split as
    # libretouch-ubihealthd.
    install -d ${D}${nonarch_base_libdir}/udev/rules.d
    install -m 0644 ${S}/packaging/udev/70-libretouch-ctrl-gpio.rules \
        ${D}${nonarch_base_libdir}/udev/rules.d/70-libretouch-ctrl-gpio.rules

    install -d ${D}${sysconfdir}/libretouch-ctrl
    install -m 0644 ${S}/packaging/libretouch-ctrl.toml \
        ${D}${sysconfdir}/libretouch-ctrl/libretouch-ctrl.toml

    # --- Wi-Fi ----------------------------------------------------------
    # wpa_supplicant under our own unit, which starts with the interface and
    # keeps the saved networks in /var, and the addresses of the connection
    # and of the setup network.
    install -m 0644 ${S}/packaging/systemd/libretouch-wifi.service \
        ${D}${systemd_system_unitdir}/libretouch-wifi.service
    install -d ${D}${systemd_unitdir}/network
    install -m 0644 ${S}/packaging/network/*.network ${D}${systemd_unitdir}/network/
    install -d ${D}${datadir}/libretouch-ctrl
    install -m 0644 ${S}/packaging/wpa_supplicant.conf \
        ${D}${datadir}/libretouch-ctrl/wpa_supplicant.conf

    # --- Host name ------------------------------------------------------
    # Derived from the device name; the daemon may not change it itself.
    install -m 0644 ${S}/packaging/systemd/libretouch-hostname.service \
        ${S}/packaging/systemd/libretouch-hostname.path ${D}${systemd_system_unitdir}/
    install -D -m 0755 ${S}/packaging/apply-hostname \
        ${D}${libexecdir}/libretouch-ctrl/apply-hostname

    # --- display server ------------------------------------------------
    # Built from the same cargo workspace, so it costs no extra compile, but
    # packaged separately: it is an independent daemon with its own lifetime
    # and starts long before this one.
    install -m 0755 ${B}/target/${CARGO_TARGET_SUBDIR}/libretouch-displayd \
        ${D}${bindir}/libretouch-displayd

    install -m 0644 ${S}/packaging/systemd/libretouch-displayd.service \
        ${D}${systemd_system_unitdir}/libretouch-displayd.service

    install -d ${D}${datadir}/dbus-1/system.d
    install -m 0644 ${S}/packaging/dbus/org.libretouch.Display.conf \
        ${D}${datadir}/dbus-1/system.d/org.libretouch.Display.conf

    install -d ${D}${docdir}/libretouch
    install -m 0644 ${S}/docs/display-server.md \
        ${D}${docdir}/libretouch/display-server.md

    install -m 0644 ${S}/packaging/dbus/org.libretouch.Control.conf \
        ${D}${datadir}/dbus-1/system.d/org.libretouch.Control.conf

    # --- HTTPS API and browser app ---------------------------------------
    install -m 0755 ${B}/target/${CARGO_TARGET_SUBDIR}/libretouch-http \
        ${D}${bindir}/libretouch-http
    install -m 0644 ${S}/packaging/systemd/libretouch-http.service \
        ${D}${systemd_system_unitdir}/libretouch-http.service
    install -m 0644 ${S}/packaging/systemd/libretouch-http-takeover.service \
        ${D}${systemd_system_unitdir}/libretouch-http-takeover.service
    install -m 0644 ${S}/packaging/systemd/libretouch-http.socket \
        ${D}${systemd_system_unitdir}/libretouch-http.socket
    install -d ${D}${sysconfdir}/libretouch-http
    install -m 0644 ${S}/packaging/libretouch-http.toml \
        ${D}${sysconfdir}/libretouch-http/config.toml
    # The announcement on the network, made by systemd-resolved.
    install -d ${D}${systemd_unitdir}/dnssd ${D}${systemd_unitdir}/resolved.conf.d
    install -m 0644 ${S}/packaging/dnssd/libretouch-http.dnssd ${D}${systemd_unitdir}/dnssd/
    install -m 0644 ${S}/packaging/resolved/libretouch-http.conf \
        ${D}${systemd_unitdir}/resolved.conf.d/
    install -m 0644 ${S}/docs/openapi.yaml ${D}${docdir}/libretouch/openapi.yaml
    web="${LIBRETOUCH_WEB_DIR}"
    [ -n "$web" ] || web="${UNPACKDIR}/web-dist"
    if [ -f "$web/index.html" ]; then
        install -d ${D}${datadir}/libretouch-http/web
        cp -R --no-preserve=ownership "$web"/. ${D}${datadir}/libretouch-http/web/
        find ${D}${datadir}/libretouch-http/web -type d -exec chmod 0755 {} +
        find ${D}${datadir}/libretouch-http/web -type f -exec chmod 0644 {} +
    else
        bbwarn "no browser app: set LIBRETOUCH_WEB_TARBALL or LIBRETOUCH_WEB_DIR"
    fi
}

# Split out even though one image serves every machine and both packages
# always ship together: the two are separate daemons with separate lifetimes,
# users and units, and a package apiece keeps that visible.  It also keeps the
# door open for an image that wants the panel without the control daemon
# (bring-up, a display-only variant) without the recipe having to change.
PACKAGE_BEFORE_PN = "libretouch-displayd libretouch-http"

SYSTEMD_PACKAGES = "${PN} libretouch-displayd libretouch-http"
SYSTEMD_SERVICE:${PN} = "libretouch-ctrl.service libretouch-wifi.service \
                         libretouch-hostname.service libretouch-hostname.path"
# The socket starts the service on the first connection.
SYSTEMD_SERVICE:libretouch-http = "libretouch-http.socket libretouch-http.service"
SYSTEMD_SERVICE:libretouch-displayd = "libretouch-displayd.service"
SYSTEMD_AUTO_ENABLE = "enable"

FILES:libretouch-displayd = " \
    ${bindir}/libretouch-displayd \
    ${systemd_system_unitdir}/libretouch-displayd.service \
    ${datadir}/dbus-1/system.d/org.libretouch.Display.conf \
    ${docdir}/libretouch/display-server.md \
"

# The boot animation asset, not the LVGL player: the server decodes the GIF
# itself.  A missing file is survivable -- the server starts with the panel
# off and waits for a client -- but a device with no boot splash looks broken.
#
# It is installed on machines without an OLED too, and is meant to be: one
# image serves every device, and the server exits 0 when it finds no panel
# rather than restarting against hardware that will never appear.  The asset
# is a few kB, so carrying it there is cheaper than a machine-conditional
# package set.  See display-server.md, "Devices without a display".
RDEPENDS:libretouch-displayd = "libretouch-boot-splash-image"

FILES:libretouch-http = " \
    ${bindir}/libretouch-http \
    ${systemd_system_unitdir}/libretouch-http.service \
    ${systemd_system_unitdir}/libretouch-http-takeover.service \
    ${systemd_system_unitdir}/libretouch-http.socket \
    ${systemd_unitdir}/dnssd \
    ${systemd_unitdir}/resolved.conf.d \
    ${sysconfdir}/libretouch-http \
    ${datadir}/libretouch-http \
    ${docdir}/libretouch/openapi.yaml \
"
CONFFILES:libretouch-http = "${sysconfdir}/libretouch-http/config.toml"
# Useless without the two daemons it translates for; the dependency on this
# recipe's main package also orders the libretouch-control group before
# this user joins it.
RDEPENDS:libretouch-http = "${PN} batahola"

FILES:${PN} = " \
    ${bindir}/libretouch-ctrl \
    ${datadir}/dbus-1/system.d/org.libretouch.Control.conf \
    ${systemd_system_unitdir}/libretouch-ctrl.service \
    ${systemd_system_unitdir}/libretouch-wifi.service \
    ${systemd_system_unitdir}/libretouch-hostname.service \
    ${systemd_system_unitdir}/libretouch-hostname.path \
    ${libexecdir}/libretouch-ctrl \
    ${systemd_unitdir}/network \
    ${datadir}/libretouch-ctrl \
    ${nonarch_libdir}/sysusers.d/libretouch-ctrl.conf \
    ${nonarch_libdir}/tmpfiles.d/libretouch-ctrl.conf \
    ${nonarch_base_libdir}/udev/rules.d/70-libretouch-ctrl-gpio.rules \
    ${sysconfdir}/libretouch-ctrl \
"
CONFFILES:${PN} = "${sysconfdir}/libretouch-ctrl/libretouch-ctrl.toml"

# The daemon is useless without something to control: it exits its command
# path immediately if the Batahola bus name is absent.
#
# libretouch-displayd is a hard dependency rather than a recommendation: this
# daemon has no other way to reach the panel now, and the dependency is also
# what guarantees the libretouch-display group exists before this user joins
# it at rootfs time.
RDEPENDS:${PN} = "batahola bluez5 libretouch-bluetooth-config libretouch-displayd wpa-supplicant"

COMPATIBLE_MACHINE = "^libretouch-"
