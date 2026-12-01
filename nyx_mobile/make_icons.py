"""Generate the monochrome PNG app icons for NYX Mobile V3.1 (no external dependency).

Abstract hologram: a luminous white core, orbit rings and a halo on black.
No face, no silhouette, no colour. Supersampled 3x per axis.
"""
import math, struct, zlib
from pathlib import Path

OUT = Path(r"D:/BEWOLF/app/nyx_mobile/static")


def shade(x, y, s):
    c = s / 2.0
    dx, dy = (x - c) / s, (y - c) / s
    d = math.hypot(dx, dy)
    v = 0.0
    # halo
    v += max(0.0, 1.0 - d / 0.46) * 0.10
    # noyau lumineux
    if d < 0.235:
        t = d / 0.235
        v += (1.0 - t) ** 2 * 0.92
    if d < 0.052:
        v = max(v, 0.97)
    # anneau exterieur
    v += ring(d, 0.383, 0.0075) * 0.88
    # anneau interieur
    v += ring(d, 0.300, 0.0048) * 0.5
    # orbites inclinees
    v += ellipse_ring(dx, dy, 0.317, 0.125, -18, 0.0050) * 0.58
    v += ellipse_ring(dx, dy, 0.234, 0.293, 22, 0.0038) * 0.36
    # points satellites
    for px, py, pr in ((0.266, -0.148, 0.0098), (-0.242, 0.121, 0.0078), (0.086, 0.266, 0.0068)):
        if math.hypot(dx - px, dy - py) < pr:
            v = max(v, 0.70)
    v = max(0.0, min(1.0, v))
    g = int(round(255 * v))
    return (g, g, g)


def ring(d, r, w):
    t = abs(d - r)
    return max(0.0, 1.0 - t / w) if t < w else 0.0


def ellipse_ring(dx, dy, a, b, deg, w):
    th = math.radians(deg)
    x = dx * math.cos(th) + dy * math.sin(th)
    y = -dx * math.sin(th) + dy * math.cos(th)
    k = math.hypot(x / a, y / b)
    t = abs(k - 1.0) * min(a, b)
    return max(0.0, 1.0 - t / w) if t < w else 0.0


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
