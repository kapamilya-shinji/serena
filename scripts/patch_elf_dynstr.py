#!/usr/bin/env python3
"""Replace one string with another of the SAME length inside an ELF file's .dynstr section only.

Used to give ONNX Runtime's Java API its own copy of the runtime (libonnxrtjava4.so), so it does not
clash with the runtime that sherpa-onnx ships under the name libonnxruntime.so (different symbol version).
Same-length edits change no offsets, sections or alignment (16 KB page devices stay supported).
"""
import struct, sys

def patch(path, old, new):
    assert len(old) == len(new), "strings must have the same length"
    data = bytearray(open(path, 'rb').read())
    assert data[:4] == b'\x7fELF', path + ' is not an ELF file'
    is64 = data[4] == 2
    le = '<' if data[5] == 1 else '>'
    if is64:
        e_shoff, = struct.unpack_from(le + 'Q', data, 0x28)
        e_shentsize, e_shnum, e_shstrndx = struct.unpack_from(le + 'HHH', data, 0x3A)
    else:
        e_shoff, = struct.unpack_from(le + 'I', data, 0x20)
        e_shentsize, e_shnum, e_shstrndx = struct.unpack_from(le + 'HHH', data, 0x2E)
    def sh(i):
        off = e_shoff + i * e_shentsize
        if is64:
            name, typ, flags, addr, offset, size = struct.unpack_from(le + 'IIQQQQ', data, off)
        else:
            name, typ, flags, addr, offset, size = struct.unpack_from(le + 'IIIIII', data, off)
        return name, typ, offset, size
    _, _, shstr_off, shstr_size = sh(e_shstrndx)
    def secname(n):
        end = data.index(0, shstr_off + n)
        return bytes(data[shstr_off + n:end]).decode()
    count = 0
    for i in range(e_shnum):
        name, typ, off, size = sh(i)
        if secname(name) != '.dynstr':
            continue
        o, n = (old.encode() + b'\0'), (new.encode() + b'\0')
        pos = off
        while True:
            j = data.find(o, pos, off + size)
            if j < 0:
                break
            # only whole strings (preceded by a NUL or the section start)
            if j == off or data[j - 1] == 0:
                data[j:j + len(o)] = n
                count += 1
            pos = j + 1
    if count == 0:
        sys.exit(f'{path}: "{old}" not found in .dynstr')
    open(path, 'wb').write(data)
    print(f'{path}: replaced {count} x "{old}" -> "{new}"')

if __name__ == '__main__':
    patch(sys.argv[1], sys.argv[2], sys.argv[3])
