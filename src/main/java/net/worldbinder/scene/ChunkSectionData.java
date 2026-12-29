package net.worldbinder.scene;

import java.util.LinkedHashMap;
import java.util.Map;

/** Null means unavailable, never an invented plains biome or full skylight array. */
public final class ChunkSectionData {
    /** Biomes per 4×4×4 cell (index y·16 + z·4 + x); available for every captured version. */
    public String[] biomes;
    /**
     * Per-block biomes captured on Minecraft 26.4+ (index y·256 + z·16 + x), stored compactly as a palette plus
     * one index per block: 4096 bytes for up to 256 biomes, otherwise 8192 bytes of big-endian shorts.
     * Older WorldBinder versions ignore these fields and keep using {@link #biomes}.
     */
    public String[] fineBiomePalette;
    public byte[] fineBiomes;
    public byte[] blockLight;
    public byte[] skyLight;

    public boolean hasBiomes() { return biomes != null && biomes.length == 64; }
    public boolean hasBlockLight() { return blockLight != null && blockLight.length == 2048; }
    public boolean hasSkyLight() { return skyLight != null && skyLight.length == 2048; }

    public boolean hasFineBiomes() {
        if (fineBiomePalette == null || fineBiomes == null || fineBiomePalette.length == 0) return false;
        return fineBiomes.length == (fineBiomePalette.length <= 256 ? 4096 : 8192);
    }

    /** Per-block biome; falls back to the containing 4×4×4 cell when no per-block data was captured. */
    public String biomeAt(int x, int y, int z) {
        if (hasFineBiomes()) {
            int index = fineIndex((y << 8) | (z << 4) | x);
            return index < fineBiomePalette.length ? fineBiomePalette[index] : null;
        }
        return hasBiomes() ? biomes[((y >> 2) << 4) | ((z >> 2) << 2) | (x >> 2)] : null;
    }

    /** Stores 4096 per-block biomes and derives the 4×4×4 cells from each cell's centre block. */
    public void setFineBiomes(String[] values) {
        if (values == null || values.length != 4096) throw new IllegalArgumentException();
        Map<String, Integer> palette = new LinkedHashMap<>();
        int[] indices = new int[4096];
        for (int i = 0; i < 4096; i++) indices[i] = palette.computeIfAbsent(values[i], k -> palette.size());
        fineBiomePalette = palette.keySet().toArray(String[]::new);
        boolean wide = fineBiomePalette.length > 256;
        fineBiomes = new byte[wide ? 8192 : 4096];
        for (int i = 0; i < 4096; i++) {
            if (wide) { fineBiomes[i * 2] = (byte) (indices[i] >> 8); fineBiomes[i * 2 + 1] = (byte) indices[i]; }
            else fineBiomes[i] = (byte) indices[i];
        }
        String[] cells = new String[64];
        for (int cy = 0; cy < 4; cy++) for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++)
            cells[(cy << 4) | (cz << 2) | cx] = values[((cy * 4 + 2) << 8) | ((cz * 4 + 2) << 4) | (cx * 4 + 2)];
        biomes = cells;
    }

    /** Palette number of the per-block biome at index y·256 + z·16 + x. */
    public int fineIndex(int i) {
        return fineBiomes.length == 8192 ? ((fineBiomes[i * 2] & 0xFF) << 8) | (fineBiomes[i * 2 + 1] & 0xFF) : fineBiomes[i] & 0xFF;
    }

    public ChunkSectionData copy() {
        var copy = new ChunkSectionData();
        copy.biomes = biomes == null ? null : biomes.clone();
        copy.fineBiomePalette = fineBiomePalette == null ? null : fineBiomePalette.clone();
        copy.fineBiomes = fineBiomes == null ? null : fineBiomes.clone();
        copy.blockLight = blockLight == null ? null : blockLight.clone();
        copy.skyLight = skyLight == null ? null : skyLight.clone();
        return copy;
    }
}
