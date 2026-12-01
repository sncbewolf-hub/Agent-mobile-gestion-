"""Generate the monochrome PNG app icons for NYX Mobile V3 (no external dependency).

Black background, thin white ring, and a greyscale female silhouette, supersampled
three times per axis so the edges stay clean at 192 and 512 px. No colour is used.
"""
import math, struct, zlib
from pathlib import Path

OUT = Path(r"D:/BEWOLF/app/nyx_mobile/static")
BG = (0, 0, 0)
RING = (242, 242, 242)
DISC = (10, 10, 10)
HAIR = (30, 30, 30)
FACE = (206, 206, 206)
FACE2 = (120, 120, 120)
CLOTH = (24, 24, 24)
EYE = (26, 26, 26)
LIP = (94, 94, 94)


def shade(x, y, s):
    c = s / 2.0
    d = math.hypot(x - c, y - c)
    if d > s * 0.392:
        return BG
    if d > s * 0.352:
        return RING
    if d > s * 0.344:
        return BG
    px = DISC
    if ((x - c) / (s * 0.40)) ** 2 + ((y - s * 0.86) / (s * 0.30)) ** 2 <= 1:
        px = CLOTH
    if ((x - c) / (s * 0.215)) ** 2 + ((y - s * 0.44) / (s * 0.285)) ** 2 <= 1:
        px = HAIR
    if s * 0.13 < abs(x - c) < s * 0.20 and s * 0.42 < y < s * 0.80:
        px = HAIR
    fx, fy = (x - c) / (s * 0.152), (y - s * 0.45) / (s * 0.205)
    if fx * fx + fy * fy <= 1:
        t = max(0.0, min(1.0, (fx * 0.5 + 0.5) * 0.75 + (fy * 0.5 + 0.5) * 0.25))
        px = tuple(int(FACE[i] + (FACE2[i] - FACE[i]) * t) for i in range(3))
        for ex in (-0.048, 0.048):
            if ((x - c - s * ex) / (s * 0.020)) ** 2 + ((y - s * 0.432) / (s * 0.014)) ** 2 <= 1:
                px = EYE
        if ((x - c) / (s * 0.040)) ** 2 + ((y - s * 0.525) / (s * 0.013)) ** 2 <= 1:
            px = LIP
    return px


def png(path, size, ss=3):
    rows = bytearray()
    for y in range(size):
        rows.append(0)
        for x in range(size):
            acc = [0, 0, 0]
            for sy in range(ss):
                for sx in range(ss):
                    p = shade(x + (sx + 0.5) / ss, y + (sy + 0.5) / ss, size)
                    acc[0] += p[0]; acc[1] += p[1]; acc[2] += p[2]
            n = ss * ss
            rows += bytes((acc[0] // n, acc[1] // n, acc[2] // n))

    def chunk(t, data):
        return struct.pack(">I", len(data)) + t + data + struct.pack(">I", zlib.crc32(t + data) & 0xFFFFFFFF)

    raw = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)) \
        + chunk(b"IDAT", zlib.compress(bytes(rows), 9)) + chunk(b"IEND", b"")
    path.write_bytes(raw)
    print(path.name, len(raw), "octets")


if __name__ == "__main__":
    png(OUT / "icon-192.png", 192)
    png(OUT / "icon-512.png", 512)
