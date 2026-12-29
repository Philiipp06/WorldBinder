package net.worldbinder.capture;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.client.gui.screens.Screen;
import net.worldbinder.WorldBinder;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.selection.SelectionManager;
import net.worldbinder.status.OperationStatus;
import net.worldbinder.status.WorldBinderActivityLog;
import net.worldbinder.util.Chat;
import net.worldbinder.util.Lang;
import java.nio.file.Path;

public final class SceneCaptureService extends CaptureProjectSessions {
    public boolean cachePreviouslyDurable(long key){return blockStore.cache()!=null&&blockStore.cache().hasDurableChunk(key);}
    public void resumeAssignedProject(Path path){continueProject(path,currentBackend);}

    public SceneCaptureService(SelectionManager selections, SceneLibrary library) {
        super(selections, library);
    }

    public void captureScene(String requestedName) {
        startSelectionCapture(requestedName, "scene");
    }

    public void captureWorldArchive(String requestedName) {
        startSelectionCapture(requestedName, "world");
    }

    public void capture(String requestedName) {
        captureWorldArchive(requestedName);
    }

    public void toggleRoamingCapture(String requestedName) {
        if (isCapturing()) {
            requestFinishCapture();
        } else {
            startRoamingCapture(requestedName);
        }
    }

    public void finishActiveCapture() {
        requestFinishCapture();
    }

