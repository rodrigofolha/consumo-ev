"""Enche o cache do mapa com imagens falsas da região dos dados de exemplo.

As regras do OpenStreetMap pedem que testes automáticos não usem o servidor deles.
"""
import math, os, struct, sys, zlib

def png(rgb):
    linha = lambda y: b"\0" + b"".join(bytes(c - 40 if x in (0, 255) or y in (0, 255) else c for c in rgb) for x in range(256))
    parte = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    return (b"\x89PNG\r\n\x1a\n" + parte(b"IHDR", struct.pack(">IIBBBBB", 256, 256, 8, 2, 0, 0, 0))
            + parte(b"IDAT", zlib.compress(b"".join(linha(y) for y in range(256)))) + parte(b"IEND", b""))

def ladrilho(lat, lon, z):
    n, r = 2 ** z, math.radians(lat)
    return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(r)) / math.pi) / 2 * n)

destino = sys.argv[1]
os.makedirs(destino, exist_ok=True)
imagens = [png((242, 239, 233)), png((222, 232, 214))]
for z in range(11, 15):
    x0, y0 = ladrilho(-7.90, -35.10, z)
    x1, y1 = ladrilho(-8.25, -34.80, z)
    for x in range(x0, x1 + 1):
        for y in range(y0, y1 + 1):
            open(f"{destino}/{z}-{x}-{y}.png", "wb").write(imagens[(x + y) % 2])
            open(f"{destino}/{z}-{x}-{y}.txt", "w").write("9999999999999\n")
print(len(os.listdir(destino)) // 2, "imagens falsas")
