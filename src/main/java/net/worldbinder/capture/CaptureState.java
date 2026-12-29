package net.worldbinder.capture;

import net.minecraft.client.Minecraft;
import net.worldbinder.WorldBinder;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.storage.StorageFlow;
import net.worldbinder.util.FileNames;
import net.worldbinder.util.Lang;
import java.nio.file.Files;

/** Counters, status texts and estimates of the running recording. */
abstract class CaptureState extends CaptureChunkPipeline {
    protected final CaptureEntityStore entityStore = new CaptureEntityStore();
    public boolean projectMatchesCurrentWorld(){return captureWorldMatches(Minecraft.getInstance());}
    public boolean cacheHealthy(){return blockStore.cache()==null||!blockStore.cache().hasWriteFailures();}
    public boolean cacheWritePending(long key){return blockStore.cache()!=null&&blockStore.cache().writePending(key);}
    public boolean cacheWriteFailed(long key){return blockStore.cache()!=null&&blockStore.cache().hasWriteFailure(key);}

    protected String activeArchiveName;
    protected String activeArchiveType;
    protected volatile boolean recoverySaveRunning;
    protected long finishStartedAtMillis;
    protected long finishStartedProcessedBlocks;
    protected SelectionWork selectionWork;
    protected long selectionConfirmedBlocks;
    protected String routeReason;

    public boolean hasPendingWork() {
        return isCapturing() && (selectionWork!=null&&selectionConfirmedBlocks<selectionWork.bounds.volume() || !pendingBlocks.isEmpty() || !pendingChunkKeys.isEmpty() || !activeScanCursors.isEmpty());
    }

    public String targetFolderName() {
        String name = activeArchiveName == null ? "worldbinder_export" : activeArchiveName;
        return WorldBinder.config().appendTimestampToArchiveName
                ? FileNames.archiveFolderName(name)
                : FileNames.cleanBaseName(name);
    }

    public boolean targetWorldExists() {
        if (WorldBinder.config().appendTimestampToArchiveName) {
            return false;
        }
        return activeArchiveType != null && !"scene".equals(activeArchiveType)
                && java.nio.file.Files.exists(WorldBinderPaths.MINECRAFT_SAVES.resolve(targetFolderName()));
    }

    public String finishStatusLine() {
        if (!isCapturing()) {
            return Lang.string("worldbinder.capture.finish.idle");
        }
        if (saving) {
            return Lang.string("worldbinder.capture.finish.saving");
        }
        if (!hasPendingWork()) {
            return Lang.string("worldbinder.capture.finish.ready_to_save");
        }
        ScanCursor cursor = activeScanCursors.peek();
        if (cursor != null) {
            return Lang.string("worldbinder.capture.finish.scanning_count", activeScanCursors.size(), cursor.chunkX, cursor.chunkZ, cursor.y);
        }
        return Lang.string("worldbinder.capture.finish.waiting");
    }

    public int queuedChunkCount() {
        return pendingChunkKeys.size() + activeScanCursors.size();
    }

    public long processedBlockCount() {
        return processedBlocks;
    }

    public long scheduledBlockCount() {
        return scheduledBlocks;
    }

    public int estimatedFinishSeconds() {
        if (!hasPendingWork()) {
            return 0;
        }
        int blocksPerChunk = 16 * 16 * Math.max(1, WorldBinder.config().effectiveCaptureHeight());
        long remainingBlocks = Math.max(0L, (long) queuedChunkCount() * blocksPerChunk);
        if (finishing && finishStartedAtMillis > 0L) {
            long elapsedMillis = Math.max(1L, System.currentTimeMillis() - finishStartedAtMillis);
            long processedSinceFinish = Math.max(0L, processedBlocks - finishStartedProcessedBlocks);
            double blocksPerSecond = processedSinceFinish <= 0L ? 0.0D : processedSinceFinish * 1000.0D / elapsedMillis;
            if (blocksPerSecond > 1.0D) {
                return (int) Math.min(9999L, Math.max(1L, Math.ceil(remainingBlocks / blocksPerSecond)));
            }
        }
        int perTick = Math.max(1, adaptiveBlockLimit(Minecraft.getInstance()));
        return (int) Math.min(9999L, Math.max(1L, remainingBlocks / Math.max(1L, perTick * 20L)));
    }

    public String estimatedFinishText() {
        if (!hasPendingWork()) {
            return Lang.string("worldbinder.capture.eta.zero");
        }
        int seconds = estimatedFinishSeconds();
        if (seconds <= 0 || seconds >= 9999) {
            return Lang.string("worldbinder.capture.eta.calculating");
        }
        int minutes = seconds / 60;
        int rest = seconds % 60;
        return minutes > 0 ? Lang.string("worldbinder.time.minutes_seconds", minutes, rest) : Lang.string("worldbinder.time.seconds", rest);
    }

