# Ship the notices of the crates linked into a Rust recipe's programs.
#
# LICENSE and the image's license manifest only know the recipe itself, as
# the crates are fetched by cargo and not listed in SRC_URI. This installs
# their licence texts as ${datadir}/licenses/${BPN}/third-party.txt, in ${PN}.
#
# RUST_LICENSES_SELECTION has to name the packages and features that are
# built, in cargo's syntax. RUST_LICENSES_EXTRA adds whatever else is compiled
# in, as NAME=FILE with FILE relative to ${S}, or NAME=spdx:ID for a standard
# licence text; no spaces in either.

RUST_LICENSES_SELECTION ?= "--workspace"
RUST_LICENSES_EXTRA ?= ""

RUST_LICENSES_SCRIPT = "${LIBRETOUCH_LAYERDIR}/files/rust-licenses.py"
do_compile[file-checksums] += "${RUST_LICENSES_SCRIPT}:True"

# In do_compile and not later: cargo may have to fetch the sources of crates
# that only other platforms or tests use, and only do_compile has the network.
do_compile:append() {
    extra=""
    for e in ${RUST_LICENSES_EXTRA}; do
        case "$e" in
            *=spdx:*) extra="$extra --extra $e" ;;
            *) extra="$extra --extra ${e%%=*}=${S}/${e#*=}" ;;
        esac
    done
    python3 ${RUST_LICENSES_SCRIPT} --manifest-path ${CARGO_MANIFEST_PATH} \
        --common-licenses ${COMMON_LICENSE_DIR} $extra \
        --output ${B}/third-party.txt -- ${RUST_LICENSES_SELECTION}
}

do_install:append() {
    install -D -m 0644 ${B}/third-party.txt ${D}${datadir}/licenses/${BPN}/third-party.txt
}

FILES:${PN}:append = " ${datadir}/licenses/${BPN}"
