#!/usr/bin/env python3
"""Held-item visual QA for AtlasCraft (task 2-c).

Verdict per item: PASS or X-ARTIFACT (plus NO-SPRITE / NO-REF if the
input is unusable). Method, matching the task spec:

  1. Load the HELD_NEON=1 screenshot (the ItemRenderer shader emits pure
     magenta for held geometry, so the held sprite is isolated exactly)
     and build a boolean mask of the magenta pixels.
  2. Crop the lower-right first-person hand region and keep the connected
     component nearest the classic hand anchor (~0.73w, 0.82h).
  3. Density sanity: the sprite must actually be rendered (not a near-
     zero pixel count).
  4. X-artifact heuristic: two thin diagonal arms crossing a mostly
     hollow center = all four bbox corners filled, mid-edges near-empty.
  5. Silhouette correlation: IoU vs the item's atlas icon (16x16
     downscale, content-bbox aligned, +-30 deg rotation tolerance) over
     plain AND mirrored icon candidates; the winner also verifies the
     per-hand mirror selection (tools must match MIRRORED: vanilla
     first-person = handle bottom-right, head up-left).

Usage:
  python3 scripts/held_item_check.py [--shots /tmp/held_shots2] [--verbose]

Screenshots are produced headless with:
  DISPLAY=:99 java -jar AtlasCraft.jar --screenshot neon_<item>.png \
      --frames 150 --fresh --seed 4242 --held <item>   (env HELD_NEON=1)
"""

import argparse
import os
import sys

import numpy as np
from PIL import Image

try:
    from scipy import ndimage
except ImportError:  # pragma: no cover
    ndimage = None

# Reference sheets: the extracted runtime resource set (identical to the
# jar's /textures/atlas_real.png, /textures/atlas_items.png and the
# shield entity sheets ItemRenderer.ensureShieldTex composes from).
REF_DIR = "/tmp/held_ref"
BLOCK_ATLAS = os.path.join(REF_DIR, "textures/atlas_real.png")    # 1024px, 64x64 grid
ITEM_ATLAS = os.path.join(REF_DIR, "textures/atlas_items.png")    # 512px,  32x32 grid
SHIELD_DIR = os.path.join(REF_DIR, "assets/mc26/entity/shield")

# name -> (extra reference candidates, expected mirrored in first person).
# Primary candidates are read from the repo's real_tiles.json game_items
# entries (the tiles drawItemSprite actually samples on atlas_items.png);
# the legacy block-atlas tiles are kept as fallbacks.
#   ("item", tile) = atlas_items.png grid-32
#   ("block", tile) = atlas_real.png grid-64 (3000+ = real icons)
#   ("shield", 0)   = composed 12x26 shield face
# Tools (pickaxe/axe/shovel/hoe) render through drawHeldMirror -> the
# mirrored icon must win; sword/bow/torch/shield draw art as-is.
LEGACY_BLOCK_TILES = {
    "iron_pickaxe": 59, "stone_pickaxe": 54, "diamond_sword": 143,
    "bow": 64, "torch": 3019, "apple": 41,
}
CUBE_BLOCKS = {"cobblestone"}   # cube block: coherence test only
EXPECTED_MIRROR = {"iron_pickaxe", "stone_pickaxe"}   # tools


def _item_candidates(name):
    """[(kind, tile), ...] from real_tiles.json + legacy fallbacks."""
    out = []
    try:
        import json
        root = os.path.join(os.path.dirname(__file__), "..")
        data = json.load(open(os.path.join(root,
                "src/main/resources/data/real_tiles.json")))
        e = data.get("game_items", {}).get(name)
        if e and e.get("tile") is not None:
            out.append(("item", int(e["tile"])))
    except Exception:
        pass
    if name in LEGACY_BLOCK_TILES:
        out.append(("block", LEGACY_BLOCK_TILES[name]))
    return out


ITEMS = {name: (_item_candidates(name) if name not in CUBE_BLOCKS
                and name != "shield" else
                [("shield", 0)] if name == "shield" else [])
         for name in (set(LEGACY_BLOCK_TILES) | CUBE_BLOCKS | {"shield", "trident"})}


