#!/usr/bin/env python3
"""Pixel-verify that the baked overrides.png tiles match the real vanilla
26.1 textures in the correct orientation (top row == top row).

Checks:
  1. GRASS TOP (tile 0)  vs blocks/grass_block_top.png (tinted plains)  - row0 vs row0
  2. GRASS SIDE (tile 1) vs blocks/grass_block_side.png                 - fringe at TOP
  3. DIRT (tile 2)       vs blocks/dirt.png
  4. STONE (tile 3)      vs blocks/stone.png
  5. OAK LOG side/top, cobblestone, sand, glass vs vanilla
Also scans EVERY baked tile that has a matching vanilla file and reports
any tile whose vertical correlation is stronger flipped than upright.
"""
from PIL import Image
import json, sys

REPO = '/home/z/my-project/mineclone/src/main/resources/textures/overrides.png'
VAN = '/home/z/my-project/mc-assets-old/26.1/blocks/%s.png'

im = Image.open(REPO).convert('RGBA')
assert im.size == (1024, 1024), im.size
px = im.load()

def tile(cx, cy):
    return [[px[cx*16+x, cy*16+y] for x in range(16)] for y in range(16)]

def rowavg(rows):
    out = []
    for r in rows:
        n = sum(1 for c in r if c[3] > 10)
        out.append(tuple(sum(c[i] for c in r)/max(n,1) for i in range(3)) if n else None)
    return out

def load_van(name, tint=None):
    v = Image.open(VAN % name).convert('RGBA')
    v = v.resize((16, 16), Image.NEAREST) if v.size != (16, 16) else v
    p = v.load()
    out = [[p[x, y] for x in range(16)] for y in range(16)]
    if tint:
        out = [[(c[0]*tint[0]//255, c[1]*tint[1]//255, c[2]*tint[2]//255, c[3]) for c in r] for r in out]
    return out

def diff(a, b):
    s = 0; n = 0
    for y in range(16):
        for x in range(16):
            if a[y][x][3] > 10 and b[y][x][3] > 10:
                s += sum((a[y][x][i]-b[y][x][i])**2 for i in range(3)); n += 1
    return (s/max(n,1))**0.5

# grass top: vanilla is grey; tinted with plains grass colormap color
COLORMAP = '/home/z/my-project/mc-assets-old/26.1/colormap/grass.png'
cm = Image.open(COLORMAP).convert('RGB')
# vanilla plains climate (T=0.8, downfall=0.4) -> biome colormap lookup
cpx = cm.load()
grass_tint = cpx[255, 255]  # right/bottom corner? vanilla uses (temp,downfall)->x,y with special mapping
# standard mapping: x = (1-temp)*255, y = (1-downfall*temp)*255
t, d = 0.8, 0.4
gx = int((1-t)*255); gy = int((1-d*t)*255)
grass_tint = cpx[gx, gy]
print("plains grass tint:", grass_tint)

fail = 0
# --- named tile checks -------------------------------------------------
# (tile col, row, vanilla file, tint, label)
CHECKS = [
    (0, 0, 'grass_block_top', grass_tint, 'grass TOP'),
    (0, 1, 'grass_block_side', None, 'grass SIDE'),
    (0, 2, 'dirt', None, 'dirt'),
    (0, 3, 'stone', None, 'stone'),
]
named = {}
try:
    # also verify a handful of later tiles if the map file exists
    import re
    ta = open('/home/z/my-project/mineclone/src/main/java/com/mineclone/render/TextureAtlas.java').read()
    for m in re.finditer(r'T_([A-Z_0-9]+)\s*=\s*(\d+)', ta):
        named[m.group(1)] = int(m.group(2))
except Exception as e:
    print("atlas constants read failed:", e)

def check_tile(cx, cy, van_file, tint, label):
    t_ = tile(cx, cy)
    try:
        v = load_van(van_file, tint)
    except FileNotFoundError:
        print(f"  [SKIP] {label}: vanilla file missing")
        return
    upright = diff(t_, v)
    flipped = diff(t_, v[::-1])
    verdict = "OK" if upright <= flipped else "FLIPPED"
    if verdict == "FLIPPED": fail += 1
    print(f"  [{verdict}] {label:28s} upright_rmse={upright:6.1f} flipped_rmse={flipped:6.1f}")

print("== named orientation checks ==")
for cx, cy, vf, tint, label in CHECKS:
    check_tile(cx, cy, vf, tint, label)

# grass side fringe check: top rows must be greener than bottom rows on SIDE tile
g = tile(0, 1)
top_g = sum(1 for x in range(16) if g[0][x][1] > g[0][x][0])
bot_g = sum(1 for x in range(16) if g[15][x][1] > g[15][x][0])
print(f"  grass side row0 green>red pixels: {top_g}/16, row15: {bot_g}/16 -> fringe at top: {'OK' if top_g >= bot_g else 'FAIL'}")
if top_g < bot_g: fail += 1

# --- full sweep: every tile vs same-named vanilla file ------------------
print("== full sweep of named tiles vs vanilla ==")
import os
swept = flipped_count = 0
for name, idx in sorted(named.items()):
    if idx < 0 or idx > 303: continue
    vf = name.lower()
    cand = [vf, vf.replace('TOP','_top'), vf.replace('SIDE','_side'), vf.replace('_TOP','_top'), vf.replace('_SIDE','_side')]
    path = None
    for c in cand:
        if os.path.exists(VAN % c): path = c; break
    if not path: continue
    cx, cy = idx % 64, idx // 64
    t_ = tile(cx, cy)
    alpha = sum(1 for y in range(16) for x in range(16) if t_[y][x][3] > 10)
    if alpha < 200: continue   # procedural/transparent tiles skip
    try: v = load_van(path)
    except Exception: continue
    upright = diff(t_, v); flipped = diff(t_, v[::-1])
    swept += 1
    if upright > flipped * 1.15 and upright - flipped > 8:
        flipped_count += 1
        print(f"  [FLIPPED?] T_{name} tile {idx} vs {path}: upright={upright:.1f} flipped={flipped:.1f}")
print(f"  swept {swept} tiles, suspicious: {flipped_count}")
if flipped_count: fail += flipped_count

print("GRASS/ORIENTATION VERIFY:", "PASS" if fail == 0 else f"FAIL ({fail})")
sys.exit(1 if fail else 0)
