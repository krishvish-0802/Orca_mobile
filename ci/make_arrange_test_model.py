#!/usr/bin/env python3
"""Writes the STL that `orca_slice_cli --arrange-check` arranges in CI.

One file, five separate pieces: two flat upright panels with no thickness (lines from above,
as in low-poly models) first, then three 12 mm cubes. Before the arranger was given outlines
with area, the panels were dropped from the packing and the cubes got each other's places.

Usage: ci/make_arrange_test_model.py OUT.stl
"""
import math
import sys


def panel(x0, y0, angle_deg, length, height):
    """A vertical panel of four triangles (two quads) along `angle_deg` from (x0, y0)."""
    dx, dy = math.cos(math.radians(angle_deg)), math.sin(math.radians(angle_deg))
    columns = [(x0 + dx * length * t, y0 + dy * length * t) for t in (0.0, 0.5, 1.0)]
    triangles = []
    for (ax, ay), (bx, by) in zip(columns, columns[1:]):
        a0, b0, a1, b1 = (ax, ay, 0.0), (bx, by, 0.0), (ax, ay, height), (bx, by, height)
        triangles += [(a0, b0, b1), (a0, b1, a1)]
    return triangles


def cube(x0, y0, size):
    """A closed cube with its corner at (x0, y0, 0)."""
    corner = lambda i: (x0 + size * (i & 1), y0 + size * ((i >> 1) & 1), size * ((i >> 2) & 1))
    faces = [(0, 2, 3, 1), (4, 5, 7, 6), (0, 1, 5, 4), (2, 6, 7, 3), (0, 4, 6, 2), (1, 3, 7, 5)]
    triangles = []
    for a, b, c, d in faces:
        triangles += [(corner(a), corner(b), corner(c)), (corner(a), corner(c), corner(d))]
    return triangles


def main(out):
    triangles = panel(0, 0, 0, 40, 25) + panel(60, 0, 45, 30, 20)
    for i in range(3):
        triangles += cube(100 + 20 * i, 0, 12)
    with open(out, "w") as stl:
        stl.write("solid arrange_check\n")
        for tri in triangles:
            stl.write("  facet normal 0 0 0\n    outer loop\n")
            for x, y, z in tri:
                stl.write(f"      vertex {x:.4f} {y:.4f} {z:.4f}\n")
            stl.write("    endloop\n  endfacet\n")
        stl.write("endsolid arrange_check\n")


if __name__ == "__main__":
    main(sys.argv[1])