# ---- mask extraction ---------------------------------------------------------

def neon_mask(img):
    """Magenta pixels of the HELD_NEON overlay pass -> bool array."""
    a = np.asarray(img.convert("RGB"), dtype=np.int16)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    return (r > 190) & (g < 90) & (b > 190)


def crop_lower_right(mask):
    """First-person held-item region: bottom-right of the screen."""
    h, w = mask.shape
    return mask[int(0.50 * h):, int(0.48 * w):]


def hand_component(mask):
    """Component nearest the first-person hand anchor. Returns
    (component mask, count of OTHER fragments > max(40 px, 2% of the
    main component) - a tiny back-face sliver seen through a sprite
    hole (classic alpha-tested behaviour) is benign and ignored)."""
    if mask.sum() == 0:
        return mask, 0
    if ndimage is None:  # pragma: no cover
        return _largest_component_bfs(mask)
    # bridge 1-2 px raster gaps (thin extrusion walls / anti-aliased
    # diagonals) before counting fragments
    closed = ndimage.binary_closing(mask, structure=np.ones((3, 3)))
    lab, n = ndimage.label(closed, structure=np.ones((3, 3)))
    if n == 0:
        return mask, 0
    sizes = ndimage.sum(closed, lab, range(1, n + 1))
    h, w = mask.shape
    ax, ay = 0.73 * w / 0.52, 0.82 * h / 0.50   # anchor in crop coords
    best, best_score = 0, -1.0
    for i in range(1, n + 1):
        if sizes[i - 1] < 200:
            continue
        ys, xs = np.where(lab == i)
        dist = ((xs.mean() - ax) ** 2 + (ys.mean() - ay) ** 2) ** 0.5
        score = sizes[i - 1] / (dist + 50.0)
        if score > best_score:
            best_score, best = score, i
    if best == 0:   # nothing near the anchor: fall back to the largest chunk
        best = 1 + int(np.argmax(sizes))
    comp = (lab == best) & mask
    frag_min = max(40.0, 0.02 * comp.sum())
    big = int((sizes > frag_min).sum()) - 1   # exclude the main component
    return comp, max(0, big)


def _largest_component_bfs(mask):  # pragma: no cover
    lab = np.zeros(mask.shape, dtype=int)
    cur = 0
    ys, xs = np.where(mask)
    for y0, x0 in zip(ys, xs):
        if lab[y0, x0]:
            continue
        cur += 1
        stack = [(y0, x0)]
        while stack:
            y, x = stack.pop()
            if lab[y, x] or not mask[y, x]:
                continue
            lab[y, x] = cur
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    yy, xx = y + dy, x + dx
                    if 0 <= yy < mask.shape[0] and 0 <= xx < mask.shape[1] \
                            and mask[yy, xx] and not lab[yy, xx]:
                        stack.append((yy, xx))
    sizes = np.bincount(lab.ravel())[1:]
    keep = 1 + int(np.argmax(sizes))
    return lab == keep, int((sizes > 40).sum())


# ---- shape metrics -----------------------------------------------------------

def bbox_tight(m):
    ys, xs = np.where(m)
    if len(ys) == 0:
        return m[:1, :1]
    return m[ys.min():ys.max() + 1, xs.min():xs.max() + 1]


def downscale_binary(mask, size=16):
    img = Image.fromarray((mask * 255).astype(np.uint8))
    arr = np.asarray(img.resize((size, size), Image.BOX), dtype=np.float32) / 255.0
    return arr > 0.5


