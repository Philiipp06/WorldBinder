package net.worldbinder.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.worldbinder.scene.BlockRecord;
import net.worldbinder.util.BlockStateStrings;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads the placed blocks back from the received world. Servers answer rejected commands only with chat text,
 * so counting sent commands says nothing about the result.
 */
public final class PlacementCheck {
    private static final int BLOCKS_PER_TICK = 20_000;
    /** Time for the server to work off the last commands; every new block starts it again. */
    static final int PATIENCE_TICKS = 100;
    private static final int PAUSE_TICKS = 10;

    public enum Outcome { COMPLETE, PARTIAL, REJECTED, UNKNOWN }

    /**
     * @param placed   positions that look like the project
     * @param kept     positions that already held another block while only air was filled
     * @param missing  positions that differ although the command should have changed them
     * @param before   positions that looked like the project before the first command
     * @param unseen   positions outside the received chunks
     */
    public record Result(int placed, int kept, int missing, int unseen, int before) {
        public int checked() { return placed + kept + missing; }
        public Outcome outcome() {
            if (missing > 0) return placed <= before ? Outcome.REJECTED : Outcome.PARTIAL;
            if (checked() == 0) return Outcome.UNKNOWN;
            return kept > 0 || unseen > 0 ? Outcome.PARTIAL : Outcome.COMPLETE;
        }
    }

    private final ScenePlacementService.Plan plan;
    private final boolean replace;
    private final Map<String, BlockState> states = new HashMap<>();
    private Iterator<BlockRecord> blocks;
    private int placed, kept, missing, unseen, before = -1;
    private int fewestMissing = Integer.MAX_VALUE, sinceProgress, pause = PAUSE_TICKS;

    public PlacementCheck(ScenePlacementService.Plan plan, boolean replace) { this.plan = plan; this.replace = replace; }

    /**
     * Counts what already stands there, for example from a stopped attempt; call once per tick before sending.
     * @return true once the first command may be sent
     */
    public boolean prepare(Function<BlockPos, BlockState> world) {
        if (before >= 0) return true;
        if (!pass(world)) return false;
        before = placed;
        return true;
    }

    /**
     * Continues the check; call once per tick after the last command.
     * @param world the block at a position, or null if its chunk was not received
     * @return the result once every block is there or nothing new arrives any more, otherwise null
     */
    public Result tick(Function<BlockPos, BlockState> world) {
        sinceProgress++;
        if (pause > 0) { pause--; return null; }
        if (!pass(world)) return null;
        pause = PAUSE_TICKS;
        if (missing < fewestMissing) { fewestMissing = missing; sinceProgress = 0; }
        return missing == 0 || sinceProgress >= PATIENCE_TICKS ? new Result(placed, kept, missing, unseen, Math.max(0, before)) : null;
    }

    private boolean pass(Function<BlockPos, BlockState> world) {
        if (blocks == null) { blocks = plan.scene().blocks.iterator(); placed = kept = missing = unseen = 0; }
        for (int i = 0; i < BLOCKS_PER_TICK && blocks.hasNext(); i++) count(blocks.next(), world);
        if (blocks.hasNext()) return false;
        blocks = null;
        return true;
    }

    private void count(BlockRecord block, Function<BlockPos, BlockState> world) {
        BlockState wanted = states.computeIfAbsent(block.state, BlockStateStrings::parse);
        // Recorded air is there without any command; counting it would hide that everything else was rejected.
        boolean air = wanted != null && wanted.isAir();
        if (air && !replace) return;
        BlockState actual = world.apply(plan.target().offset(block.x, block.y, block.z));
        if (actual == null) unseen++;
        else if (air) { if (!actual.isAir()) missing++; }
        else if (wanted != null && matches(wanted, actual)) placed++;
        else if (!replace && !actual.isAir()) kept++;
        else missing++;
    }

    private static boolean matches(BlockState wanted, BlockState actual) {
        if (wanted == actual) return true;
        if (wanted.getBlock() != actual.getBlock()) return false;
        for (Property<?> property : wanted.getProperties())
            if (!BlockStateStrings.PASSING_PROPERTIES.contains(property.getName()) && !wanted.getValue(property).equals(actual.getValue(property))) return false;
        return true;
    }
}