    public boolean isPaused() {
        return isCapturing() && paused;
    }

    public boolean isCapturing() {
        return activeScene != null;
    }

    public boolean isRoamingCapture() {
        return isCapturing() && roamingCapture;
    }

    public boolean isSaving() {
        return saving || StorageFlow.progress().isRunning();
    }

    public boolean isRecoverySaveRunning() {
        return recoverySaveRunning;
    }

    public String activeArchiveDisplayName() {
        return activeArchiveName == null || activeArchiveName.isBlank() ? WorldBinder.config().defaultArchiveName : activeArchiveName;
    }

    public boolean largeSessionDetected() {
        return totalKnownChunks() >= 50_000 || liveChunkSnapshots.size() >= 50_000;
    }

    public String modeName() {
        if (!isCapturing()) {
            return Lang.string("worldbinder.capture.mode.ready");
        }
        if (saving) {
            return Lang.string("worldbinder.capture.mode.saving");
        }
        if (paused) {
            return roamingCapture ? Lang.string("worldbinder.capture.mode.world_paused") : Lang.string("worldbinder.capture.mode.position_paused");
        }
        return roamingCapture ? Lang.string("worldbinder.capture.mode.world") : Lang.string("worldbinder.capture.mode.position");
    }

    public int pendingBlocks() {
        return pendingBlocks.size() + pendingChunkKeys.size() * 16 * 16;
    }

    public int capturedBlocks() {
        if (activeScene == null) {
            return 0;
        }
        return activeScene.blockCount() + hotBlockCount();
    }

    public int capturedEntities() {
        if (activeScene == null) {
            return 0;
        }
        return activeScene.entityCount() + entityStore.hotRecordCount();
    }

    public boolean multiplayerSafetyActive() {
        Minecraft client = Minecraft.getInstance();
        return WorldBinder.config().serverSafetyMode && client.level != null && net.worldbinder.compat.ClientCompat.multiplayer(client);
    }

    public String safetySummary() {
        if (!multiplayerSafetyActive()) {
            return Lang.string("worldbinder.capture.safety.local");
        }
        int radius = WorldBinder.config().roamingRadiusChunks;
        if (radius >= 12) {
            return Lang.string("worldbinder.capture.safety.large_radius");
        }
        return Lang.string("worldbinder.capture.safety.multiplayer");
    }

    private int hotBlockCount() {
        return blockStore.recordCount() - blockStore.replacedBaselineCount();
    }

    private int hotEntityCount() {
        return entityStore.hotRecordCount();
    }

    protected boolean captureInputPaused() { return paused && (!finishing || selectionWork!=null) || saving || !captureWorldMatches(Minecraft.getInstance()); }
    @Override protected boolean captureWorldMatches(Minecraft client) {
        return routeReason==null&&net.worldbinder.replay.ReplayPlayback.accepts(activeScene)&&activeScene!=null&&client!=null&&client.level!=null&&java.util.Objects.equals(activeScene.worldIdentity,WorldIdentity.current(client))
                &&WorldIdentity.dimensionMatches(activeScene.dimension,WorldIdentity.dimension(client));
    }

    protected double progress() {
        if (roamingCapture) {
            int total = completedChunkKeys.size() + pendingChunkKeys.size() + activeScanCursors.size();
            if (total <= 0) {
                return 0.0D;
            }
            return Math.max(0.03D, Math.min(1.0D, completedChunkKeys.size() / (double) total));
        }
        if (scheduledBlocks <= 0L) {
            return 0.0D;
        }
        return Math.max(0.0D, Math.min(1.0D, processedBlocks / (double) scheduledBlocks));
    }

    protected String statusLine() {
        if (roamingCapture) {
            if (finishing) return Lang.stored("worldbinder.capture.status.finishing",queuedChunkCount());
            return Lang.stored(paused?"worldbinder.capture.status.world_paused":"worldbinder.capture.status.world");
        }
        return Lang.stored("worldbinder.capture.selection_progress",processedBlocks,scheduledBlocks,Math.max(0,scheduledBlocks-selectionConfirmedBlocks));
    }

    public String projectChangesText() {
        int added = 0, updated = 0;
        if(activeScene!=null)for(var scope:net.worldbinder.scene.ProjectDimensions.all(activeScene))for(boolean changed:scope.recordedChunkChanges.values()){if(changed)updated++;else added++;}
        return Lang.string("worldbinder.project.changes", added, updated);
    }

    public WorldScene exportPreview() { return activeScene; }
}
