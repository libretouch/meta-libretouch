# SPDX-License-Identifier: GPL-2.0-only
SUMMARY = "Batahola playback daemon, CLI and source plugins"
DESCRIPTION = "Batahola owns the audio path.  The daemon holds the PipeWire \
sink, decides which source is allowed to play, and crossfades between them \
rather than cutting -- on a speaker a cut sounds like a fault.  Sources are \
separate processes ('plugins') that register over D-Bus, so a wedged \
Bluetooth stack cannot take the speaker down with it.  This recipe builds \
the daemon, the batahola CLI, and one package per plugin listed below."
HOMEPAGE = "https://github.com/libretouch/batahola"

LICENSE = "GPL-3.0-or-later"
LIC_FILES_CHKSUM = "file://LICENSE;md5=1ebbd3e34237af26da5dc08a4e440464"

SRC_URI = "git://github.com/libretouch/batahola.git;protocol=https;branch=main"

# AUTOREV because the tree is under active development and has no tags to pin
# to: every build takes whatever is committed on main.  Pin SRCREV to a commit
# id when cutting a release, or builds are not reproducible.
SRCREV = "${AUTOREV}"
PV = "0.1.0+git"

# Same as libretouch-ctrl: AUTOREV puts a git hash in PKGV and buildhistory
# compares those with vercmp, so a commit hash starting lower than the last
# one reads as a version going backwards.  Unsatisfiable while SRCREV is
# AUTOREV; demoted to a warning rather than silenced, and worth restoring
# when SRCREV is pinned for a release.
ERROR_QA:remove = "version-going-backwards"
WARN_QA:append = " version-going-backwards"


inherit cargo pkgconfig rust-licenses systemd useradd

# --- Plugins ---------------------------------------------------------------
#
# A plugin id is what appears in the D-Bus name (org.batahola.Plugin.<id>),
# the systemd instance (batahola-plugin@<id>.service) and the binary name
# (/usr/libexec/batahola/batahola-plugin-<id>).  Ids must be valid D-Bus name
# elements, which is why http_stream has an underscore while its cargo package
# -- named after the directory -- has a hyphen.  The two lists are kept
# separate rather than derived because that mismatch is not mechanical.
BATAHOLA_PLUGINS ?= "aux bluetooth http_stream"
BATAHOLA_PLUGIN_CRATES ?= " \
    batahola-plugin-aux \
    batahola-plugin-bluetooth \
    batahola-plugin-http-stream \
"

# --- Build -----------------------------------------------------------------
#
# The crates come straight from crates.io at build time instead of being
# vendored into SRC_URI, which is why do_compile is allowed network access.
# That costs reproducibility and offline builds; the trade is that a
# Cargo.lock change needs no recipe change while both trees are moving.  To
# switch later: drop these two lines and generate the crate:// list with
# `bitbake -c update_crates batahola`.
CARGO_DISABLE_BITBAKE_VENDORING = "1"
do_compile[network] = "1"

# The TLS library would gather its own randomness from the timing of the
# processor before its first connection, which takes seconds on this one. The
# kernel's, seeded by the hardware generator, is there from the start.
export AWS_LC_SYS_NO_JITTER_ENTROPY = "1"

# cargo.bbclass passes --frozen, which is --locked *plus* --offline, so it
# cannot coexist with fetching from crates.io.  --locked keeps the half that
# matters here: Cargo.lock stays authoritative and the build fails rather than
# silently resolving a different dependency graph.
CARGO_BUILD_FLAGS = "-v --locked --target ${RUST_HOST_SYS} ${BUILD_MODE} --manifest-path=${CARGO_MANIFEST_PATH}"

# Only what is packaged is built.  Without this the workspace default would
# also build the control-http plugin, which is deliberately not shipped.
BATAHOLA_SELECTION = " \
    -p batahola-daemon \
    -p batahola-cli \
    ${@' '.join('-p %s' % c for c in d.getVar('BATAHOLA_PLUGIN_CRATES').split())} \
    --features batahola-daemon/pipewire-backend \
"
CARGO_BUILD_FLAGS += "${BATAHOLA_SELECTION}"
RUST_LICENSES_SELECTION = "${BATAHOLA_SELECTION}"

