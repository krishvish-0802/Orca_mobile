#!/usr/bin/env python3
"""Makes the showcase models Home prints behind its options: a vase, a toy car,
a gear, a rocket, a hex nut, a robot, a pulley and a faceted vase, as binary
STL files in millimetres (standing on z = 0), into core/data's assets.

Each model is built from closed solids (lofted rings, extrusions, lathes);
every solid is turned outward-facing by its signed volume, so the viewer's
lighting and its "inside, in shade" rule hold. Run from the repository root:

    python3 tools/showcase/generate_showcase_models.py
"""

import math
import os
import struct

import numpy as np

OUT = os.path.join("core", "data", "src", "main", "assets", "showcase", "v1")


# ---- building blocks: each returns an (n, 3, 3) array of triangles -------------

def loft(rings, cap_bottom=True, cap_top=True):
    """A solid through closed rings (each m points, the same m, going round the same way)."""
    rings = [np.asarray(r, dtype=float) for r in rings]
    m = len(rings[0])
    tris = []
    for a, b in zip(rings[:-1], rings[1:]):
        for i in range(m):
            j = (i + 1) % m
            tris.append((a[i], a[j], b[j]))
            tris.append((a[i], b[j], b[i]))
    if cap_bottom:
        c = rings[0].mean(axis=0)
        tris += [(c, rings[0][(i + 1) % m], rings[0][i]) for i in range(m)]
    if cap_top:
        c = rings[-1].mean(axis=0)
        tris += [(c, rings[-1][i], rings[-1][(i + 1) % m]) for i in range(m)]
    return outward(np.array(tris))


def ring_solid(outer, inner, z0, z1):
    """An extrusion between z0 and z1 of the area between two closed outlines (2D, same count, same way round)."""
    outer = np.asarray(outer, dtype=float)
    inner = np.asarray(inner, dtype=float)
    m = len(outer)

    def at(points, z):
        return np.column_stack([points, np.full(len(points), z)])

    ob, ot, ib, it = at(outer, z0), at(outer, z1), at(inner, z0), at(inner, z1)
    tris = []
    for i in range(m):
        j = (i + 1) % m
        tris += [(ob[i], ob[j], ot[j]), (ob[i], ot[j], ot[i])]        # outer wall
        tris += [(ib[j], ib[i], it[i]), (ib[j], it[i], it[j])]        # bore wall
        tris += [(ot[i], ot[j], it[j]), (ot[i], it[j], it[i])]        # top
        tris += [(ob[j], ob[i], ib[i]), (ob[j], ib[i], ib[j])]        # bottom
    return orient_whole(np.array(tris))


def lathe(profile, segments, phase=0.0):
    """A solid of revolution about z of a closed (r, z) profile (r > 0 throughout)."""
    profile = np.asarray(profile, dtype=float)
    k = len(profile)
    angles = phase + np.linspace(0.0, 2 * math.pi, segments, endpoint=False)
    pts = np.array([[[r * math.cos(a), r * math.sin(a), z] for a in angles] for r, z in profile])
    tris = []
    for p in range(k):
        q = (p + 1) % k
        for i in range(segments):
            j = (i + 1) % segments
            tris += [(pts[p][i], pts[p][j], pts[q][j]), (pts[p][i], pts[q][j], pts[q][i])]
    return orient_whole(np.array(tris))


def box(x0, y0, z0, x1, y1, z1):
    rect = lambda z: [(x0, y0, z), (x1, y0, z), (x1, y1, z), (x0, y1, z)]
    return loft([rect(z0), rect(z1)])


def frustum_box(bottom, top, z0, z1):
    """A box narrowing upward: bottom and top are (x0, y0, x1, y1)."""
    rect = lambda r, z: [(r[0], r[1], z), (r[2], r[1], z), (r[2], r[3], z), (r[0], r[3], z)]
    return loft([rect(bottom, z0), rect(top, z1)])


def cylinder(center, axis, radius, length, segments=40):
    """A cylinder centred on [center] along [axis] ('x', 'y' or 'z')."""
    cx, cy, cz = center
    rings = []
    for t in (-length / 2, length / 2):
        ring = []
        for i in range(segments):
            a = 2 * math.pi * i / segments
            u, v = radius * math.cos(a), radius * math.sin(a)
            ring.append({"x": (cx + t, cy + u, cz + v), "y": (cx + u, cy + t, cz + v), "z": (cx + u, cy + v, cz + t)}[axis])
        rings.append(ring)
    return loft(rings)


