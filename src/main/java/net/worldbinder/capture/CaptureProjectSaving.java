package net.worldbinder.capture;

import net.minecraft.client.Minecraft;
import net.worldbinder.WorldBinder;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.scene.BlockRecord;
import net.worldbinder.scene.EntityRecord;
import net.worldbinder.scene.ProjectData;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.status.OperationStatus;
import net.worldbinder.status.WorldBinderActivityLog;
import net.worldbinder.storage.StorageFlow;
import net.worldbinder.storage.BlockRecordChunkCache;
import net.worldbinder.util.Chat;
import net.worldbinder.util.FileNames;
import net.worldbinder.util.Lang;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Frozen copies, recovery files, exports and the cleanup after them. */
abstract class CaptureProjectSaving extends CaptureObservations {
    protected CaptureProjectSaving(SceneLibrary library) {
        this.library = library;
    }

    protected final SceneLibrary library;
    private boolean exportReviewApproved;
    protected boolean awaitingExportReview;
    protected boolean exportReviewDeferred;
    private WorldScene preparedExport;
    protected net.worldbinder.ui.WorldBinderExportScreen pendingExportReview;
    protected long lastMemoryWarningMillis;
    private long lastSnapshotCompactionMillis;
    protected final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "WorldBinder IO");
        thread.setDaemon(true);
        return thread;
    });
    protected long lastRecoverySaveMillis;
    protected int finishStartedQueueChunks;
    protected net.minecraft.client.multiplayer.ClientLevel captureLevel;
    protected boolean routeWasPaused,routeDialogShown;
    protected java.util.concurrent.CompletableFuture<WorldScene> routeSnapshot;
    protected WorldScene frozenRoute;
    protected String routeFailure;
    protected boolean replayWasFenced;

    protected void discardInterruptedScans(){
        replayRefresh.clear();replayRefreshKeys.clear();stale.clear();
        for(long key:activeScanChunkKeys)blockStore.discard(key);
        pendingBlocks.clear();pendingChunkKeys.clear();queuedChunkKeys.clear();clearActiveScans();
        if(selectionWork!=null){selectionWork.clear();processedBlocks=selectionConfirmedBlocks;}
    }

    protected void clearRoute(){routeReason=null;routeSnapshot=null;frozenRoute=null;routeDialogShown=false;routeFailure=null;}

    private void saveWorldDownloadNow() {
        Minecraft client = Minecraft.getInstance();
        if (client != null && client.level != null && client.player != null && captureWorldMatches(client)) {
            updatePlayerSpawn(client.player);
            flushLoadedChunksForFinish(client);
            captureNearbyEntities(client, true);
        }
        pendingBlocks.clear();
        pendingChunkKeys.clear();
        queuedChunkKeys.clear();
        clearActiveScans();
        finishing = true;
        paused = false;
        OperationStatus.update(net.worldbinder.util.Lang.stored("worldbinder.status.finalizing"), 0.98D);
        saveActiveSceneAsync();
    }

    public void rememberProject(WorldScene scene,Path path){
        if(scene.backendId==null||scene.worldIdentity==null)return;
        Minecraft.getInstance().execute(()->{
            var profile=WorldBinder.config().networkProfiles.computeIfAbsent(scene.worldIdentity,k->new net.worldbinder.scene.NetworkProfile());
            var client=Minecraft.getInstance();
            if(java.util.Objects.equals(scene.worldIdentity,WorldIdentity.current(client))){var server=client.getCurrentServer();profile.name=server==null?scene.name:server.name;profile.address=server==null?null:server.ip;}
            var backend=profile.backends.computeIfAbsent(scene.backendId,k->{var b=new net.worldbinder.scene.NetworkProfile.Backend();b.id=k;b.name=scene.backendName;return b;});
            backend.projectPath=path.toAbsolutePath().toString();backend.projectId=scene.projectId;backend.dimensions=net.worldbinder.scene.ProjectDimensions.all(scene).stream().map(s->net.worldbinder.scene.ProjectDimensions.canonical(s.dimension)).filter(java.util.Objects::nonNull).sorted().toList();WorldBinder.config().save();
        });
    }

    private void keepNewestRevisions(String projectId, Path saved) {
        try {
            var cleanup = net.worldbinder.storage.ProjectRevisions.cleanup(library, projectId, saved, WorldBinder.config().keepRevisions);
            if (cleanup.revisions() == 0) return;
            String size = net.worldbinder.storage.ProjectRevisions.formatBytes(cleanup.bytes());
            WorldBinderActivityLog.add(Lang.stored("worldbinder.revisions.cleaned", cleanup.revisions(), size));
            Minecraft.getInstance().execute(() -> Chat.infoKey("worldbinder.revisions.cleaned", cleanup.revisions(), size));
        } catch (java.io.IOException | RuntimeException exception) {
            WorldBinder.LOGGER.warn("Could not remove old revisions", exception);
            Minecraft.getInstance().execute(() -> Chat.errorKey("worldbinder.revisions.clean_failed"));
        }
    }

    protected void maybeRecoveryAutosave() {
        if (!WorldBinder.config().crashRecovery || activeScene == null || recoverySaveRunning) {
            return;
        }
        long now = System.currentTimeMillis();
        long interval = Math.max(1, WorldBinder.config().recoveryAutosaveSeconds) * 1000L;
        if (largeSessionDetected()) {
            interval = Math.max(interval, 120_000L);
        }
        if (lastRecoverySaveMillis != 0L && now - lastRecoverySaveMillis < interval) {
            return;
        }
        lastRecoverySaveMillis = now;
        recoverySaveRunning = true;
        WorldScene source = activeScene;
        Path target = net.worldbinder.scene.RecoveryProjects.folder(WorldBinderPaths.RECOVERY_ROOT, source);
        WorldScene frozen;
        java.util.concurrent.CompletableFuture<Map<Long,List<BlockRecord>>> committed;
        Map<Long,List<BlockRecord>> hot=new java.util.LinkedHashMap<>(blockStore.hotChunks());
        Map<Long,Map<String,EntityRecord>> entities=new java.util.LinkedHashMap<>();
        entityStore.hotChunks().forEach((key,values)->entities.put(key,new java.util.LinkedHashMap<>(values)));
        try {
            auxiliary.playerSnapshot(source, Minecraft.getInstance());if(captureWorldMatches(Minecraft.getInstance()))WorldStateCapture.capture(source,Minecraft.getInstance(),true);
            frozen=ProjectData.metadataCopy(source);
            frozen.blocks=net.worldbinder.scene.BlockList.copyOf(source.blocks);frozen.entities=List.copyOf(source.entities);
            source.chunkSnapshots.forEach((key,value)->frozen.chunkSnapshots.put(key,value.copy()));
            liveChunkSnapshots.forEach((key,value)->{if(!value.isDone())frozen.pendingChunks.put(value.chunkX+","+value.chunkZ,value.copy());});
            committed=blockStore.cache()==null?java.util.concurrent.CompletableFuture.completedFuture(Map.of()):blockStore.cache().snapshotAsync();
        } catch (RuntimeException exception) {
            recoverySaveRunning = false;
            WorldBinder.LOGGER.warn("Recovery snapshot failed; keeping previous recovery", exception);
            return;
        }
        ioExecutor.execute(() -> {
            try {
                WorldScene snapshot=CaptureSceneSnapshotFactory.copyFromCommitted(frozen,committed.join(),hot,entities);
                library.saveRecoverySnapshot(snapshot, target);
                rememberProject(snapshot,target);
            } catch (IOException exception) {
                library.markRecoveryFailed(target, exception.getMessage());
                WorldBinder.LOGGER.warn(Lang.string("worldbinder.log.recovery.autosave_write_failed"), exception);
            } catch (RuntimeException exception) {
                library.markRecoveryFailed(target, exception.getMessage());
                WorldBinder.LOGGER.warn(Lang.string("worldbinder.log.recovery.autosave_prepare_failed"), exception);
            } finally {
                recoverySaveRunning = false;
            }
        });
    }

    /** Announces the preparation, and the export itself when no review stops in between. */
    private void planExport(WorldScene source, Path target, boolean worldFollows) {
        long blocks = 0;
        for (ChunkSnapshot snapshot : source.chunkSnapshots.values()) if (snapshot != null) blocks += Math.max(0, snapshot.savedBlocks);
        blocks = Math.max(blocks, source.blocks.size());
        Map<net.worldbinder.storage.StorageWork, Double> plan = worldFollows ? SceneLibrary.exportPlan(source, target, blocks) : new java.util.EnumMap<>(net.worldbinder.storage.StorageWork.class);
        plan.put(net.worldbinder.storage.StorageWork.PREPARE, net.worldbinder.storage.StorageWork.units(source.projectChunkCount(), blocks));
        StorageFlow.progress().plan(plan);
    }

    private static void prepared(double share) {
        StorageFlow.progress().work(net.worldbinder.storage.StorageWork.PREPARE, net.worldbinder.storage.StorageStage.SNAPSHOT, Lang.stored("worldbinder.storage.detail.preparing_export"), share);
    }

    protected WorldScene copySceneForIo(WorldScene source) {
        return copySceneForIo(source, null);
    }

    protected WorldScene copySceneForIo(WorldScene source, java.util.function.DoubleConsumer progress) {
        source.pendingChunks = new java.util.LinkedHashMap<>();
        for (var entry : liveChunkSnapshots.entrySet()) if (!entry.getValue().isDone()) {
            ChunkSnapshot snapshot = entry.getValue();
            source.pendingChunks.put(snapshot.chunkX + "," + snapshot.chunkZ,
                    snapshot.copy());
        }
        return CaptureSceneSnapshotFactory.copyForStorage(source, blockStore.cache(), blockStore.hotChunks(), entityStore.hotChunks(), progress);
    }

    protected boolean saveActiveSceneAsync() {
        if (saving || awaitingExportReview || activeScene == null) {
            return false;
        }
        Minecraft current = Minecraft.getInstance();
        if (!exportReviewApproved && current.player != null && current.level != null && !"scene".equals(activeArchiveType)) {
            paused = true;
            finishing = false;
            if(captureWorldMatches(current)){auxiliary.playerSnapshot(activeScene, current);WorldStateCapture.capture(activeScene,current,true);}
            saving = true; // Also stops packet/tick mutations while the worker freezes the committed scene.
            awaitingExportReview = true;
            exportReviewDeferred = false;
            containerScanner.suspend();
            WorldScene source = activeScene;
            var parent = net.worldbinder.ui.WorldBinderStorageProgressScreen.returnScreen(net.worldbinder.compat.ClientCompat.screen(current));
            StorageFlow.progress().start(WorldBinderPaths.newWorldFolder(activeArchiveName,false), source, false);
            openStorageProgressScreen();
            ioExecutor.execute(() -> {
                try {
                    planExport(source, WorldBinderPaths.newWorldFolder(activeArchiveName, false), false);
                    WorldScene preview = copySceneForIo(source, CaptureProjectSaving::prepared);
                    StorageFlow.progress().describe(preview);
                    String changes=projectChangesText();
                    current.execute(() -> {
                        if(activeScene!=source)return;
                        saving=false;StorageFlow.progress().reviewReady();
                        pendingExportReview=new net.worldbinder.ui.WorldBinderExportScreen(parent,preview,changes,()->{
                            if(activeScene!=source)return;
                            activeScene.exportSettings=preview.exportSettings;activeScene.targetMinecraftVersion=preview.targetMinecraftVersion;
                            preparedExport=preview;awaitingExportReview=false;pendingExportReview=null;
                            exportReviewApproved=true;saveActiveSceneAsync();
                        },()->{
                            if(activeScene!=source)return;
                            awaitingExportReview=false;exportReviewDeferred=true;preparedExport=null;pendingExportReview=null;
                            paused=true;finishing=false;StorageFlow.progress().dismissReview();
                            OperationStatus.update(Lang.stored("worldbinder.status.paused"),progress());
                        });
                        net.worldbinder.compat.ClientCompat.setScreen(current,pendingExportReview);
                    });
                }catch(RuntimeException exception){
                    WorldBinder.LOGGER.error("Cannot prepare committed export review",exception);
                    current.execute(()->{saving=false;awaitingExportReview=false;exportReviewDeferred=true;
                        StorageFlow.progress().fail(Lang.stored("worldbinder.status.message",net.worldbinder.validation.Finding.detail(exception)));
                        Chat.errorKey("worldbinder.chat.prepare_failed");});
                }
            });
            return false;
        }
        exportReviewApproved = false;
        exportReviewDeferred = false;
        saving = true;
        if(preparedExport==null&&captureWorldMatches(Minecraft.getInstance())){auxiliary.playerSnapshot(activeScene, Minecraft.getInstance());WorldStateCapture.capture(activeScene,Minecraft.getInstance(),true);}
        String name = activeArchiveName;
        String type = activeArchiveType;
        boolean sceneArchive = "scene".equals(type);
        BlockRecordChunkCache cacheToClean = blockStore.cache();
        WorldScene source = activeScene;
        WorldScene reviewed = preparedExport;
        preparedExport = null;
        Path target = sceneArchive
                ? WorldBinderPaths.SCENES.resolve(FileNames.archiveFileName(name, WorldBinder.config().appendTimestampToArchiveName))
                : WorldBinderPaths.newWorldFolder(name, WorldBinder.config().appendTimestampToArchiveName);

        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.storage_title"), net.worldbinder.util.Lang.stored("worldbinder.status.storage_preparing"));
        StorageFlow.progress().start(target, reviewed == null ? source : reviewed, current.player == null || current.level == null);
        openStorageProgressScreen();
        ioExecutor.execute(() -> {
            try {
                if (reviewed == null) planExport(source, target, !sceneArchive);
                WorldScene scene = reviewed == null ? copySceneForIo(source, CaptureProjectSaving::prepared) : reviewed;
                StorageFlow.progress().describe(scene);
                Minecraft client = Minecraft.getInstance();
                client.execute(() -> {
                    if(activeScene!=source)return;
                    saving = true;
                    OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.storage_title"), net.worldbinder.util.Lang.stored("worldbinder.status.storage_writing"));
                    StorageFlow.submitPrepared(library, scene, target, sceneArchive, savedPath -> {
                        rememberProject(scene,savedPath);
                        String validation = library.validationLine(savedPath);
                        client.execute(()->{
                        if(activeScene!=source)return;
                        resetActiveJob();
                        OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.saved_counts", scene.blockCount(), scene.entityCount(), validation));
                        Chat.savedArchive(scene.archiveType, scene.name, scene.blockCount(), scene.blockEntityCount(), scene.entityCount(), savedPath);
                        if (!Lang.string("worldbinder.validation.no_report").equals(validation)) {
                            Chat.infoKey("worldbinder.chat.export_validation", validation);
                            WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored("worldbinder.activity.validation_passed", validation));
                        }
                        WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored("worldbinder.activity.saved_archive", scene.name));
                        });
                        if (cacheToClean != null) {
                            cacheToClean.deleteAll();
                        }
                        if (WorldBinder.config().autoDeleteRecovery) ioExecutor.execute(() -> library.cleanupRecovery(scene));
                        if (!sceneArchive && WorldBinder.config().keepRevisions > 0) ioExecutor.execute(() -> keepNewestRevisions(scene.projectId, savedPath));
                    }, throwable -> {
                        client.execute(()->{
                        if(activeScene!=source)return;
                        saving = false;
                        paused = true;
                        finishing = false;
                        exportReviewDeferred = true;
                        OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.save_failed"));
                        Chat.errorKey("worldbinder.chat.save_failed");
                        });
                    });
                });
            } catch (RuntimeException exception) {
                Minecraft.getInstance().execute(() -> {
                    if(activeScene!=source)return;
                    saving = false;
                    paused=true;finishing=false;exportReviewDeferred=true;
                    StorageFlow.progress().fail(Lang.stored("worldbinder.status.message",net.worldbinder.validation.Finding.detail(exception)));
                    OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.save_failed"));
                    Chat.errorKey("worldbinder.chat.prepare_failed");
                });
                WorldBinder.LOGGER.error(Lang.string("worldbinder.log.storage.prepare_archive_failed"), exception);
            }
        });
        return true;
    }

    public java.util.concurrent.CompletableFuture<WorldScene> prepareAreaExport(){
        if(activeScene==null||saving)return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException(Lang.string("worldbinder.area.no_source")));
        WorldScene source=activeScene;saving=true;containerScanner.suspend();
        var future=java.util.concurrent.CompletableFuture.supplyAsync(()->copySceneForIo(source),ioExecutor);
        future.whenComplete((value,error)->Minecraft.getInstance().execute(()->{if(activeScene==source)saving=false;}));
        return future;
    }

    private void openStorageProgressScreen() {
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            return;
        }
        if (net.worldbinder.compat.ClientCompat.screen(client) instanceof net.worldbinder.ui.WorldBinderStorageProgressScreen) {
            return;
        }
        net.worldbinder.compat.ClientCompat.setScreen(client, new net.worldbinder.ui.WorldBinderStorageProgressScreen(net.worldbinder.compat.ClientCompat.screen(client)));
    }

    protected void resetActiveJob() {
        replayRefresh.clear();replayRefreshKeys.clear();stale.clear();
        clearRoute();captureLevel=null;replayWasFenced=false;
        awaitingExportReview=false;exportReviewDeferred=false;preparedExport=null;pendingExportReview=null;exportReviewApproved=false;
        activeScene = null;
        activeOrigin = null;
        selectionWork=null;selectionConfirmedBlocks=0;
        activeArchiveName = null;
        activeArchiveType = null;
        roamingCapture = false;
        finishing = false;
        paused = false;
        saving = false;
        scheduledBlocks = 0L;
        processedBlocks = 0L;
        finishStartedAtMillis = 0L;
        finishStartedProcessedBlocks = 0L;
        finishStartedQueueChunks = 0;
        clearActiveScans();
        pendingBlocks.clear();
        pendingChunkKeys.clear();
        capturedBlockPositions.clear();
        entityStore.clear();
        queuedChunkKeys.clear();
        completedChunkKeys.clear();
        partialChunkKeys.clear();
        failedChunkKeys.clear();
        blockStore.clear();

        containerCapture.clear();
        lastMemoryWarningMillis = 0L;
        lastPlayerPos = null;
        stationaryTicks = 0;
        mapDataRevision++;
    }

    private String recoveryCacheFolderFromManifest(Path recoveryFolder) {
        if (recoveryFolder == null) {
            return null;
        }
        Path manifest = recoveryFolder.resolve("worldbinder").resolve("worldbinder_manifest.json");
        if (!Files.isRegularFile(manifest)) {
            return null;
        }
        try {
            String json = Files.readString(manifest);
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\\"chunkCacheFolder\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"").matcher(json);
            return matcher.find() ? matcher.group(1) : null;
        } catch (IOException exception) {
            return null;
        }
    }

    protected void maybeApplyMemoryGuard() {
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        if (max <= 0L) {
            return;
        }
        long used = runtime.totalMemory() - runtime.freeMemory();
        double ratio = used / (double) max;
        long now = System.currentTimeMillis();
        if (largeSessionDetected() || ratio >= 0.72D) {
            compactDistantSnapshotDetails(now, ratio >= 0.86D);
        }
        if (ratio < 0.86D) {
            return;
        }
        if (now - lastMemoryWarningMillis > 10_000L) {
            lastMemoryWarningMillis = now;
            Chat.warnKey("worldbinder.chat.memory_guard", (int) (ratio * 100.0D));
        }
        if (!finishing) {
            adaptiveThrottlePercent = Math.min(adaptiveThrottlePercent, 35);
        }
    }

    private void compactDistantSnapshotDetails(long now, boolean urgent) {
        if (now - lastSnapshotCompactionMillis < (urgent ? 1500L : 5000L)) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null || liveChunkSnapshots.isEmpty()) {
            return;
        }
        lastSnapshotCompactionMillis = now;
        int playerChunkX = client.player.blockPosition().getX() >> 4;
        int playerChunkZ = client.player.blockPosition().getZ() >> 4;
        int keepRadius = urgent ? 12 : 24;
        int budget = urgent ? 2048 : 512;
        int compacted = 0;
        for (Map.Entry<Long, ChunkSnapshot> entry : liveChunkSnapshots.entrySet()) {
            if (compacted >= budget) {
                break;
            }
            ChunkSnapshot snapshot = entry.getValue();
            if (snapshot == null || !snapshot.isDone() || snapshot.colors == null || snapshot.colors.length == 0) {
                continue;
            }
            int dx = Math.abs(snapshot.chunkX - playerChunkX);
            int dz = Math.abs(snapshot.chunkZ - playerChunkZ);
            if (Math.max(dx, dz) <= keepRadius) {
                continue;
            }
            snapshot.dropDebugStateData();
            compacted++;
        }
        if (compacted > 0) {
            mapDataRevision++;
            if (urgent) {
                WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored("worldbinder.activity.compacted_snapshots", compacted));
            }
        }
    }
}