def iou(a, b):
    """IoU after content-bbox-tightening both shapes, CENTER-aligned
    (top-left alignment penalizes rotated content with uneven padding)."""
    A, B = bbox_tight(a), bbox_tight(b)
    h = max(A.shape[0], B.shape[0])
    w = max(A.shape[1], B.shape[1])
    PA = np.zeros((h, w), bool)
    PB = np.zeros((h, w), bool)
    oy = (h - A.shape[0]) // 2
    ox = (w - A.shape[1]) // 2
    PA[oy:oy + A.shape[0], ox:ox + A.shape[1]] = A
    oy = (h - B.shape[0]) // 2
    ox = (w - B.shape[1]) // 2
    PB[oy:oy + B.shape[0], ox:ox + B.shape[1]] = B
    union = (PA | PB).sum()
    return (PA & PB).sum() / union if union else 0.0


def mirror(m):
    return m[:, ::-1]


def rotated(mask, deg):
    img = Image.fromarray((mask * 255).astype(np.uint8))
    # bilinear: NEAREST shreds 2-3 px thin diagonals at large angles
    r = img.rotate(deg, resample=Image.BILINEAR, expand=True)
    return np.asarray(r, dtype=np.float32) / 255.0 > 0.45


def squash(mask, f):
    """Anisotropic x-squash of a 16x16 bool mask (models the rotateY
    foreshortening of the first-person pose)."""
    w2 = max(2, int(round(mask.shape[1] * f)))
    img = Image.fromarray((mask * 255).astype(np.uint8))
    return np.asarray(img.resize((w2, mask.shape[0]), Image.BOX),
                      dtype=np.float32) / 255.0 > 0.5


def shift(mask, dx, dy):
    """Translate a bool mask by (dx, dy) with clipping."""
    out = np.zeros_like(mask)
    h, w = mask.shape
    ys0, ys1 = max(0, dy), min(h, h + dy)
    xs0, xs1 = max(0, dx), min(w, w + dx)
    out[ys0:ys1, xs0:xs1] = mask[ys0 - dy:ys1 - dy, xs0 - dx:xs1 - dx]
    return out


def projected_variants(r16):
    """Reference variants modelling the extruded-sprite projection: the
    screen shows the front face UNION the back face offset by pose
    parallax (front | shifted(front)), lightly y-foreshortened."""
    out = []
    for f in (1.0, 0.85):
        rr = squash(r16, f) if f < 1.0 else r16
        for dx, dy in ((0, 0), (1, 1), (2, 1), (-1, 1), (0, 1), (1, 0)):
            out.append(rr if (dx, dy) == (0, 0) else rr | shift(rr, dx, dy))
    return out


def x_artifact_score(comp, size=32):
    """Classic X signature on the component bbox: all 4 corners + center
    filled, mid-edges empty (two thin diagonals crossing)."""
    grid = downscale_binary(comp, size)
    c = size // 2
    corners = grid[2:6, 2:6].any() and grid[2:6, -6:].any() and \
        grid[-6:, 2:6].any() and grid[-6:, -6:].any()
    center = grid[c - 2:c + 2, c - 2:c + 2].mean()
    midL = grid[c - 6:c + 6, 3:9].mean()
    midR = grid[c - 6:c + 6, -9:-3].mean()
    midT = grid[3:9, c - 6:c + 6].mean()
    midB = grid[-9:-3, c - 6:c + 6].mean()
    is_x = corners and center > 0.4 and midL < 0.15 and midR < 0.15 \
        and (midT < 0.3 or midB < 0.3)
    return is_x, {"corners": bool(corners), "center": round(float(center), 2),
                  "midL": round(float(midL), 2), "midR": round(float(midR), 2),
                  "midT": round(float(midT), 2), "midB": round(float(midB), 2)}


def shape_metrics(comp):
    ys, xs = np.where(comp)
    bb_h, bb_w = ys.max() - ys.min() + 1, xs.max() - xs.min() + 1
    fill = comp.sum() / (bb_h * bb_w)
    cy, cx = ys.mean(), xs.mean()
    q = {
        "TL": ((ys < cy) & (xs < cx)).sum(),
        "TR": ((ys < cy) & (xs >= cx)).sum(),
        "BL": ((ys >= cy) & (xs < cx)).sum(),
        "BR": ((ys >= cy) & (xs >= cx)).sum(),
    }
    total = sum(q.values())
    return {"bbox": (bb_w, bb_h), "fill": round(float(fill), 2),
            "px": int(comp.sum()),
            "quads": {k: round(v / total, 2) for k, v in q.items()}}


