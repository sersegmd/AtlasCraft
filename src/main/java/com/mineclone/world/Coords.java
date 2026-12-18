package com.mineclone.world;

/**
 * Stable coordinate conversion API between world, chunk and local-block
 * space (spec section 2). All conversions use floor division / floor
 * modulus so negative world coordinates map correctly:
 *
 *   x = -1  -> chunk -1, local 15
 *   x = -16 -> chunk -1, local 0
 *   x = -17 -> chunk -2, local 15
 *   x =  16 -> chunk  1, local 0
 *
 * Plain integer truncation is NOT sufficient for negatives; every
 * conversion in the engine goes through these helpers.
 */
public final class Coords {
    private Coords() {}

    /** Floor-division by the chunk size (works for negative values). */
    public static int floorDivChunk(int value) {
        return Math.floorDiv(value, Chunk.SIZE);
    }

    /** Floor-modulus by the chunk size: always in [0, Chunk.SIZE). */
    public static int floorModChunk(int value) {
        return Math.floorMod(value, Chunk.SIZE);
    }

    /** Chunk coordinate that contains the given world coordinate. */
    public static ChunkPos worldToChunk(int worldX, int worldZ) {
        return new ChunkPos(floorDivChunk(worldX), floorDivChunk(worldZ));
    }

    /** Local (in-chunk) coordinate of a world coordinate. */
    public static int localCoordinate(int worldCoordinate) {
        return floorModChunk(worldCoordinate);
    }

    /** Region coordinate (a region groups 32x32 chunks). */
    public static int floorDivRegion(int chunkCoord) {
        return Math.floorDiv(chunkCoord, RegionFile.REGION_SIZE);
    }

    /** Chunk position inside its region, always in [0, 32). */
    public static int localInRegion(int chunkCoord) {
        return Math.floorMod(chunkCoord, RegionFile.REGION_SIZE);
    }

    /** Horizontal chunk identity (spec section 2's suggested record). */
    public record ChunkPos(int x, int z) {
        public long key() {
            return World.key(x, z);
        }
    }

    /** Vertical section identity (16x16x16 cube). This engine uses
     *  full-height chunk columns instead of section storage, but the
     *  record documents the mapping for tools/tests. */
    public record SectionPos(int x, int y, int z) {
        public static SectionPos of(int worldX, int worldY, int worldZ) {
            return new SectionPos(Math.floorDiv(worldX, 16),
                    Math.floorDiv(worldY, 16), Math.floorDiv(worldZ, 16));
        }
    }
}
