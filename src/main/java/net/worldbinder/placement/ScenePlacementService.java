package net.worldbinder.placement;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.worldbinder.WorldBinder;
import net.worldbinder.scene.BlockList;
import net.worldbinder.scene.BlockRecord;
import net.worldbinder.scene.EntityRecord;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.status.OperationStatus;
import net.worldbinder.util.Chat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

public final class ScenePlacementService {
    private static final Pattern POS_TAG = Pattern.compile(",?Pos:\\[[^]]*]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROTATION_TAG = Pattern.compile(",?Rotation:\\[[^]]*]", Pattern.CASE_INSENSITIVE);
    private static final Pattern UUID_TAG = Pattern.compile(",?UUID:\\[[^]]*]", Pattern.CASE_INSENSITIVE);

    /** Servers disconnect clients that send too many packets; 200 commands per second stays clearly below that. */
    public static final int SERVER_COMMANDS_PER_TICK = 10;
    /** The command packet holds 32,767 characters. A longer command would end the connection. */
    private static final int MAX_COMMAND_LENGTH = 32_000;

    private final SceneLibrary library;
    private Iterator<String> commands;
    private Object level;
    private Plan plan;
    private PlacementCheck check;
    private PlacementCheck.Result result;
    private int queuedTotal, done, skipped;

    /** Everything the player has to know before a placement starts. */
    public record Plan(WorldScene scene, BlockPos target, BlockPos min, BlockPos max) {
        public int commands() { return scene.blocks.size() + scene.entities.size(); }
    }

    public ScenePlacementService(SceneLibrary library) {
        this.library = library;
    }

    /** Opens the confirmation; nothing is sent before the player accepts it. */
    public void placeLatestAtPlayer() {
        library.latest().ifPresentOrElse(this::placeAtPlayer, () -> Chat.warnKey("worldbinder.chat.no_saved_archive"));
    }