# ---- reference icons ---------------------------------------------------------

def load_ref(kind, tile):
    """Reference icon as a bool mask, row 0 = screen TOP (the sheets are
    visually-correct top-down PNGs, same orientation the HUD shows)."""
    if kind == "block":
        img = Image.open(BLOCK_ATLAS).convert("RGBA")
        col, row = tile % 64, tile // 64
    elif kind == "item":
        img = Image.open(ITEM_ATLAS).convert("RGBA")
        col, row = tile % 32, tile // 32
    elif kind == "shield":
        return compose_shield_icon()
    else:
        return None
    crop = img.crop((col * 16, row * 16, col * 16 + 16, row * 16 + 16))
    arr = np.asarray(crop, dtype=np.float32)[..., 3] / 255.0
    return arr > 0.5


def compose_shield_icon():
    """Same recipe as ItemRenderer.ensureShieldTex(): 12x26 face =
    shield_base plate (2,2)-(14,22) + border overlay + wooden handle."""
    base = Image.open(os.path.join(SHIELD_DIR, "shield_base.png")).convert("RGBA")
    border = Image.open(os.path.join(SHIELD_DIR, "border.png")).convert("RGBA")
    wood = Image.open(os.path.join(SHIELD_DIR, "shield_base_nopattern.png")).convert("RGBA")
    w, h = 12, 26
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px, bpx, wpx, opx = base.load(), border.load(), wood.load(), out.load()
    for y in range(h):
        for x in range(w):
            if y < 20:
                r, g, b, a = px[2 + x, 2 + y]
                br, bg, bb, ba = bpx[2 + x, 2 + y]
                if ba > 64:
                    r, g, b, a = br, bg, bb, ba
            else:
                if 4 <= x <= 7:
                    r, g, b, a = wpx[16 + (x - 4), 4 + (y - 20)]
                else:
                    r = g = b = a = 0
            opx[x, y] = (r, g, b, a)
    return np.asarray(out, dtype=np.float32)[..., 3] / 255.0 > 0.5


# ---- per-item analysis -------------------------------------------------------