def sphere(center, radius, segments=32, stacks=16):
    cx, cy, cz = center
    rings = []
    for s in range(1, stacks):
        phi = math.pi * s / stacks
        r, z = radius * math.sin(phi), cz - radius * math.cos(phi)
        rings.append([(cx + r * math.cos(2 * math.pi * i / segments), cy + r * math.sin(2 * math.pi * i / segments), z) for i in range(segments)])
    return loft(rings)


# ---- orientation -----------------------------------------------------------------

def signed_volume(tris):
    return float(np.einsum("ij,ij->i", tris[:, 0], np.cross(tris[:, 1], tris[:, 2])).sum() / 6.0)


def orient_whole(tris):
    """A closed solid facing outward (its signed volume positive)."""
    return tris if signed_volume(tris) > 0 else tris[:, ::-1]


outward = orient_whole


def scene(*parts):
    return np.concatenate(parts)


def on_plate(tris):
    """Stood on z = 0, centred on the origin."""
    tris = tris.copy()
    lo, hi = tris.reshape(-1, 3).min(axis=0), tris.reshape(-1, 3).max(axis=0)
    tris[..., 0] -= (lo[0] + hi[0]) / 2
    tris[..., 1] -= (lo[1] + hi[1]) / 2
    tris[..., 2] -= lo[2]
    return tris


# ---- the models -------------------------------------------------------------------

def twisted_vase():
    height, rings, segments = 110.0, 90, 120
    out = []
    for k in range(rings + 1):
        z = height * k / rings
        t = z / height
        # A belly low down, a narrowing neck, a flared lip.
        radius = 24 + 14 * math.sin(math.pi * t) * (1 - t) + 10 * t ** 4
        twist = 1.2 * math.pi * t
        out.append([
            (radius * (1 + 0.1 * math.cos(9 * (a + twist))) * math.cos(a),
             radius * (1 + 0.1 * math.cos(9 * (a + twist))) * math.sin(a), z)
            for a in (2 * math.pi * i / segments for i in range(segments))
        ])
    return loft(out)


def faceted_vase():
    profile = [(0.01, 0), (30, 0), (38, 18), (40, 40), (30, 72), (18, 92), (20, 104), (24, 108), (0.01, 108)]
    return lathe(profile, 10, phase=math.pi / 10)


def toy_car():
    body = frustum_box((-56, -24, 56, 24), (-54, -23, 54, 23), 10, 30)
    hood = frustum_box((-56, -24, -20, 24), (-52, -22, -22, 22), 30, 33)
    cabin = frustum_box((-22, -22, 34, 22), (-10, -18, 26, 18), 30, 50)
    wheels = [cylinder((x, y, 13), "y", 13, 10, 36) for x in (-34, 34) for y in (-25, 25)]
    hubs = [cylinder((x, y, 13), "y", 6, 12, 24) for x in (-34, 34) for y in (-25, 25)]
    lights = [cylinder((-56.5, y, 22), "x", 4, 2, 20) for y in (-15, 15)]
    return scene(body, hood, cabin, *wheels, *hubs, *lights)


def gear(teeth=18, outer=46.0, root=40.0, bore=9.0, thickness=14.0):
    samples = teeth * 16
    outline = []
    for i in range(samples):
        a = 2 * math.pi * i / samples
        phase = (a * teeth / (2 * math.pi)) % 1.0
        # A tooth: rising flank, flat top, falling flank, flat root.
        if phase < 0.2:
            r = root + (outer - root) * (phase / 0.2)
        elif phase < 0.45:
            r = outer
        elif phase < 0.65:
            r = outer - (outer - root) * ((phase - 0.45) / 0.2)
        else:
            r = root
        outline.append((r * math.cos(a), r * math.sin(a)))
    hole = [(bore * math.cos(2 * math.pi * i / samples), bore * math.sin(2 * math.pi * i / samples)) for i in range(samples)]
    hub_out = [(18 * math.cos(2 * math.pi * i / 64), 18 * math.sin(2 * math.pi * i / 64)) for i in range(64)]
    hub_in = [(bore * math.cos(2 * math.pi * i / 64), bore * math.sin(2 * math.pi * i / 64)) for i in range(64)]
    return scene(ring_solid(outline, hole, 0, thickness), ring_solid(hub_out, hub_in, thickness - 0.5, thickness + 8))


