# SPDX-License-Identifier: MIT
SUMMARY = "Per-eraseblock NAND bit-flip census"
DESCRIPTION = "Reports, for every NAND eraseblock, the worst single ECC step \
and the total bits corrected, so the headroom left against BCH8's eight \
correctable bits per 512-byte step can be seen directly.  The kernel's \
per-partition counters in /sys/class/mtd only give totals, which cannot \
distinguish many blocks with one flip each from one block about to become \
unreadable.  Read-only: it never writes to the flash."
LICENSE = "MIT"
LIC_FILES_CHKSUM = "file://${COMMON_LICENSE_DIR}/MIT;md5=0835ade698e0bcf8506ecda2f7b4f302"

SRC_URI = "file://nandcheck.c"

S = "${UNPACKDIR}"

do_compile() {
    ${CC} ${CFLAGS} -o nandcheck nandcheck.c ${LDFLAGS}
}

do_install() {
    install -d ${D}${sbindir}
    install -m 0755 nandcheck ${D}${sbindir}/nandcheck
}

FILES:${PN} = "${sbindir}/nandcheck"

# Every board carries the same NAND, so every machine can run this.
COMPATIBLE_MACHINE = "^libretouch-"
