#!/usr/bin/env python3
"""Unpack the Construct 3 desktop asset bundle used by Isle of Reveries.

The Steam / PC build of the game ships its whole HTML5 export in
www/assets.dat (magic "c3ab"). The Android app parses this file on the device
(Kotlin: C3ab.kt) and this script is the reference implementation for desktop
development: it unpacks the bundle so the web export can be served and tested
in a normal browser.

Usage:
    python3 scripts/extract-assets.py "/path/to/Isle of Reveries/www/assets.dat" out_dir [--list]

This script contains no game data; it only reads the copy you own.
"""
import argparse
import os
import struct
import sys

HEADER_SIZE = 0x40
TAG_BLOB = 0x626C6F62  # b"blob" as big-endian u32


def read_bundle(path):
    with open(path, "rb") as fh:
        data = fh.read()
    if data[:4] != b"c3ab" or data[16:20] != b"fdir":
        raise SystemExit("Not a Construct 3 desktop asset bundle (expected c3ab/fdir header)")
    count = struct.unpack(">I", data[28:32])[0]
    pos = HEADER_SIZE
    entries = []
    cursor = 0
    blob_size = None
    blob_name = None
    for i in range(count):
        if pos + 5 > len(data):
            raise SystemExit("Truncated directory at entry %d" % i)
        _type = struct.unpack(">I", data[pos:pos + 4])[0]
        name_len = data[pos + 4]
        name = data[pos + 5:pos + 5 + name_len].decode("utf-8")
        pos += 5 + name_len
        tag = struct.unpack(">I", data[pos:pos + 4])[0]
        pos += 4
        if tag == TAG_BLOB:
            blob_size = struct.unpack(">Q", data[pos:pos + 8])[0]
            blob_name = name
            pos += 8
        else:
            _hash = struct.unpack(">I", data[pos:pos + 4])[0]
            end = struct.unpack(">Q", data[pos + 4:pos + 12])[0]
            # next two u64 are sizes of the following file
            pos += 28
            entries.append((name, cursor, end - cursor))
            cursor = end
    if blob_size is None:
        raise SystemExit("No blob record found in bundle")
    data_offset = pos
    if data_offset + blob_size != len(data):
        raise SystemExit("Bundle size mismatch: data offset %d + blob %d != file %d" % (data_offset, blob_size, len(data)))
    entries.append((blob_name, cursor, blob_size - cursor))
    return data, data_offset, entries


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("bundle", help="path to www/assets.dat")
    parser.add_argument("out_dir", nargs="?", default="www", help="output directory (default: www)")
    parser.add_argument("--list", action="store_true", help="only list the files in the bundle")
    args = parser.parse_args()

    data, data_offset, entries = read_bundle(args.bundle)
    if args.list:
        for name, offset, size in entries:
            print("%10d  %s" % (size, name))
        print("%d files, %.1f MB" % (len(entries), sum(e[2] for e in entries) / (1024 * 1024)))
        return

    out_root = os.path.abspath(args.out_dir)
    os.makedirs(out_root, exist_ok=True)
    done = 0
    for name, offset, size in entries:
        target = os.path.abspath(os.path.join(out_root, name))
        if not target.startswith(out_root + os.sep):
            raise SystemExit("Refusing to extract unsafe path: %r" % name)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "wb") as out:
            out.write(data[data_offset + offset:data_offset + offset + size])
        done += 1
    print("Extracted %d files (%.1f MB) to %s" % (done, sum(e[2] for e in entries) / (1024 * 1024), out_root))


if __name__ == "__main__":
    main()
