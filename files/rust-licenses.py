#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-only
"""Collect the licence texts of the crates linked into Rust programs.

The licences of nearly all crates ask for their copyright notice to accompany
the binary. This writes one text file with the notices of every crate that
ends up in the given workspace's programs: what cargo resolves as a normal
dependency for the target, without build scripts, macros and tests.

It stops with an error on a crate without any licence text, so that a new
dependency cannot go missing unnoticed.

Everything after "--" is passed to "cargo tree" to choose the packages and
features, and has to match what is built.
"""
import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

NOTICE = re.compile(r"^(licen[cs]e|copying|notice|copyright|unlicense)", re.I)
RULE = "=" * 78


def cargo(manifest, *args):
    command = ["cargo", args[0], "--locked", "--manifest-path", manifest, *args[1:]]
    return subprocess.run(command, check=True, text=True, stdout=subprocess.PIPE).stdout


def linked(manifest, target, selection):
    """The (name, version) of every crate that is linked."""
    out = cargo(manifest, "tree", "--target", target, "--edges", "normal,no-proc-macro",
                "--prefix", "none", "--no-dedupe", "--format", "{p}", *selection)
    # "name v1.2.3 (/path)"
    return {(w[0], w[1].removeprefix("v")) for w in map(str.split, out.splitlines()) if w}


def read(path):
    text = path.read_text(encoding="utf-8", errors="replace").replace("\r\n", "\n")
    return text.strip("\n\f ")


def texts(package, common):
    root = Path(package["manifest_path"]).parent
    # Some keep them in a directory: LICENSES/MIT.txt
    files = [f for entry in sorted(root.iterdir()) if NOTICE.match(entry.name)
             for f in (sorted(entry.rglob("*")) if entry.is_dir() else [entry])
             if f.is_file() and f.suffix not in (".rs", ".toml")]
    if package.get("license_file"):
        named = (root / package["license_file"]).resolve()
        if named not in [f.resolve() for f in files]:
            files.append(named)
    if files:
        return [read(f) for f in files]
    # Nothing in the crate but the name of the licence: its standard text.
    ids = [i for i in re.split(r"\s+(?:OR|AND)\s+|/|[()]", package["license"] or "") if i]
    if not ids or not all((common / i).is_file() for i in ids):
        sys.exit(f"rust-licenses: no licence text for {package['name']} "
                 f"{package['version']} ({package['license']})")
    return [read(common / i) for i in ids]


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--manifest-path", required=True)
    parser.add_argument("--target", default="armv7-unknown-linux-gnueabihf")
    parser.add_argument("--common-licenses", type=Path, required=True,
                        help="directory with the standard texts, named by SPDX identifier")
    parser.add_argument("--extra", action="append", default=[], metavar="NAME=FILE",
                        help="something else that is compiled in, such as a font; "
                             "FILE can be spdx:ID for a standard text")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("selection", nargs="*")
    args = parser.parse_args()

    metadata = json.loads(cargo(args.manifest_path, "metadata", "--format-version", "1",
                                "--filter-platform", args.target))
    # Without a source it is one of the workspace's own, under its licence.
    packages = {(p["name"], p["version"]): p for p in metadata["packages"]}
    wanted = linked(args.manifest_path, args.target, args.selection)
    if missing := wanted - packages.keys():
        sys.exit(f"rust-licenses: not in cargo metadata: {sorted(missing)}")
    crates = [packages[key] for key in sorted(wanted) if packages[key]["source"]]

    # Many crates share the very same text; print each only once.
    entries = {}
    for p in crates:
        title = f"{p['name']} {p['version']}\n    {p['license'] or 'see below'}"
        if p["authors"]:
            title += f"\n    by {', '.join(re.sub(r' *<[^>]*>', '', a) for a in p['authors'])}"
        title += f"\n    source: https://crates.io/crates/{p['name']}/{p['version']}"
        for text in texts(p, args.common_licenses):
            entries.setdefault(text, []).append(title)
    std = "The Rust standard library\n    MIT OR Apache-2.0\n    by The Rust Project Developers" \
          "\n    source: https://github.com/rust-lang/rust"
    for name in ("MIT", "Apache-2.0"):
        entries.setdefault(read(args.common_licenses / name), []).append(std)
    for extra in args.extra:
        name, _, file = extra.partition("=")
        spdx = file.removeprefix("spdx:")
        path = args.common_licenses / spdx if spdx != file else Path(file)
        entries.setdefault(read(path), []).append(name)

    with args.output.open("w", encoding="utf-8") as out:
        out.write("Third-party software in these programs, and its licences.\n"
                  "Components are listed above the licence text that applies to them;\n"
                  "one with a choice of licences is listed with each of them.\n")
        for text, titles in sorted(entries.items(), key=lambda e: e[1][0].lower()):
            out.write(f"\n{RULE}\n" + "\n".join(titles) + f"\n{RULE}\n\n{text}\n")
    print(f"rust-licenses: {len(crates)} crates, {len(entries)} texts, "
          f"{args.output.stat().st_size} bytes")


if __name__ == "__main__":
    main()