def hex_nut(across=56.0, bore=17.0, height=26.0):
    samples = 120
    outline = []
    for i in range(samples):
        a = 2 * math.pi * i / samples
        # A hexagon in polar form, its flats `across` apart.
        sector = (a + math.pi / 6) % (math.pi / 3) - math.pi / 6
        r = (across / 2) / math.cos(sector)
        outline.append((r * math.cos(a), r * math.sin(a)))
    hole = [(bore * math.cos(2 * math.pi * i / samples), bore * math.sin(2 * math.pi * i / samples)) for i in range(samples)]
    # The bore's thread, suggested by fine rings.
    threads = [lathe([(bore + 0.01, z), (bore + 1.2, z + 0.9), (bore + 0.01, z + 1.8)], 60) for z in np.arange(1.0, height - 2.0, 3.0)]
    return scene(ring_solid(outline, hole, 0, height), *threads)


def rocket():
    body = lathe([(0.01, 18), (14, 18), (14, 78), (0.01, 78)], 48)
    nose = loft([[(r * math.cos(2 * math.pi * i / 48), r * math.sin(2 * math.pi * i / 48), z) for i in range(48)]
                 for z, r in [(78 + 34 * k / 12, 14 * math.cos(math.pi / 2 * k / 12) + 0.3) for k in range(13)]])
    nozzle = lathe([(0.01, 4), (8, 4), (11, 0), (12, 0.5), (9, 6), (6, 18), (0.01, 18)], 40)
    fins = []
    for k in range(3):
        a = 2 * math.pi * k / 3
        c, s = math.cos(a), math.sin(a)
        rect = lambda z, reach: [(x * c - y * s, x * s + y * c, z) for x, y in [(12, -1.5), (reach, -1.5), (reach, 1.5), (12, 1.5)]]
        fins.append(loft([rect(4, 34), rect(22, 26), rect(40, 14)]))
    window = cylinder((0, -13.5, 58), "y", 6, 3, 32)
    return scene(body, nose, nozzle, *fins, window)


def robot():
    legs = [box(x - 7, -8, 0, x + 7, 8, 26) for x in (-11, 11)]
    feet = [box(x - 9, -11, 0, x + 9, 11, 5) for x in (-11, 11)]
    torso = frustum_box((-22, -14, 22, 14), (-24, -15, 24, 15), 26, 62)
    arms = [box(x - 6, -6, 34, x + 6, 6, 60) for x in (-31, 31)]
    hands = [sphere((x, 0, 32), 7, 24, 12) for x in (-31, 31)]
    neck = cylinder((0, 0, 65), "z", 6, 8, 24)
    head = box(-17, -14, 68, 17, 14, 94)
    eyes = [cylinder((x, -14.5, 84), "y", 4, 2, 24) for x in (-7, 7)]
    antenna = cylinder((0, 0, 99), "z", 1.5, 12, 16)
    tip = sphere((0, 0, 106), 4, 20, 10)
    return scene(*legs, *feet, torso, *arms, *hands, neck, head, *eyes, antenna, tip)


def pulley():
    # Hub, web and a grooved rim, with a bore: one closed profile turned about z.
    profile = [(8, 0), (16, 0), (16, 6), (24, 8), (38, 8), (38, 0), (48, 0), (48, 7), (42, 14), (48, 21), (48, 28),
               (38, 28), (38, 20), (24, 20), (16, 22), (16, 30), (8, 30)]
    return lathe(profile, 96)


MODELS = [
    ("vase.stl", twisted_vase),
    ("car.stl", toy_car),
    ("gear.stl", gear),
    ("rocket.stl", rocket),
    ("nut.stl", hex_nut),
    ("robot.stl", robot),
    ("pulley.stl", pulley),
    ("faceted_vase.stl", faceted_vase),
]


def write_stl(path, tris):
    tris = tris.astype(np.float32)
    normals = np.cross(tris[:, 1] - tris[:, 0], tris[:, 2] - tris[:, 0])
    lengths = np.linalg.norm(normals, axis=1, keepdims=True)
    normals = np.where(lengths > 0, normals / np.maximum(lengths, 1e-12), 0).astype(np.float32)
    with open(path, "wb") as f:
        f.write(b"Orca Mobile showcase model".ljust(80, b" "))
        f.write(struct.pack("<I", len(tris)))
        record = np.zeros(len(tris), dtype=[("n", "<f4", 3), ("v", "<f4", (3, 3)), ("a", "<u2")])
        record["n"] = normals
        record["v"] = tris
        f.write(record.tobytes())


def main():
    os.makedirs(OUT, exist_ok=True)
    for name, make in MODELS:
        tris = on_plate(make())
        lo, hi = tris.reshape(-1, 3).min(axis=0), tris.reshape(-1, 3).max(axis=0)
        write_stl(os.path.join(OUT, name), tris)
        print(f"{name}: {len(tris)} triangles, {hi[0] - lo[0]:.0f} x {hi[1] - lo[1]:.0f} x {hi[2] - lo[2]:.0f} mm")


if __name__ == "__main__":
    main()
