#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-only
"""
Build a Bose SoundTouch Update.stu file from the clean-room network installer
and individually-built boot artifacts (kernel uImage and rootfs UBI image,
with optional MLO and u-boot.img).

The container format is a simple sectioned layout: a 20-byte global header
followed by sections that walk from the header to EOF. Every CRC field is a
standard zlib.crc32:

  - global header checksum (0x10): crc32 of the 16 preceding header bytes;
  - per-section header CRC (0x120): crc32 of the 0x120 preceding header bytes;
  - per-section payload CRC (0x118): crc32 of the section data.

The per-section flag at 0x11C is zero on SoftwareUpdateInstaller and all type=1
NAND-flashable sections emitted here; nothing this build produces needs another
value.

By default this builds linuxPatched and ubi.img. If --installer is supplied,
SoftwareUpdateInstaller is the first section, making the same package usable
over the network update path as well. The clean-room installer accepts only the
kernel and rootfs sections and writes only their inactive slots.

The build never includes ARMUpdate, UbootUpdate, or SCMReset_Update. Their jobs
are performed directly by the clean-room SoftwareUpdateInstaller.

Usage:
    # normal update: kernel + rootfs only
    ./build_stu.py -o Update.stu \\
        --kernel tmp/deploy/images/spotty/uImage \\
        --rootfs tmp/deploy/images/spotty/libretouch-image-spotty.ubi \\
        --version 28.0.0.0.0

    # bootloader update: also include MLO + u-boot.img
    ./build_stu.py -o Update.stu \\
        --kernel tmp/deploy/images/spotty/uImage \\
        --rootfs tmp/deploy/images/spotty/libretouch-image-spotty.ubi \\
        --mlo tmp/deploy/images/spotty/MLO \\
        --uboot tmp/deploy/images/spotty/u-boot.img \\
        --version 28.0.0.0.0 \\
        --board-tag "sm2/spotty"
"""

import argparse
import struct
import sys
import zlib
from pathlib import Path

STU_MAGIC = b"BOSE"
STU_HEADER_SIZE = 20
STU_SECTION_HDR_SIZE = 292
STU_HDRSIZE_FIELD = 20  # constant at offset 0x00 of the global header

NAME_FIELD_SIZE = 128   # offset 0x04, 128 bytes
REV_FIELD_SIZE = 132    # offset 0x94, 132 bytes

# The kernel section is zero-padded to a 64 KiB boundary.  This is more than
# cosmetic: a network update stalls at the kernel-to-rootfs boundary unless the
# kernel section is aligned.  U-Boot ignores the bytes after the length declared
# by the uImage header, so the padding is also safe for the bootloader-native
# updater.
KERNEL_SECTION_ALIGNMENT = 64 * 1024


def _padded(s: str, size: int, label: str) -> bytes:
    raw = s.encode("ascii")
    if len(raw) >= size:
        raise ValueError(f"{label} {s!r} is {len(raw)} bytes, must be < {size}")
    return raw + b"\x00" * (size - len(raw))


def build_section(name: str, payload: bytes, section_id: int, rev: str,
                  section_type: int = 1, flag: int = 0) -> bytes:
    """Build one 292-byte section header and payload."""
    header = bytearray(STU_SECTION_HDR_SIZE)
    struct.pack_into(">I", header, 0x00, section_type)
    header[0x04:0x04 + NAME_FIELD_SIZE] = _padded(name, NAME_FIELD_SIZE, "name")
    struct.pack_into(">I", header, 0x84, len(payload))       # data_size
    struct.pack_into(">I", header, 0x88, len(payload))       # total_size (dup)
    struct.pack_into(">I", header, 0x8C, section_id)         # id (groups pairs)
    struct.pack_into(">I", header, 0x90, 0)                  # pn (always 0 in real files)
    header[0x94:0x94 + REV_FIELD_SIZE] = _padded(rev, REV_FIELD_SIZE, "rev")
    crc = zlib.crc32(payload) & 0xFFFFFFFF
    struct.pack_into(">I", header, 0x118, crc)
    struct.pack_into(">I", header, 0x11C, flag)
    # 0x120: CRC32 of the preceding 0x120 header bytes, present in the
    # 292-byte layout.
    hdr_crc = zlib.crc32(bytes(header[0:0x120])) & 0xFFFFFFFF
    struct.pack_into(">I", header, 0x120, hdr_crc)
    return bytes(header) + payload


def build_stu(sections: list[bytes], version: int) -> bytes:
    body = b"".join(sections)
    total_size = STU_HEADER_SIZE + len(body)

    header = bytearray(STU_HEADER_SIZE)
    struct.pack_into(">I", header, 0x00, STU_HDRSIZE_FIELD)
    header[0x04:0x08] = STU_MAGIC
    struct.pack_into(">I", header, 0x08, total_size)
    struct.pack_into(">I", header, 0x0C, STU_SECTION_HDR_SIZE)
    # chksum at 0x10: CRC32 of the preceding 16 bytes (0x00-0x0F).  The same
    # in both header generations.
    crc = zlib.crc32(bytes(header[0:0x10])) & 0xFFFFFFFF
    struct.pack_into(">I", header, 0x10, crc)

    return bytes(header) + body


