package net.worldbinder.export.common;

import net.minecraft.world.level.block.state.BlockState;
import net.worldbinder.util.BlockStateStrings;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Sky and block light for Minecraft 1.13 exports. The 1.13 client loads full chunks with their stored light and does
 * not relight them reliably, so chunks whose blocks were replaced or filtered would stay dark. For such a chunk the
 * light is computed here from the exported blocks of the chunk and its eight neighbours (light travels at most 15
 * blocks, so one neighbour chunk in every direction is enough): sky light falls straight down until something dampens
 * it, then both kinds spread to the six neighbours, losing at least one level per block.
 */
final class LegacyLightCalculator {
    static final int HEIGHT = 256;
    private static final int SPAN = 48;
    private static final int CELLS = SPAN * HEIGHT * SPAN;

    /** Exported state per absolute position, or null for air / nothing exported. */
    interface Blocks {
        String state(int x, int y, int z);
    }

    private final Map<String, Integer> properties = new HashMap<>();
    private final Function<String, BlockState> parser;
    private final byte[] dampening = new byte[CELLS];
    private final byte[] emission = new byte[CELLS];
    private final byte[] sky = new byte[CELLS];
    private final byte[] block = new byte[CELLS];
    /** Ring buffer; a cell is queued at most once at a time, so CELLS + 1 slots never overflow. */
    private final int[] queue = new int[CELLS + 1];
    private final boolean[] queued = new boolean[CELLS];

    LegacyLightCalculator() {
        this(BlockStateStrings::parse);
    }

    LegacyLightCalculator(Function<String, BlockState> parser) {
        this.parser = parser;
    }

    /** Light of one chunk column: {@code [section 0..15][2048]} nibble arrays for sky and block light. */
    record Result(byte[][] sky, byte[][] block) {}

    Result compute(int chunkX, int chunkZ, Blocks blocks) {
        int baseX = chunkX * 16 - 16, baseZ = chunkZ * 16 - 16;
        for (int x = 0; x < SPAN; x++) for (int z = 0; z < SPAN; z++) for (int y = 0; y < HEIGHT; y++) {
            int cell = cell(x, y, z);
            int packed = packed(blocks.state(baseX + x, y, baseZ + z));
            dampening[cell] = (byte) (packed >> 4);
            emission[cell] = (byte) (packed & 15);
        }
        // Sky light: straight down from the top until dampened.
        java.util.Arrays.fill(sky, (byte) 0);
        for (int x = 0; x < SPAN; x++) for (int z = 0; z < SPAN; z++) {
            int level = 15;
            for (int y = HEIGHT - 1; y >= 0 && level > 0; y--) {
                level = Math.max(0, level - dampening[cell(x, y, z)]);
                sky[cell(x, y, z)] = (byte) level;
            }
        }
        spread(sky);
        java.util.Arrays.fill(block, (byte) 0);
        for (int cell = 0; cell < CELLS; cell++) block[cell] = emission[cell];
        spread(block);

        byte[][] skyOut = new byte[16][2048], blockOut = new byte[16][2048];
        for (int y = 0; y < HEIGHT; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int cell = cell(x + 16, y, z + 16);
            int index = (y & 15) * 256 + z * 16 + x;
            nibble(skyOut[y >> 4], index, sky[cell]);
            nibble(blockOut[y >> 4], index, block[cell]);
        }
        return new Result(skyOut, blockOut);
    }

    /** Breadth-first spreading; each step costs the target's dampening, at least one level. */
    private void spread(byte[] light) {
        int head = 0, tail = 0;
        java.util.Arrays.fill(queued, false);
        for (int cell = 0; cell < CELLS; cell++) if (light[cell] > 1) { queue[tail++] = cell; queued[cell] = true; }
        while (head != tail) {
            int cell = queue[head++];
            if (head == queue.length) head = 0;
            queued[cell] = false;
            int level = light[cell];
            if (level <= 1) continue;
            int x = cell / (HEIGHT * SPAN), rest = cell % (HEIGHT * SPAN), y = rest / SPAN, z = rest % SPAN;
            tail = visit(light, x + 1, y, z, level, tail);
            tail = visit(light, x - 1, y, z, level, tail);
            tail = visit(light, x, y + 1, z, level, tail);
            tail = visit(light, x, y - 1, z, level, tail);
            tail = visit(light, x, y, z + 1, level, tail);
            tail = visit(light, x, y, z - 1, level, tail);
        }
    }

    private int visit(byte[] light, int x, int y, int z, int level, int tail) {
        if (x < 0 || x >= SPAN || y < 0 || y >= HEIGHT || z < 0 || z >= SPAN) return tail;
        int cell = cell(x, y, z);
        int next = level - Math.max(1, dampening[cell]);
        if (next <= light[cell]) return tail;
        light[cell] = (byte) next;
        if (queued[cell]) return tail;
        queued[cell] = true;
        queue[tail++] = cell;
        return tail == queue.length ? 0 : tail;
    }

    private static int cell(int x, int y, int z) {
        return (x * HEIGHT + y) * SPAN + z;
    }

    private static void nibble(byte[] array, int index, int value) {
        int shift = (index & 1) << 2;
        array[index >> 1] = (byte) ((array[index >> 1] & ~(15 << shift)) | ((value & 15) << shift));
    }

    /** Dampening (0–15) in the high and emission (0–15) in the low nibble; unknown states count as solid and dark. */
    int packed(String state) {
        if (state == null) return 0;
        return properties.computeIfAbsent(state, key -> {
            BlockState parsed = parser.apply(key);
            if (parsed == null) return 15 << 4;
            int damp = Math.max(0, Math.min(15, parsed.getLightDampening()));
            int light = Math.max(0, Math.min(15, parsed.getLightEmission()));
            return damp << 4 | light;
        });
    }
}
