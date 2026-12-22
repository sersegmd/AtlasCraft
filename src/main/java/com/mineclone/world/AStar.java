package com.mineclone.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A* pathfinding over the voxel grid (file 03 section 3):
 *
 *   f(n) = g(n) + h(n)
 *
 * - g(n): cost from the start to node n (1 per step, 1.4 for diagonals)
 * - h(n): octile-distance heuristic (admissible, never overestimates)
 * - nodes are walkable cells: 2 blocks of headroom and a solid floor;
 *   edges cover walking, one-block step-ups, and drops of up to 3 blocks.
 *
 * The search is bounded by a node budget (mob AI re-plans periodically,
 * and a blocked path falls back to direct steering), so worst-case cost
 * is capped even in mazes.
 */
public final class AStar {
    private AStar() {}

    /** Packed long: x (26b) | z (26b) | y (12b) - same packing as World.posKey. */
    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
    private static int px(long k) { return (int) (k >> 38); }
    private static int pz(long k) { return (int) (k << 26 >> 38); }
    private static int py(long k) { return (int) (k << 52 >> 52); }

    /** One waypoint of the returned path (block coordinates). */
    public record Node(int x, int y, int z) {}

    /**
     * Finds a walkable path from start to goal. Returns the waypoint list
     * (block centers, feet level) or null when unreachable / budget spent.
     * The start cell is not included; the goal cell is.
     */
    public static List<Node> findPath(World w, int sx, int sy, int sz,
                                      int tx, int ty, int tz, int maxNodes) {
        if (!walkable(w, tx, ty, tz)) {
            // try the block above the goal (target standing on a step)
            if (walkable(w, tx, ty + 1, tz)) ty += 1;
            else return null;
        }
        if (!walkable(w, sx, sy, sz)) {
            if (walkable(w, sx, sy + 1, sz)) sy += 1;
            else return null;
        }

        long start = pack(sx, sy, sz);
        long goal = pack(tx, ty, tz);
        if (start == goal) return new ArrayList<>();

        PriorityQueue<OpenEntry> open = new PriorityQueue<>();
        Map<Long, Double> gScore = new HashMap<>();
        Map<Long, Long> cameFrom = new HashMap<>();
        gScore.put(start, 0.0);
        open.add(new OpenEntry(start, heuristic(sx, sy, sz, tx, ty, tz)));

        int expanded = 0;
        while (!open.isEmpty() && expanded < maxNodes) {
            OpenEntry cur = open.poll();
            long node = cur.node;
            double g = gScore.getOrDefault(node, Double.POSITIVE_INFINITY);
            if (cur.f > g + heuristic(px(node), py(node), pz(node), tx, ty, tz) + 1e-9) {
                continue; // stale queue entry
            }
            if (node == goal) return reconstruct(cameFrom, node);
            expanded++;

            int cx = px(node), cy = py(node), cz = pz(node);
            for (long nb : neighbors(w, cx, cy, cz)) {
                int nx = px(nb), ny = py(nb), nz = pz(nb);
                double step = (nx != cx && nz != cz) ? 1.4 : 1.0;
                double ng = g + step;
                if (ng < gScore.getOrDefault(nb, Double.POSITIVE_INFINITY)) {
                    gScore.put(nb, ng);
                    cameFrom.put(nb, node);
                    open.add(new OpenEntry(nb, ng + heuristic(nx, ny, nz, tx, ty, tz)));
                }
            }
        }
        return null; // unreachable or budget exhausted
    }

    /** Open-set entry: node key + f score (kept exact; keys are 64-bit). */
    private static final class OpenEntry implements Comparable<OpenEntry> {
        final long node;
        final double f;
        OpenEntry(long node, double f) { this.node = node; this.f = f; }
        @Override
        public int compareTo(OpenEntry o) {
            return Double.compare(f, o.f);
        }
    }

    private static List<Node> reconstruct(Map<Long, Long> cameFrom, long goal) {
        List<Node> path = new ArrayList<>();
        long cur = goal;
        while (cameFrom.containsKey(cur)) {
            path.add(new Node(px(cur), py(cur), pz(cur)));
            cur = cameFrom.get(cur);
        }
        Collections.reverse(path);
        return path;
    }

    /** Octile heuristic on the horizontal plane, +1 per vertical step.
     *  B1: the old "dx+dz-0.59" formula OVERESTIMATED diagonal cost
     *  (dx=dz=10 gave 19.41 vs the true 14.0), which bent paths toward
     *  straight lines. The proper octile formula is admissible. */
    private static double heuristic(int x, int y, int z, int tx, int ty, int tz) {
        int dx = Math.abs(x - tx), dz = Math.abs(z - tz);
        int dy = Math.abs(y - ty);
        double h = Math.max(dx, dz) + 0.41 * Math.min(dx, dz);
        return h + dy;
    }

    /** Walkable cell: floor solid below, two air (non-solid) cells above.
     *  B2: fluids (water/lava) are NOT walkable - the old check treated an
     *  ocean surface as ground and planned routes straight across the sea. */
    private static boolean walkable(World w, int x, int y, int z) {
        if (!w.isSolid(x, y - 1, z)) return false;
        if (w.isSolid(x, y, z)) return false;
        if (Block.isFluid(w.getBlock(x, y, z))) return false;
        if (Block.isFluid(w.getBlock(x, y + 1, z))) return false;
        return !w.isSolid(x, y + 1, z);
    }

    /** Neighbor cells reachable from (x, y, z): walk, step-up 1, drop <= 3. */
    private static List<Long> neighbors(World w, int x, int y, int z) {
        List<Long> out = new ArrayList<>(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int nx = x + dx, nz = z + dz;
                // straight walk (same level)
                if (walkable(w, nx, y, nz)
                        && (dx == 0 || dz == 0 || (walkable(w, x + dx, y, z)
                                                && walkable(w, x, y, z + dz)))) {
                    out.add(pack(nx, y, nz));
                    continue;
                }
                // step up one block
                if (walkable(w, nx, y + 1, nz) && !w.isSolid(x, y + 1, z)
                        && !w.isSolid(nx, y + 2, nz)) {
                    out.add(pack(nx, y + 1, nz));
                    continue;
                }
                // drop up to 3
                for (int dy = 1; dy <= 3; dy++) {
                    if (walkable(w, nx, y - dy, nz)) {
                        out.add(pack(nx, y - dy, nz));
                        break;
                    }
                    if (w.isSolid(nx, y - dy, nz)) break;
                }
            }
        }
        return out;
    }
}