# The workspace sets strip = "symbols" in [profile.release], which is right
# for a binary you ship yourself and wrong here: OE does its own stripping and
# needs the symbol table intact to split it into batahola-dbg.  Stripped
# early, the symbols are simply gone, do_package fails the already-stripped QA
# check, and a backtrace off the device would be bare addresses.  Overridden
# through the environment rather than by editing Cargo.toml so a plain
# `cargo build --release` outside Yocto still produces a stripped binary.
export CARGO_PROFILE_RELEASE_STRIP = "false"

# `null` stays compiled in alongside the PipeWire backend: it costs nothing
# and `batahola-daemon --audio null` is how you tell a routing bug apart from
# an audio-graph bug on real hardware.  The daemon defaults to --audio
# pipewire, so the unit needs no argument.

DEPENDS += "pipewire dbus"

# cargo_common.bbclass points cargo's [http] cainfo at the native sysroot's
# certificate bundle.  Nothing else in this build puts one there, and without
# it every crates.io fetch fails the TLS handshake -- which only matters
# because the crates are fetched at build time rather than vendored.
DEPENDS += "ca-certificates-native"

# pipewire-sys and libspa-sys generate their bindings with bindgen, which
# embeds libclang.  Both have to be aimed at the target sysroot explicitly --
# left alone, bindgen parses the *host* headers, and the first symptom is a
# confusing "'stdbool.h' file not found" from clang's own resource directory.
DEPENDS += "clang-native"
export LIBCLANG_PATH = "${STAGING_LIBDIR_NATIVE}"
export BINDGEN_EXTRA_CLANG_ARGS = "--sysroot=${STAGING_DIR_HOST} -I${STAGING_INCDIR}"

# --- Users -----------------------------------------------------------------
#
# The upstream sysusers.d file is installed too (see do_install): it is the
# artefact the project's packaging documents, and sysusers is idempotent.  But
# the user is *also* created here at image build time, because the units name
# User=batahola and a first boot that has not yet run systemd-sysusers would
# otherwise fail to start the daemon.
USERADD_PACKAGES = "${PN}"
GROUPADD_PARAM:${PN} = "--system batahola; --system batahola-control"
USERADD_PARAM:${PN} = "--system --home /var/lib/batahola --no-create-home \
                       --shell /sbin/nologin --gid batahola --groups audio \
                       --comment 'Batahola playback daemon' batahola"

# --- Install ---------------------------------------------------------------

do_install() {
    install -d ${D}${bindir}
    install -m 0755 ${B}/target/${CARGO_TARGET_SUBDIR}/batahola-daemon ${D}${bindir}/
    install -m 0755 ${B}/target/${CARGO_TARGET_SUBDIR}/batahola ${D}${bindir}/

    install -d ${D}${libexecdir}/batahola
    for id in ${BATAHOLA_PLUGINS}; do
        install -m 0755 ${B}/target/${CARGO_TARGET_SUBDIR}/batahola-plugin-$id \
            ${D}${libexecdir}/batahola/batahola-plugin-$id
    done

    install -d ${D}${systemd_system_unitdir}
    install -m 0644 ${S}/packaging/systemd/batahola.service \
        ${D}${systemd_system_unitdir}/batahola.service
    install -m 0644 ${S}/packaging/systemd/batahola-plugin@.service \
        ${D}${systemd_system_unitdir}/batahola-plugin@.service

    install -d ${D}${datadir}/dbus-1/system.d
    install -m 0644 ${S}/packaging/dbus/org.batahola.Daemon.conf \
        ${D}${datadir}/dbus-1/system.d/org.batahola.Daemon.conf

    install -d ${D}${nonarch_libdir}/sysusers.d
    install -m 0644 ${S}/packaging/sysusers/batahola.conf \
        ${D}${nonarch_libdir}/sysusers.d/batahola.conf

    # config.d and plugins.d are created empty: the daemon reads both, and a
    # plugin package drops a fragment into one of them without having to know
    # whether it is the first to do so.
    install -d ${D}${sysconfdir}/batahola/config.d
    install -d ${D}${sysconfdir}/batahola/plugins.d
    install -m 0644 ${S}/config/batahola.toml \
        ${D}${sysconfdir}/batahola/config.toml

    # The stream client reads the root certificates when it starts, and by
    # default file by file from /etc/ssl/certs: 240 of them, 8 seconds at boot.
    # The same certificates in one file take a fraction of that.
    echo 'SSL_CERT_FILE=${sysconfdir}/ssl/certs/ca-certificates.crt' \
        > ${D}${sysconfdir}/batahola/plugins.d/http_stream.env

    # The CLI reads the same BATAHOLA_BUS_ADDRESS as the daemon and defaults to
    # the session bus too, so without this `batahola status` over ssh fails the
    # same confusing way the daemon did.  Only reaches login shells -- `ssh
    # libretouch batahola status` does not source /etc/profile, so that form
    # still needs the variable passed explicitly.
    install -d ${D}${sysconfdir}/profile.d
    cat > ${D}${sysconfdir}/profile.d/batahola.sh <<'EOF'
# Batahola runs on the system bus on this device; the CLI would otherwise
# look for a session bus that does not exist here.
export BATAHOLA_BUS_ADDRESS=unix:path=/run/dbus/system_bus_socket
EOF
    chmod 0644 ${D}${sysconfdir}/profile.d/batahola.sh
}