    public void requestFinishCapture() {
        joinCapture.manualStop(Minecraft.getInstance());
        if (!isCapturing()) {
            Chat.warnKey("worldbinder.chat.no_capture_running");
            return;
        }
        if (saving) {
            return;
        }
        if (awaitingExportReview) {
            if(pendingExportReview!=null)net.worldbinder.compat.ClientCompat.setScreen(Minecraft.getInstance(),pendingExportReview);
            return;
        }
        if (roamingCapture) {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                net.worldbinder.compat.ClientCompat.setScreen(client, new net.worldbinder.ui.WorldBinderFinishScreen(net.worldbinder.compat.ClientCompat.screen(client), this));
            }
            return;
        }
        if (hasPendingWork()) {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                net.worldbinder.compat.ClientCompat.setScreen(client, new net.worldbinder.ui.WorldBinderFinishScreen(net.worldbinder.compat.ClientCompat.screen(client), this));
            }
            return;
        }
        Minecraft client = Minecraft.getInstance();
        requestSaveNowWithConfirm(client == null ? null : net.worldbinder.compat.ClientCompat.screen(client));
    }

    public void finishAfterQueue() {
        if (!isCapturing() || saving) {
            return;
        }
        finishing = true;
        exportReviewDeferred = false;
        paused = false;
        finishStartedAtMillis = System.currentTimeMillis();
        finishStartedProcessedBlocks = processedBlocks;
        finishStartedQueueChunks = queuedChunkCount();
        OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.finishing_queue"), progress());
        Chat.infoKey("worldbinder.chat.finish_queue_before_save");
    }

    public boolean abortQueueAndSaveNow() {
        Minecraft client = Minecraft.getInstance();
        return requestSaveNowWithConfirm(client == null ? null : net.worldbinder.compat.ClientCompat.screen(client));
    }

    public boolean saveNowConfirmed() {
        return stopAndSaveNow();
    }

    public boolean requestSaveNowWithConfirm(net.minecraft.client.gui.screens.Screen parent) {
        Minecraft client = Minecraft.getInstance();
        if (WorldBinder.config().confirmExistingWorld && targetWorldExists() && !projectResume) {
            if (client != null) {
                net.worldbinder.compat.ClientCompat.setScreen(client, new net.worldbinder.ui.WorldBinderExistingWorldScreen(parent, this));
            }
            return false;
        }
        return stopAndSaveNow();
    }

    public boolean stopAndSaveNow() {
        if (!isCapturing()) {
            Chat.warnKey("worldbinder.chat.no_capture_running");
            return false;
        }
        if (saving) {
            return true;
        }
        if(awaitingExportReview){requestFinishCapture();return false;}
        Minecraft client = Minecraft.getInstance();
        if (client.level != null && client.player != null) {
            updatePlayerSpawn(client.player);
            flushLoadedChunksForFinish(client);
            captureNearbyEntities(client, true);
        }
        pendingBlocks.clear();
        pendingChunkKeys.clear();
        queuedChunkKeys.clear();
        clearActiveScans();
        finishing = true;
        exportReviewDeferred = false;
        paused = false;
        OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.saving_now"), 1.0D);
        return saveActiveSceneAsync();
    }

    public void togglePause() {
        if(activeScene!=null&&activeScene.replayRewound){Chat.warnKey("worldbinder.replay.rewound");return;}
        if (!isCapturing() || finishing && selectionWork==null || saving) {
            return;
        }
        paused = !paused;
        if (!paused) exportReviewDeferred = false;
        if(paused)containerScanner.suspend();
        OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.message", paused ? Lang.stored("worldbinder.status.paused") : statusLine()), progress());
        Chat.infoKey(paused ? "worldbinder.chat.capture_paused" : "worldbinder.chat.capture_resumed");
        WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored(paused ? "worldbinder.activity.capture_paused" : "worldbinder.activity.capture_resumed"));
    }

    public void onDisconnected() { worldEpoch++;auxiliary.disconnected(); containerCapture.clear();containerScanner.suspend();joinCapture.disconnected(); }

    public void tick() {
        var playback=net.worldbinder.replay.ReplayPlayback.poll();
        Minecraft client = Minecraft.getInstance();
        joinCapture.tick(client,this);
        if (!isCapturing()) {
            return;
        }

        if(activeScene.replayIdentity!=null){
            long requestedTime=net.worldbinder.replay.ReplayPlayback.consumeSeekTarget();
            if(requestedTime<activeScene.replayHighWater||playback.ready()&&!net.worldbinder.replay.ReplayPlayback.fenced()&&java.util.Objects.equals(playback.identity(),activeScene.replayIdentity)&&playback.millis()<activeScene.replayHighWater){activeScene.replayRewound=true;paused=true;}
            boolean fenced=!net.worldbinder.replay.ReplayPlayback.accepts(activeScene);
            if(fenced){if(!replayWasFenced){if(net.worldbinder.replay.ReplayPlayback.fenced()||playback.present()&&playback.millis()<activeScene.replayHighWater)activeScene.replaySeekGaps++;containerScanner.suspend();containerCapture.clear();auxiliary.disconnected();discardInterruptedScans();lastRecoverySaveMillis=0;maybeRecoveryAutosave();}replayWasFenced=true;OperationStatus.update(Lang.stored("worldbinder.status.message",net.worldbinder.replay.ReplayPlayback.status(activeScene)),progress());return;}
            if(replayWasFenced){auxiliary.disconnected();replayWasFenced=false;observedLoadedChunkAges.clear();if(client.level!=null)for(var chunk:net.worldbinder.compat.ReceivedChunks.loaded(client.level))onReplayBlockChange(chunk.getPos().getMinBlockX()>>4,chunk.getPos().getMinBlockZ()>>4);}
            if(client.level!=null&&captureLevel!=client.level){
                if(WorldIdentity.dimensionMatches(activeScene.dimension,WorldIdentity.dimension(client)))captureLevel=client.level;
                else worldBoundary("replay_dimension");
            }
            if(!paused&&!saving)activeScene.replayHighWater=Math.max(activeScene.replayHighWater,playback.millis());
        }
        if(routeReason==null&&captureLevel!=null&&client.level!=null&&captureLevel!=client.level)worldBoundary("level");
        if(routeReason!=null){routeTick(client);return;}
        if(activeScene.replayIdentity!=null&&!captureInputPaused())for(int i=0;i<4&&!replayRefresh.isEmpty()&&queuedChunkKeys.size()<96;i++){
            long key=replayRefresh.removeFirst();
            if(activeScanChunkKeys.contains(key)){replayRefresh.addLast(key);continue;}
            replayRefreshKeys.remove(key);
            if(net.worldbinder.compat.ReceivedChunks.chunk(client.level,ChunkPos.getX(key),ChunkPos.getZ(key))!=null)queueChunkRefresh(ChunkPos.getX(key),ChunkPos.getZ(key),false);
        }

        // A pending or dismissed review is a deliberate pause, including after a disconnect.
        if (saving || awaitingExportReview || exportReviewDeferred) return;

        if (client.level == null || client.player == null) {
            if (finishing || WorldBinder.config().autoSaveOnDisconnect) {
                pendingBlocks.clear();
                pendingChunkKeys.clear();
                queuedChunkKeys.clear();
                clearActiveScans();
                finishing = true;
                OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.writing_cached_export"), 1.0D);
                saveActiveSceneAsync();
            } else {
                cancelActiveCapture();
            }
            return;
        }

        if (saving) {
            OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.writing_archive"), 1.0D);
            return;
        }

        if (!WorldIdentity.dimensionMatches(activeScene.dimension, WorldIdentity.dimension(client))
                || !java.util.Objects.equals(activeScene.worldIdentity, WorldIdentity.current(client))) {
            if (!paused) Chat.errorKey("worldbinder.project.wrong_world");
            containerScanner.suspend();
            paused = true;
            return;
        }
        updatePlayerSpawn(client.player);
        if(client.level.getGameTime()%20==0&&!paused){auxiliary.playerSnapshot(activeScene,client);WorldStateCapture.capture(activeScene,client,client.level.getGameTime()%WorldStateCapture.SCOREBOARD_INTERVAL_TICKS==0);}
        maybeApplyMemoryGuard();
        tickStaleChunks(client);
        containerScanner.tick(client,activeScene,activeScene.replayIdentity==null&&!captureInputPaused()&&!client.isPaused()&&!saving);

        if (paused && (!finishing || selectionWork!=null)) {
            OperationStatus.update(Lang.stored("worldbinder.capture.paused_status", statusLine()), progress());
            return;
        }

        try { if(selectionWork!=null){
            maybeRecoveryAutosave();processSelection(client);
        } else if (roamingCapture) {
            updateMovementState(client);
            if (!finishing) {
                maybeWarnServerSafety(client);
                maybeRecoveryAutosave();
                updateObservedLoadedChunks(client);
                cacheObservedLoadedChunks(client);
            }
            if (!pendingChunkKeys.isEmpty() || !activeScanCursors.isEmpty()) {
                processRoamingBlocks(client);
            }
        } else {
            processPendingBlocks(client);
        }
        } catch(RuntimeException failure){
            paused=true;containerScanner.suspend();
            if(selectionWork!=null&&selectionWork.tile!=null){long key=ChunkPos.pack(selectionWork.tile.minX()>>4,selectionWork.tile.minZ()>>4);blockStore.discard(key);selectionWork.snapshot.markError(Lang.stored("worldbinder.capture.paused_error",net.worldbinder.validation.Finding.detail(failure)));failedChunkKeys.add(key);selectionWork.clear();processedBlocks=selectionConfirmedBlocks;}
            Chat.errorKey("worldbinder.capture.paused_error",net.worldbinder.validation.Finding.detail(failure));
            WorldBinder.LOGGER.error("Capture processing failed; paused with committed data retained",failure);return;
        }

        if (finishing && !hasPendingWork()) {
            flushLoadedChunksForFinish(client);
            captureNearbyEntities(client, true);
            updatePlayerSpawn(client.player);
            saveActiveSceneAsync();
        } else {
            OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.message", statusLine()), progress());
        }
    }
}
