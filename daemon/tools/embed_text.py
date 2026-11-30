#!/usr/bin/env python3
"""Embed a text file as a C++ raw string literal (single source of truth: scripts/templates/rc_local_block.sh).

Usage: embed_text.py <input_text_file> <out_inc>

The output is meant to be #included as an initializer:
    static const char kRcLocalBlock[] =
    #include "rc_local_block.inc"
    ;
and starts with a `// sha256: <hex>` comment (sha256 of the input bytes) that tests compare with the template.
"""
import hashlib
import os
import sys

DELIM = "OSRC"


def main():
    if len(sys.argv) != 3:
        print("Usage: embed_text.py <input_text_file> <out_inc>")
        return 1
    src, out = sys.argv[1], sys.argv[2]
    with open(src, "rb") as f:
        data = f.read()
    if b"\r" in data:
        print(f"embed_text.py: {src} contains CR; the template must use LF line endings", file=sys.stderr)
        return 1
    text = data.decode("utf-8")
    if f'){DELIM}"' in text:
        print(f"embed_text.py: {src} contains the raw-string terminator", file=sys.stderr)
        return 1
    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    with open(out, "w", encoding="utf-8", newline="\n") as o:
        o.write(f"// sha256: {hashlib.sha256(data).hexdigest()}\n")
        o.write(f'R"{DELIM}({text}){DELIM}"\n')
    return 0


if __name__ == "__main__":
    sys.exit(main())