# --- Packaging -------------------------------------------------------------

# PACKAGE_BEFORE_PN rather than "PACKAGES =+": it inserts these immediately
# ahead of ${PN} so they claim their binaries, without also jumping ahead of
# ${PN}-dbg and ${PN}-dev, which must keep first refusal on the debug and
# development files.
PACKAGE_BEFORE_PN = "${PN}-plugin-aux ${PN}-plugin-bluetooth ${PN}-plugin-http-stream"

SYSTEMD_PACKAGES = "${PN} ${PN}-plugin-aux ${PN}-plugin-bluetooth ${PN}-plugin-http-stream"
SYSTEMD_SERVICE:${PN} = "batahola.service"
SYSTEMD_SERVICE:${PN}-plugin-aux = "batahola-plugin@aux.service"
SYSTEMD_SERVICE:${PN}-plugin-bluetooth = "batahola-plugin@bluetooth.service"
SYSTEMD_SERVICE:${PN}-plugin-http-stream = "batahola-plugin@http_stream.service"
SYSTEMD_AUTO_ENABLE = "enable"

FILES:${PN} = " \
    ${bindir}/batahola-daemon \
    ${bindir}/batahola \
    ${systemd_system_unitdir}/batahola.service \
    ${systemd_system_unitdir}/batahola-plugin@.service \
    ${datadir}/dbus-1/system.d/org.batahola.Daemon.conf \
    ${nonarch_libdir}/sysusers.d/batahola.conf \
    ${sysconfdir}/batahola \
    ${sysconfdir}/profile.d/batahola.sh \
"
CONFFILES:${PN} = "${sysconfdir}/batahola/config.toml"

FILES:${PN}-plugin-aux = "${libexecdir}/batahola/batahola-plugin-aux"
FILES:${PN}-plugin-bluetooth = "${libexecdir}/batahola/batahola-plugin-bluetooth"
FILES:${PN}-plugin-http-stream = "${libexecdir}/batahola/batahola-plugin-http_stream"

# wireplumber is a runtime dependency rather than a build one: PipeWire
# without a session manager starts and then does nothing, because nothing
# creates the device nodes the daemon links against.
#
# The daemon needs a system bus, not a particular implementation: the
# distro's choice is taken (Arago selects dbus-broker, which conflicts with
# the dbus-daemon package, so naming "dbus" here makes the image unsolvable).
RDEPENDS:${PN} = "pipewire wireplumber ${VIRTUAL-RUNTIME_dbus}"

RDEPENDS:${PN}-plugin-aux = "${PN}"
# The Bluetooth plugin drives BlueZ over the system bus; without bluez5 the
# instance starts and never sees a device.  It runs obexd for covers.
RDEPENDS:${PN}-plugin-bluetooth = "${PN} bluez5 bluez5-obex"
# The stream client loads the system's root certificates (rustls with native
# certs) and refuses to build at all when there are none -- for plain http://
# URLs too. Nothing else in the image pulled them in, so internet radio could
# not play a single station.
RDEPENDS:${PN}-plugin-http-stream = "${PN} ca-certificates"

COMPATIBLE_MACHINE = "^libretouch-"