def read_file(path: str, label: str) -> bytes:
    p = Path(path)
    if not p.is_file():
        print(f"error: {label} not found: {path}", file=sys.stderr)
        sys.exit(1)
    return p.read_bytes()


def pad_to(data: bytes, alignment: int) -> bytes:
    """Return *data* padded with zeroes to an *alignment*-byte boundary."""
    padding = (-len(data)) % alignment
    return data + b"\x00" * padding


def main():
    ap = argparse.ArgumentParser(
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    ap.add_argument("-o", "--output", required=True, help="Output .stu path")
    ap.add_argument("--kernel", required=True, help="Kernel uImage (linuxPatched section)")
    ap.add_argument("--rootfs", required=True, help="Rootfs UBI image (ubi.img section)")
    ap.add_argument("--installer", help="Clean-room SoftwareUpdateInstaller. "
                                         "Placed first for network updates.")
    ap.add_argument("--mlo", help="MLO/SPL binary -- also include a bootloader update. "
                                   "Requires --uboot too.")
    ap.add_argument("--uboot", help="u-boot.img -- also include a bootloader update. "
                                     "Requires --mlo too.")
    ap.add_argument("--version", default="28.0.0.0.0",
                     help="Firmware version string, e.g. 28.0.0.0.0. The leading "
                          "component must be > 7: the U-Boot updater parses it out "
                          "of the ubi.img revision and refuses anything lower with "
                          "'Version is not valid for SM2 board'.")
    ap.add_argument("--board-tag", default="sm2/spotty",
                     help="Board/model tag appended to the rootfs rev field, "
                          "e.g. 'sm2/spotty' (matches the real sample's "
                          "'<version>@sm2/spotty+mojo+binky' pattern)")
    ap.add_argument("--uboot-version", default="U-Boot (custom build)",
                     help="Rev string stamped on the MLO/u-boot.img sections")
    args = ap.parse_args()

    if bool(args.mlo) != bool(args.uboot):
        print("error: --mlo and --uboot must be given together", file=sys.stderr)
        sys.exit(1)
    if args.installer and args.mlo:
        print("error: the clean-room network installer intentionally refuses "
              "bootloader sections; do not combine --installer with "
              "--mlo/--uboot", file=sys.stderr)
        sys.exit(1)

    kernel_unpadded = read_file(args.kernel, "kernel uImage")
    kernel = pad_to(kernel_unpadded, KERNEL_SECTION_ALIGNMENT)
    rootfs = read_file(args.rootfs, "rootfs UBI image")

    if len(kernel) != len(kernel_unpadded):
        print(f"Padding linuxPatched from {len(kernel_unpadded):,} to "
              f"{len(kernel):,} bytes ({KERNEL_SECTION_ALIGNMENT // 1024} KiB "
              "boundary).")

    kernel_rev = args.version
    rootfs_rev = f"{args.version}@{args.board_tag}"

    components = [
        ("linuxPatched", kernel, 2, kernel_rev, 1, 0),
        ("ubi.img", rootfs, 2, rootfs_rev, 1, 0),
    ]

    if args.installer:
        installer = read_file(args.installer, "SoftwareUpdateInstaller")
        components.insert(0, ("SoftwareUpdateInstaller", installer, 1, "", 0, 0))

    if args.mlo:
        mlo = read_file(args.mlo, "MLO")
        uboot = read_file(args.uboot, "u-boot.img")
        components += [
            ("MLO", mlo, 3, args.uboot_version, 1, 0),
            ("u-boot.img", uboot, 3, args.uboot_version, 1, 0),
        ]
    else:
        print("Building a kernel+rootfs update (no MLO/u-boot.img sections --")
        print("the bootloader will not be touched by this update).")
        print()

    sections = [build_section(name, payload, section_id=sid, rev=rev,
                              section_type=section_type, flag=flag)
                for name, payload, sid, rev, section_type, flag in components]

    data = build_stu(sections, version=STU_HDRSIZE_FIELD)

    out = Path(args.output)
    out.write_bytes(data)

    print(f"Wrote {out} ({len(data):,} bytes)")
    print("Sections:")
    for name, payload, _sid, _rev, _type, _flag in components:
        print(f"  {name:16s} {len(payload):>12,} bytes")
    print()
    print("All CRC fields (global header 0x10, per-section header 0x120, and")
    print("per-section payload 0x118) are zlib.crc32 over the bytes that")
    print("precede them. The per-section flag at 0x11C is left zero.")


if __name__ == "__main__":
    main()
