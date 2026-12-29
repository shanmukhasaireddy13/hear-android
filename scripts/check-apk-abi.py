"""Verify a single-ABI APK contains the actual native solver for that ABI."""

import struct
import sys
import zipfile


def verify(path, abi):
    elf_class, machine = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183)}[abi]
    with zipfile.ZipFile(path) as apk:
        libraries = [name for name in apk.namelist()
                     if name.startswith("lib/") and name.endswith(".so")]
        solver = f"lib/{abi}/libqjs.so"
        if solver not in libraries:
            raise ValueError(f"Missing native solver: {solver}")
        for name in libraries:
            if not name.startswith(f"lib/{abi}/"):
                raise ValueError(f"Unexpected ABI: {name}")
            with apk.open(name) as library:
                header = library.read(20)
            if (len(header) < 20 or header[:4] != b"\x7fELF"
                    or header[4:6] != bytes((elf_class, 1))
                    or struct.unpack_from("<H", header, 18)[0] != machine):
                raise ValueError(f"Incorrect native ELF architecture: {name}")
    print(f"Verified {abi}: {len(libraries)} native libraries, including libqjs.so")


if __name__ == "__main__":
    verify(*sys.argv[1:])