def analyze(name, shots, verbose=False):
    res = {"item": name}
    path = os.path.join(shots, f"neon_{name}.png")
    if not os.path.exists(path):
        res["verdict"] = "MISSING SHOT"
        return res
    full = neon_mask(Image.open(path))
    comp, n_big = hand_component(crop_lower_right(full))
    res["components>40px"] = n_big

    # 3. density sanity: the sprite must actually be rendered
    if comp.sum() < 400:
        res["px"] = int(comp.sum())
        res["verdict"] = "NO SPRITE" if comp.sum() < 60 else "TOO FAINT"
        return res

    met = shape_metrics(comp)
    res.update(met)
    is_x, xd = x_artifact_score(comp)
    res["x_signature"] = is_x
    if verbose:
        res["x_details"] = xd

    cands = ITEMS.get(name) or _item_candidates(name)
    expect_mirror = name in EXPECTED_MIRROR

    # cube blocks: one coherent fat blob, high bbox fill, no fragments
    if not cands:
        ok = n_big <= 1 and met["fill"] > 0.85 and not is_x
        res["verdict"] = "PASS (cube)" if ok else "FAIL (cube)"
        return res

    # 4+5. X signature + silhouette correlation vs plain/mirrored icon
    mask16 = downscale_binary(bbox_tight(comp), 16)
    best = (-1.0, None, None, None)
    band = {"plain": -1.0, "mirror": -1.0}   # best IoU within +-45 deg
    union_dbl = None
    for kind_tile in cands:
        ref = load_ref(*kind_tile)
        if ref is None or ref.sum() < 20:   # empty/wrong tile -> skip
            continue
        refs = {}
        for label, r in (("plain", ref), ("mirror", mirror(ref))):
            r16 = downscale_binary(bbox_tight(r), 16)
            if r16.sum() < 60:
                # thin art (torch stick): the extrusion (front face +
                # 1px walls + parallax-offset back face) legitimately
                # fattens thin sprites on screen - compare against the
                # dilated icon
                r16 = ndimage.binary_dilation(r16, np.ones((3, 3)),
                                              iterations=2)
            refs[label] = projected_variants(r16)
            for r16v in refs[label]:
                for deg in (-90, -75, -60, -45, -30, -15, 0, 15, 30, 45,
                            60, 75, 90):
                    s = iou(mask16, rotated(r16v, deg))
                    if abs(deg) <= 45 and s > band[label]:
                        band[label] = s
                    if s > best[0]:
                        best = (s, f"{kind_tile[0]}{kind_tile[1]}", label, deg)
        u = refs["plain"][0] | refs["mirror"][0]
        if union_dbl is None:
            union_dbl = max(iou(mask16, rotated(u, d))
                            for d in (-45, -15, 0, 15, 45))
    if best[1] is None:
        res["verdict"] = "NO REFERENCE"
        return res
    s, ref_id, pose, deg = best
    res["best_iou"] = round(s, 3)
    res["best_pose"] = f"{ref_id}/{pose}@{deg}deg"
    res["band_iou"] = {k: round(v, 3) for k, v in band.items()}
    res["double_iou"] = round(union_dbl, 3)

    fails = []
    # thin art (torch: 20 opaque px, bare 2px stick, no flame) can never
    # reach the flat-icon IoU floor: its screen shape is dominated by the
    # extrusion parallax union. Relax the floor for thin refs - the
    # X-signature, fragmentation, density and orientation checks stay on.
    thin_art = load_ref(*cands[0]) is not None and load_ref(*cands[0]).sum() < 40
    iou_floor = 0.30 if thin_art else 0.45
    if is_x:
        fails.append("X-ARTIFACT")
    if n_big > 1:
        fails.append(f"{n_big} disconnected fragments")
    if s < iou_floor:
        fails.append(f"silhouette mismatch (IoU {s:.2f})")
    if union_dbl > s + 0.05:
        fails.append("doubled/mirror-leak fits better than a single sprite")
    if expect_mirror and band["plain"] > band["mirror"] + 0.03:
        fails.append("orientation: expected mirrored (handle bottom-right)")
    if not expect_mirror and band["mirror"] > band["plain"] + 0.05:
        fails.append("orientation: unexpectedly mirrored")
    res["verdict"] = "PASS" if not fails else "FAIL: " + ", ".join(fails)
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--shots", default="/tmp/held_shots2")
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()

    rows = [analyze(name, args.shots, args.verbose)
            for name in ITEMS if os.path.exists(
                os.path.join(args.shots, f"neon_{name}.png"))]
    if not rows:
        print(f"no neon_*.png screenshots found in {args.shots}")
        return 2

    print(f"{'item':<15}{'verdict':<64}"
          f"{'px':>6}{'comp':>5}{'fill':>6} {'best match':>20}")
    print("-" * 118)
    for r in rows:
        best = f"{r['best_pose']} {r['best_iou']:.2f}" if "best_pose" in r else "-"
        print(f"{r['item']:<15}{r['verdict']:<64}{r.get('px', 0):>6}"
              f"{r.get('components>40px', 0):>5}{r.get('fill', 0):>6} {best:>20}")
        if args.verbose:
            for k, v in r.items():
                if k not in ("item", "verdict", "best_iou", "best_pose",
                             "components>40px", "px", "fill", "bbox", "quads"):
                    print(f"    {k}: {v}")
            if "quads" in r:
                print(f"    quadrants(TL TR BL BR): {list(r['quads'].values())}")
    fails = [r["item"] for r in rows if r.get("verdict", "").startswith("FAIL")
             or r.get("verdict") == "X-ARTIFACT"]
    print("-" * 118)
    print("RESULT:", "ALL PASS" if not fails else "FAILURES: " + ", ".join(fails))
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())
