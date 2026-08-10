#!/usr/bin/env python3
"""Verify the hardware contract of a Rhino AIC3256 PurePath export."""

from pathlib import Path
import sys


def parse_cfg(path: Path) -> dict[tuple[int, int], int]:
    writes: dict[tuple[int, int], int] = {}
    page = 0
    next_reg: int | None = None

    for line_number, raw_line in enumerate(path.read_text().splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#") or line.startswith("d "):
            continue

        fields = line.split()
        if fields[0] == "w" and len(fields) == 4:
            reg = int(fields[2], 16)
            value = int(fields[3], 16)
            if reg == 0:
                page = value
            elif reg < 128:
                writes[page, reg] = value
            next_reg = reg + 1
        elif fields[0] == ">" and len(fields) == 2 and next_reg is not None:
            value = int(fields[1], 16)
            if next_reg < 128:
                writes[page, next_reg] = value
            next_reg += 1
        else:
            raise ValueError(f"{path}:{line_number}: unsupported command: {line}")

    return writes


EXPECTED = {
    (0, 52): 0x10,
    (1, 2): 0x01,
    (1, 9): 0x3C,
    (1, 10): 0x49,
    (1, 12): 0x08,
    (1, 13): 0x08,
    (1, 14): 0x08,
    (1, 15): 0x08,
    (1, 16): 0x00,
    (1, 17): 0x00,
    (1, 18): 0x05,
    (1, 19): 0x05,
    (8, 1): 0x04,
    (44, 1): 0x04,
    (44, 16): 0x40,
    (44, 17): 0x00,
    (44, 18): 0x00,
    (44, 19): 0x00,
    (62, 16): 0x40,
    (62, 17): 0x00,
    (62, 18): 0x00,
    (62, 19): 0x00,
}


def main() -> int:
    if len(sys.argv) != 2:
        print(f"usage: {Path(sys.argv[0]).name} FILE.cfg", file=sys.stderr)
        return 2

    path = Path(sys.argv[1])
    try:
        writes = parse_cfg(path)
    except (OSError, ValueError) as error:
        print(error, file=sys.stderr)
        return 2

    failures = []
    for (page, reg), expected in EXPECTED.items():
        actual = writes.get((page, reg))
        if actual != expected:
            actual_text = "not written" if actual is None else f"0x{actual:02x}"
            failures.append(
                f"page {page} register {reg}: expected 0x{expected:02x}, "
                f"got {actual_text}"
            )

    if failures:
        print(f"{path}: Rhino DSP export validation failed:", file=sys.stderr)
        for failure in failures:
            print(f"  {failure}", file=sys.stderr)
        return 1

    print(f"{path}: Rhino DSP export hardware contract verified")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