    public void placeAtPlayer(Path path) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            Chat.errorKey("worldbinder.chat.no_world_loaded");
            return;
        }
        if (active()) {
            Chat.warnKey("worldbinder.placement.already_running");
            return;
        }
        if (!WorldBinder.config().sendPlacementCommands) {
            Chat.warnKey("worldbinder.placement.disabled");
            return;
        }
        BlockPos target = client.player.blockPosition();
        Object world = client.level;
        Chat.infoKey("worldbinder.placement.reading", path.getFileName());
        CompletableFuture.supplyAsync(() -> {
            try { return plan(library.read(path), target); }
            catch (IOException exception) { throw new java.util.concurrent.CompletionException(exception); }
        }).whenComplete((plan, failure) -> client.execute(() -> {
            if (failure != null) {
                WorldBinder.LOGGER.error("Failed to read archive", failure);
                Chat.errorKey("worldbinder.chat.archive_read_failed");
            } else if (client.level == world && client.player != null) {
                var parent = net.worldbinder.compat.ClientCompat.screen(client);
                net.worldbinder.compat.ClientCompat.setScreen(client, new net.worldbinder.ui.WorldBinderPlacementScreen(parent, this, plan));
            }
        }));
    }

    private static Plan plan(WorldScene scene, BlockPos target) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var segment : BlockList.segments(scene.blocks)) {
            minX = Math.min(minX, segment.minX()); minY = Math.min(minY, segment.minY()); minZ = Math.min(minZ, segment.minZ());
            maxX = Math.max(maxX, segment.maxX()); maxY = Math.max(maxY, segment.maxY()); maxZ = Math.max(maxZ, segment.maxZ());
        }
        if (scene.blocks.isEmpty()) return new Plan(scene, target, target, target);
        return new Plan(scene, target, target.offset(minX, minY, minZ), target.offset(maxX, maxY, maxZ));
    }

    public static boolean onServer() { return net.worldbinder.compat.ClientCompat.multiplayer(Minecraft.getInstance()); }

    /** False when the server did not grant operator rights. Permission plugins can still allow the command. */
    public static boolean permitted() {
        var player = Minecraft.getInstance().player;
        return player != null && player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    public static int commandsPerTick() {
        int configured = Math.max(1, WorldBinder.config().effectiveCommandsPerTick());
        return onServer() ? Math.min(SERVER_COMMANDS_PER_TICK, configured) : configured;
    }

    public static long estimatedMillis(int commands) { return commands * 50L / commandsPerTick(); }

    /** @param replace false leaves every block that is not air untouched */
    public void start(Plan plan, boolean replace) {
        Minecraft client = Minecraft.getInstance();
        if (active() || client.level == null) return;
        level = client.level;
        this.plan = plan; check = new PlacementCheck(plan, replace); result = null;
        queuedTotal = plan.commands(); done = 0; skipped = 0;
        commands = commands(plan.scene(), plan.target(), replace);
        OperationStatus.begin("WorldBinder", net.worldbinder.util.Lang.stored("worldbinder.status.placing", plan.scene().name));
        Chat.infoKey("worldbinder.chat.placement_queued", plan.scene().name, plan.target().getX() + " " + plan.target().getY() + " " + plan.target().getZ());
    }

    public boolean active() { return commands != null; }

    /** True while the finished placement is compared with the world. */
    public boolean checking() { return commands == null && check != null; }

    /** What the last finished placement really changed, or null. */
    public PlacementCheck.Result result() { return result; }

    /** Stops sending. Blocks that were already placed stay. */
    public void cancel() {
        if (!active()) return;
        commands = null; level = null; plan = null; check = null;
        OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.placement.cancelled", done, queuedTotal),
                done / (double) Math.max(1, queuedTotal), OperationStatus.Result.INCOMPLETE);
        Chat.warnKey("worldbinder.placement.cancelled", done, queuedTotal);
    }

    public void tick() {
        Minecraft client = Minecraft.getInstance();
        if (checking()) { check(client); return; }
        if (!active()) return;
        // The coordinates belong to the world in which the player confirmed them.
        if (client.player == null || client.level != level) { cancel(); return; }
        if (!check.prepare(received(client.level))) return;

        int limit = commandsPerTick();
        for (int i = 0; i < limit && commands.hasNext(); i++) {
            String command = commands.next(); done++;
            if (command.length() > MAX_COMMAND_LENGTH) skipped++; else client.player.connection.sendCommand(command);
        }
        OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.placed_commands", done, queuedTotal), done / (double) Math.max(1, queuedTotal));
        if (!commands.hasNext()) {
            commands = null;
            OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.placement.checking"), 1);
            if (skipped > 0) Chat.warnKey("worldbinder.placement.skipped", skipped);
        }
    }

    private void check(Minecraft client) {
        PlacementCheck.Result found;
        if (client.player == null || client.level != level) found = new PlacementCheck.Result(0, 0, 0, plan.scene().blocks.size(), 0);
        else {
            found = check.tick(received(client.level));
            if (found == null) {
                OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.placement.checking"), 1);
                return;
            }
        }
        check = null; level = null; plan = null; result = found;
        report(found);
    }

    private static java.util.function.Function<BlockPos, net.minecraft.world.level.block.state.BlockState> received(net.minecraft.client.multiplayer.ClientLevel world) {
        return position -> {
            var chunk = net.worldbinder.compat.ReceivedChunks.chunk(world, position.getX() >> 4, position.getZ() >> 4);
            return chunk == null ? null : chunk.getBlockState(position);
        };
    }

    private static void report(PlacementCheck.Result result) {
        switch (result.outcome()) {
            case COMPLETE -> {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.placement_complete"));
                Chat.infoKey("worldbinder.placement.result.complete", result.placed());
            }
            case PARTIAL -> {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.placement.result.partial", result.placed(), result.checked()),
                        result.placed() / (double) result.checked(), result.missing() > 0 ? OperationStatus.Result.INCOMPLETE : OperationStatus.Result.SUCCESS);
                Chat.warnKey("worldbinder.placement.result.partial", result.placed(), result.checked());
                if (result.kept() > 0) Chat.infoKey("worldbinder.placement.result.kept", result.kept());
                if (result.missing() > 0) Chat.warnKey("worldbinder.placement.result.missing", result.missing());
                if (result.unseen() > 0) Chat.infoKey("worldbinder.placement.result.unseen", result.unseen());
            }
            case REJECTED -> {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.placement.result.rejected"), 0, OperationStatus.Result.FAILED);
                Chat.errorKey("worldbinder.placement.result.rejected_help");
            }
            case UNKNOWN -> {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.placement.result.unknown"), 1, OperationStatus.Result.INCOMPLETE);
                Chat.warnKey("worldbinder.placement.result.unknown");
            }
        }
    }

    public int queuedCommands() {
        return active() ? queuedTotal - done : 0;
    }

    /** Commands are created while they are sent; a large project would otherwise fill the memory with text. */
    public static Iterator<String> commands(WorldScene scene, BlockPos target, boolean replace) {
        String mode = replace ? " replace" : " keep";
        var blocks = scene.blocks.stream().map(block -> "setblock " + (target.getX() + block.x) + " " + (target.getY() + block.y) + " " + (target.getZ() + block.z)
                + " " + block.state + blockEntitySuffix(block) + mode);
        var entities = scene.entities.stream().map(entity -> "summon " + entity.type + " " + trim(target.getX() + entity.x) + " " + trim(target.getY() + entity.y)
                + " " + trim(target.getZ() + entity.z) + " " + buildEntityNbt(entity));
        return java.util.stream.Stream.concat(blocks, entities).iterator();
    }

    private static String blockEntitySuffix(BlockRecord block) {
        if (block.blockEntityNbt == null || block.blockEntityNbt.isBlank()) {
            return "";
        }
        // For command placement the x/y/z/id keys are harmless for most blocks, but the command still expects the NBT directly after the block state.
        return sanitizeBlockEntityNbt(block.blockEntityNbt);
    }

    private static String sanitizeBlockEntityNbt(String nbt) {
        String result = nbt;
        result = result.replaceAll(",?x:-?\\d+", "");
        result = result.replaceAll(",?y:-?\\d+", "");
        result = result.replaceAll(",?z:-?\\d+", "");
        result = result.replaceAll(",?id:\"[^\"]+\"", "");
        result = result.replace("{,", "{").replace(",}", "}");
        return result.equals("{}") ? "" : result;
    }

    private static String buildEntityNbt(EntityRecord entity) {
        String raw = WorldBinder.config().useFullEntityNbtForPlacement ? sanitizeEntityNbt(entity.fullNbt) : null;
        if (raw != null && !raw.isBlank() && !raw.equals("{}")) {
            return raw;
        }

        StringBuilder nbt = new StringBuilder("{");
        nbt.append("Rotation:").append("[").append(entity.yaw).append("f,").append(entity.pitch).append("f]");
        if (entity.customName != null && !entity.customName.isBlank()) {
            nbt.append(",CustomName:'{\"text\":\"").append(escape(entity.customName)).append("\"}'");
        }
        if (entity.glowing) {
            nbt.append(",Glowing:1b");
        }
        if (entity.invisible) {
            nbt.append(",Invisible:1b");
        }
        if (entity.noGravity) {
            nbt.append(",NoGravity:1b");
        }
        nbt.append("}");
        return nbt.toString();
    }

    private static String sanitizeEntityNbt(String nbt) {
        if (nbt == null || nbt.isBlank()) {
            return null;
        }
        String result = nbt;
        result = POS_TAG.matcher(result).replaceAll("");
        result = ROTATION_TAG.matcher(result).replaceAll("");
        result = UUID_TAG.matcher(result).replaceAll("");
        result = result.replace("{,", "{").replace(",}", "}");
        return result;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String trim(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
