package net.worldbinder.capture;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.client.gui.screens.Screen;
import net.worldbinder.WorldBinder;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.scene.ChunkCaptureStatus;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.selection.Selection;
import net.worldbinder.selection.SelectionManager;
import net.worldbinder.status.OperationStatus;
import net.worldbinder.status.WorldBinderActivityLog;
import net.worldbinder.storage.StorageFlow;
import net.worldbinder.util.Chat;
import net.worldbinder.util.Lang;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Map;

/** Starts, continues and switches projects, including the servers of a network and replays. */
abstract class CaptureProjectSessions extends CaptureProjectSaving {
    protected CaptureProjectSessions(SelectionManager selections, SceneLibrary library) {
        super(library);
        this.selections = selections;
    }

    protected final SelectionManager selections;
    private final java.util.Set<Long> originalChunks = new java.util.LinkedHashSet<>();
    protected boolean projectResume;
    private final Map<String,WorldScene> backendSessions=new java.util.LinkedHashMap<>();
    protected String currentBackend,currentBackendName;
    private String backendNetwork;
    protected long worldEpoch;
    protected final net.worldbinder.capture.JoinCaptureController joinCapture=new net.worldbinder.capture.JoinCaptureController();

    public boolean routingPending(){return routeReason!=null;}
    public boolean routingReady(){return frozenRoute!=null&&!saving;}
    public boolean routingFailed(){return routeFailure!=null;}
    public String routingFailure(){return routeFailure==null?"":Lang.resolve(routeFailure);}
    public void retryRouting(){if(routeFailure!=null&&!saving){routeFailure=null;routeSnapshot=null;routeDialogShown=false;}}
    public String routeReason(){return routeReason;}
    public net.worldbinder.scene.NetworkProfile networkProfile(){
        String identity=WorldIdentity.current(Minecraft.getInstance());
        return identity==null?new net.worldbinder.scene.NetworkProfile():WorldBinder.config().networkProfiles.computeIfAbsent(identity,k->new net.worldbinder.scene.NetworkProfile());
    }

    public void worldBoundary(String reason){
        worldEpoch++;
        joinCapture.boundary(reason);
        auxiliary.disconnected();containerScanner.suspend();containerCapture.clear();
        if(!isCapturing()){currentBackend=null;currentBackendName=null;backendNetwork=null;return;}
        if(activeScene.replayIdentity!=null&&!reason.equals("replay_dimension")){net.worldbinder.replay.ReplayPlayback.seek();containerScanner.suspend();containerCapture.clear();return;}
        if(routeReason==null){routeWasPaused=paused;routeReason=reason;routeSnapshot=null;frozenRoute=null;routeDialogShown=false;}
        else if(reason.equals("transfer"))routeReason=reason;
        containerScanner.suspend();containerCapture.clear();auxiliary.disconnected();
    }

    protected void routeTick(Minecraft client){
        if(routeFailure!=null)return;
        if(routeSnapshot==null&&!saving){
            OperationStatus.update(Lang.stored("worldbinder.network.saving_handoff"),progress());
            saving=true;WorldScene source=activeScene;discardInterruptedScans();
            routeSnapshot=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                var frozen=copySceneForIo(source);
                try{Path recovery=net.worldbinder.scene.RecoveryProjects.folder(WorldBinderPaths.RECOVERY_ROOT,frozen);library.saveRecoverySnapshot(frozen,recovery);rememberProject(frozen,recovery);}
                catch(IOException error){throw new java.util.concurrent.CompletionException(error);}
                return frozen;
            },ioExecutor);
        }
        if(routeSnapshot==null||!routeSnapshot.isDone())return;
        if(frozenRoute==null){
            try{frozenRoute=routeSnapshot.join();backendSessions.clear();backendSessions.put(frozenRoute.worldIdentity+"/"+frozenRoute.backendId,frozenRoute);}
            catch(RuntimeException error){saving=false;paused=true;routeFailure=Lang.stored("worldbinder.network.snapshot_failed",net.worldbinder.validation.Finding.detail(error));OperationStatus.update(routeFailure,progress());Chat.errorKey("worldbinder.network.snapshot_failed",net.worldbinder.validation.Finding.detail(error));if(!(net.worldbinder.compat.ClientCompat.screen(client) instanceof net.worldbinder.ui.WorldBinderNetworkScreen))net.worldbinder.compat.ClientCompat.setScreen(client,new net.worldbinder.ui.WorldBinderNetworkScreen(net.worldbinder.compat.ClientCompat.screen(client)));return;}
            saving=false;
        }
        if(client.level==null||client.player==null)return;
        boolean sameNetwork=java.util.Objects.equals(activeScene.worldIdentity,WorldIdentity.current(client));
        boolean local=client.getSingleplayerServer()!=null&&activeScene.replayIdentity==null;
        if(sameNetwork&&local&&!activeScene.captureSettings.multiDimension){
            paused=true;
            if(WorldIdentity.dimensionMatches(activeScene.dimension,WorldIdentity.dimension(client))){
                // A return creates a new ClientLevel even for the original dimension. Keep the
                // committed project paused, but stop treating this confirmed return as a new handoff.
                captureLevel=client.level;
                primeLoadedChunkHotCache(client);
                clearRoute();
            }
            return;
        }
        if(sameNetwork&&activeScene.captureSettings.multiDimension&&(local||networkProfile().trustDimensionChanges&&(routeReason.equals("respawn")||routeReason.equals("level")))&&!routeReason.equals("transfer")&&!routeReason.equals("manual")){
            assignBackend(activeScene.backendId,activeScene.backendName,false);return;
        }
        if(!routeDialogShown){routeDialogShown=true;if(!(net.worldbinder.compat.ClientCompat.screen(client) instanceof net.worldbinder.ui.WorldBinderNetworkScreen))net.worldbinder.compat.ClientCompat.setScreen(client,new net.worldbinder.ui.WorldBinderNetworkScreen(net.worldbinder.compat.ClientCompat.screen(client)));}
        OperationStatus.update(Lang.stored("worldbinder.network.waiting"),progress());
    }

    public boolean assignBackend(String id,String name,boolean rememberJoin){
        Minecraft client=Minecraft.getInstance();if(client.level==null||client.player==null||saving)return false;
        if(isCapturing()&&frozenRoute==null)return false;
        if(id==null||id.isBlank())id=java.util.UUID.randomUUID().toString();
        String identity=WorldIdentity.current(client);if(identity==null)return false;
        String dimension=WorldIdentity.dimension(client);
        var profile=networkProfile();var backend=profile.backends.get(id);
        if(backend==null){backend=new net.worldbinder.scene.NetworkProfile.Backend();backend.id=id;backend.name=name;profile.backends.put(id,backend);}
        if(name==null||name.isBlank())name=backend.name;
        currentBackend=id;currentBackendName=name;backendNetwork=identity;
        if(rememberJoin)profile.joinBackend=id;
        WorldBinder.config().save();
        if(!isCapturing())return true;
        if(frozenRoute==null)return false;
        WorldScene root=backendSessions.get(identity+"/"+id);
        if(root==null){
            if(backend.projectPath!=null){
                Path path=Path.of(backend.projectPath);final String backendId=id,backendLabel=name;final long requestedEpoch=worldEpoch;final WorldScene requestedSource=activeScene;
                saving=true;ioExecutor.execute(()->{try{var loaded=library.read(path);client.execute(()->{if(activeScene!=requestedSource)return;saving=false;if(requestedEpoch!=worldEpoch){routeDialogShown=false;Chat.errorKey("worldbinder.network.identity_mismatch");return;}if(!java.util.Objects.equals(loaded.worldIdentity,WorldIdentity.current(client))||!java.util.Objects.equals(loaded.backendId,backendId)){Chat.errorKey("worldbinder.network.identity_mismatch");return;}backendSessions.put(identity+"/"+backendId,loaded);assignBackend(backendId,backendLabel,rememberJoin);});}catch(Exception error){client.execute(()->{if(activeScene!=requestedSource)return;saving=false;Chat.errorKey("worldbinder.network.load_failed",net.worldbinder.validation.Finding.detail(error));});}});return true;
            }
            String projectName=activeScene.name;var policy=activeScene.captureSettings.copy();
            resetActiveJob();beginNewScene(projectName+"_"+(name==null?id.substring(0,8):name),"world",client.player.blockPosition());
            activeScene.captureSettings=policy;activeScene.backendId=id;activeScene.backendName=name;roamingCapture=true;clearRoute();
        }else{
            var empty=new WorldScene();empty.dimension=dimension;empty.originX=client.player.getBlockX();empty.originY=client.player.getBlockY();empty.originZ=client.player.getBlockZ();
            empty.minecraftVersion=root.minecraftVersion;empty.targetMinecraftVersion=root.targetMinecraftVersion;
            var next=net.worldbinder.scene.ProjectDimensions.activate(root,dimension,empty);
            boolean wasPaused=routeWasPaused;resetActiveJob();clearRoute();applyRecoveryScene(net.worldbinder.scene.RecoveryProjects.folder(WorldBinderPaths.RECOVERY_ROOT,next),next);paused=wasPaused;
        }
        captureLevel=client.level;readDimensionMetadata(activeScene,client);primeLoadedChunkHotCache(client);mapDataRevision++;
        backendSessions.clear();
        Chat.infoKey("worldbinder.network.assigned",name,dimension);return true;
    }

    public void joined(){joinCapture.joined();}
    public void branchReplay(){
        if(activeScene==null||activeScene.replayIdentity==null||saving)return;
        var playback=net.worldbinder.replay.ReplayPlayback.state();if(!playback.ready()||net.worldbinder.replay.ReplayPlayback.fenced())return;
        saving=true;WorldScene source=activeScene;containerScanner.suspend();
        java.util.concurrent.CompletableFuture.runAsync(()->{
            try{var frozen=copySceneForIo(source);library.saveRecoverySnapshot(frozen,net.worldbinder.scene.RecoveryProjects.folder(WorldBinderPaths.RECOVERY_ROOT,frozen));}
            catch(IOException error){throw new java.util.concurrent.CompletionException(error);}
        },ioExecutor).whenComplete((ignored,error)->Minecraft.getInstance().execute(()->{
            saving=false;if(activeScene!=source)return;if(error!=null){Chat.errorKey("worldbinder.network.snapshot_failed",net.worldbinder.validation.Finding.detail(error));return;}
            String name=source.name+"_"+playback.millis()/1000;resetActiveJob();startRoamingCapture(name);
        }));
    }

    public void startRoamingCapture(String requestedName) {
        Minecraft client = Minecraft.getInstance();
        var replay=net.worldbinder.replay.ReplayPlayback.poll();
        if(replay.present()&&!replay.ready()){Chat.errorKey("worldbinder.replay.not_ready");return;}
        if (client.level == null || client.player == null) {
            Chat.errorKey("worldbinder.chat.no_world_loaded");
            return;
        }
        if (isCapturing()) {
            Chat.warnKey("worldbinder.chat.capture_running");
            return;
        }

        beginNewScene(requestedName, "world", client.player.blockPosition());
        roamingCapture = true;
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.title"), net.worldbinder.util.Lang.stored("worldbinder.status.download_running"));
        Chat.infoKey("worldbinder.chat.world_download_started", activeArchiveName, WorldBinder.config().performancePreset.label(), WorldBinder.config().roamingRadiusChunks, WorldBinder.config().targetFps);
        WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored("worldbinder.activity.started_download", activeArchiveName));
        if (multiplayerSafetyActive()) {
            Chat.infoKey("worldbinder.chat.server_safety_active");
        }
        primeLoadedChunkHotCache(client);
        captureNearbyEntities(client, true);
    }

    public void cancelActiveCapture() {
        if (!isCapturing() || saving) {
            return;
        }
        joinCapture.manualStop(Minecraft.getInstance());
        StorageFlow.progress().dismissReview();
        resetActiveJob();
        OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.capture_cancelled"));
        Chat.warnKey("worldbinder.chat.capture_cancelled");
        WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored("worldbinder.activity.capture_cancelled"));
    }

    protected void startSelectionCapture(String requestedName, String archiveType) {
        Minecraft client = Minecraft.getInstance();
        var replay=net.worldbinder.replay.ReplayPlayback.poll();
        if(replay.present()&&!replay.ready()){Chat.errorKey("worldbinder.replay.not_ready");return;}
        if (client.level == null || client.player == null) {
            Chat.errorKey("worldbinder.chat.no_world_loaded");
            return;
        }
        if (isCapturing()) {
            Chat.warnKey("worldbinder.chat.capture_running_finish_first");
            return;
        }
        if (!selections.hasCompleteSelection()) {
            Chat.warnKey("worldbinder.chat.selection_missing_or_world_download");
            return;
        }

        Selection selection = selections.getSelection();
        net.worldbinder.selection.CaptureBounds requested;
        try{requested=net.worldbinder.selection.CaptureBounds.of(selection);}catch(RuntimeException error){Chat.errorKey("worldbinder.area.invalid");return;}
        if(requested.minY()<client.level.getMinY()||requested.maxY()>=client.level.getMaxY()){Chat.errorKey("worldbinder.selection.height_range",client.level.getMinY(),client.level.getMaxY()-1);return;}
        BlockPos min = selection.min();
        BlockPos max = selection.max();
        beginNewScene(requestedName, archiveType, min);
        activeScene.sizeX = max.getX() - min.getX() + 1;
        activeScene.sizeY = max.getY() - min.getY() + 1;
        activeScene.sizeZ = max.getZ() - min.getZ() + 1;

        activeScene.selectionBounds=requested;
        activeScene.captureSettings.multiDimension=false;
        selectionWork=new SelectionWork(activeScene.selectionBounds);selectionConfirmedBlocks=0;
        scheduledBlocks=selectionWork.bounds.volume();
        finishing = true;
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.title"), net.worldbinder.util.Lang.stored("worldbinder.status.capturing_selection"));
        Chat.infoKey("worldbinder.chat.position_archive_queued", scheduledBlocks);
    }

    private void beginNewScene(String requestedName, String archiveType, BlockPos origin) {
        Minecraft client = Minecraft.getInstance();
        activeArchiveName = requestedName == null || requestedName.isBlank() ? WorldBinder.config().defaultArchiveName : requestedName.trim();
        activeArchiveType = archiveType;
        activeOrigin = origin.immutable();
        activeScene = new WorldScene();
        activeScene.captureSettings=WorldBinder.config().captureDefaults.copy();
        if(activeScene.captureSettings.liveEntityFilters)activeScene.storageNotes.add(Lang.stored("worldbinder.capture_profile.history"));
        containerScanner=new ContainerScanner();
        selectionWork=null;selectionConfirmedBlocks=0;

        activeScene.name = activeArchiveName;
        activeScene.minecraftVersion = net.minecraft.SharedConstants.getCurrentVersion().name();
        activeScene.archiveType = archiveType;
        activeScene.dimension = WorldIdentity.dimension(client);
        activeScene.worldIdentity = WorldIdentity.current(client);
        if(!java.util.Objects.equals(backendNetwork,activeScene.worldIdentity)){
            currentBackend=null;currentBackendName=null;backendNetwork=activeScene.worldIdentity;
        }
        if(currentBackend==null){currentBackend=java.util.UUID.randomUUID().toString();currentBackendName=activeArchiveName;}
        activeScene.backendId=currentBackend;activeScene.backendName=currentBackendName;
        captureLevel=client.level;readDimensionMetadata(activeScene,client);net.worldbinder.replay.ReplayPlayback.bind(activeScene);
        if(WorldBinder.config().includeServerResourcePack)net.worldbinder.scene.ServerResourcePackLocator.findActiveServerPack().ifPresent(path->{
            activeScene.resourcePackSource=path.toString();activeScene.resourcePackExpected=true;
        });
        activeScene.includesBlockEntityNbt = WorldBinder.config().captureBlockEntities;
        activeScene.includesEntityNbt = WorldBinder.config().captureEntities;
        activeScene.includesMapData = WorldBinder.config().exportMaps;
        activeScene.includesAdvancements = WorldBinder.config().exportAdvancements;
        activeScene.includesStats = WorldBinder.config().exportStats;
        activeScene.targetMinecraftVersion = net.worldbinder.version.TargetMinecraftVersion.normalize(WorldBinder.config().targetMinecraftVersion);
        activeScene.targetGenerationProfile = net.worldbinder.version.TargetMinecraftVersion.profileLabel(activeScene.targetMinecraftVersion);
        activeScene.gameRulesNbt = readGameRulesNbt(client);
        activeScene.originX = activeOrigin.getX();
        activeScene.originY = activeOrigin.getY();
        activeScene.originZ = activeOrigin.getZ();
        updatePlayerSpawn(client.player);
        activeScene.sizeX = 0;
        activeScene.sizeY = 0;
        activeScene.sizeZ = 0;
        pendingBlocks.clear();
        pendingChunkKeys.clear();
        capturedBlockPositions.clear();
        entityStore.clear();
        queuedChunkKeys.clear();
        completedChunkKeys.clear();
        partialChunkKeys.clear();
        liveChunkSnapshots.clear();
        blockStore.clear();

        containerCapture.clear();
        failedChunkKeys.clear();
        observedLoadedChunkAges.clear();
        queueSkippedUnloaded = 0L;
        queueSkippedFarAway = 0L;
        queuePacketEnqueued = 0L;
        queueLoadedViewEnqueued = 0L;
        lastRecoverySaveMillis = 0L;
        recoverySaveRunning = false;
        lastMemoryWarningMillis = 0L;
        adaptiveThrottlePercent = 100;
        serverSafetyWarningSent = false;
        lastPlayerPos = null;
        stationaryTicks = 0;
        mapDataRevision = 0L;
        lastInteractedBlockEntityPos = null;
        lastInteractedEntity = null;
        scheduledBlocks = 0L;
        processedBlocks = 0L;
        roamingCapture = false;
        finishing = false;
        paused = false;
        saving = false;
        clearActiveScans();
        originalChunks.clear();
        projectResume = false;
        activeScene.chunkCacheFolder = blockStore.start(activeArchiveName);
        if(activeScene.replayIdentity!=null)auxiliary.attachMaps(activeScene);
        auxiliary.playerSnapshot(activeScene, client);WorldStateCapture.capture(activeScene,client,true);
        if (activeScene.replayIdentity==null&&client.getConnection() != null && WorldBinder.config().exportStats)
            client.getConnection().send(new net.minecraft.network.protocol.game.ServerboundClientCommandPacket(
                    net.minecraft.network.protocol.game.ServerboundClientCommandPacket.Action.REQUEST_STATS));
    }

    public void startAutoCapture(String name,net.worldbinder.scene.CaptureSettings settings){
        startRoamingCapture(name);if(activeScene!=null&&settings!=null)activeScene.captureSettings=settings.copy();
    }

    private String readGameRulesNbt(Minecraft client) {
        if(net.worldbinder.replay.ReplayPlayback.state().present())return null;
        if (!WorldBinder.config().exportGameRules) {
            return null;
        }
        String override = WorldBinder.config().gameRulesOverride;
        if (override == null || override.isBlank()) {
            return null;
        }
        CompoundTag rules = new CompoundTag();
        for (String entry : override.split("[;\n]")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int sep = trimmed.indexOf('=');
            if (sep <= 0 || sep >= trimmed.length() - 1) {
                sep = trimmed.indexOf(':');
            }
            if (sep <= 0 || sep >= trimmed.length() - 1) {
                continue;
            }
            rules.putString(trimmed.substring(0, sep).trim(), trimmed.substring(sep + 1).trim());
        }
        return rules.isEmpty() ? null : rules.toString();
    }

    protected void maybeWarnServerSafety(Minecraft client) {
        if (serverSafetyWarningSent || !WorldBinder.config().serverSafetyMode || !net.worldbinder.compat.ClientCompat.multiplayer(client)) {
            return;
        }
        serverSafetyWarningSent = true;
        if (WorldBinder.config().roamingRadiusChunks >= 12) {
            Chat.warnKey("worldbinder.chat.server_safety_large_radius");
        } else {
            Chat.infoKey("worldbinder.chat.server_safety_active");
        }
    }

    protected void processSelection(Minecraft client) {
        int limit=Math.min(4096,adaptiveBlockLimit(client)),checks=0;
        long deadline=System.nanoTime()+Math.max(1,Math.min(5,adaptiveTickBudgetMillis(client)))*1_000_000L;
        for(int count=0;count<limit&&System.nanoTime()<deadline;){
            if(selectionConfirmedBlocks>=selectionWork.bounds.volume())return;
            if(selectionWork.tile==null){
                if(++checks>32)return;
                var tile=selectionWork.nextTile();int cx=tile.minX()>>4,cz=tile.minZ()>>4;
                var previous=activeScene.chunkSnapshots.get(cx+","+cz);
                long key=ChunkPos.pack(cx,cz);
                if(failedChunkKeys.contains(key))continue;
                if(previous!=null&&!queuedChunkKeys.contains(key)&&net.worldbinder.selection.RecordedCoverage.knownVolume(activeScene,tile)==tile.volume())continue;
                if(!isClientChunkLoaded(client,cx,cz)||tile.minY()<client.level.getMinY()||tile.maxY()>=client.level.getMaxY())continue;
                var chunk=client.level.getChunk(cx,cz);var snapshot=new ChunkSnapshot(cx,cz);
                snapshot.captureMinY=tile.minY();snapshot.captureMaxY=tile.maxY();snapshot.captureBox=tile.array();snapshot.relightRequired=true;snapshot.markScanning();
                blockStore.discard(key);liveChunkSnapshots.put(key,snapshot);
                activeScene.pendingChunks.put(cx+","+cz,snapshot);partialChunkKeys.add(key);
                selectionWork.start(tile,chunk,snapshot);mapDataRevision++;
            }
            var tile=selectionWork.tile;long key=ChunkPos.pack(tile.minX()>>4,tile.minZ()>>4);
            if(!isClientChunkLoaded(client,tile.minX()>>4,tile.minZ()>>4)||client.level.getChunk(tile.minX()>>4,tile.minZ()>>4)!=selectionWork.source){
                blockStore.discard(key);selectionWork.snapshot.markPartial();selectionWork.clear();processedBlocks=selectionConfirmedBlocks;continue;
            }
            captureBlockIntoSnapshot(client,selectionWork.source,selectionWork.position(),selectionWork.snapshot);
            selectionWork.block++;count++;processedBlocks=selectionConfirmedBlocks+selectionWork.block;
            if(selectionWork.block==tile.volume()){
                var snapshot=selectionWork.snapshot;
                completeChunkAfterBlockScan(key,snapshot,selectionWork.source);
                if(snapshot.isDone()){selectionConfirmedBlocks+=tile.volume();partialChunkKeys.remove(key);queuedChunkKeys.remove(key);}
                selectionWork.clear();processedBlocks=selectionConfirmedBlocks;
            }
        }
    }

    public void continueRecovery(Path recoveryFolder) {
        continueProject(recoveryFolder,null);
    }

    protected void continueProject(Path recoveryFolder,String expectedBackend) {
        Minecraft client = Minecraft.getInstance();
        long requestedEpoch=worldEpoch;
        if (client.level == null || client.player == null) {
            Chat.errorKey("worldbinder.chat.recovery_join_world");
            return;
        }
        if (isCapturing()) {
            Chat.warnKey("worldbinder.chat.recovery_active_capture");
            return;
        }
        if (!Files.exists(recoveryFolder)) {
            Chat.warnKey("worldbinder.chat.recovery_invalid_folder");
            return;
        }
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_title"), net.worldbinder.util.Lang.stored("worldbinder.status.recovery_loading_async"));
        Chat.infoKey("worldbinder.chat.recovery_loading_background");
        ioExecutor.execute(() -> {
            try {
                WorldScene scene = library.read(recoveryFolder);
                Minecraft.getInstance().execute(() -> {
                    if(requestedEpoch!=worldEpoch||expectedBackend!=null&&!expectedBackend.equals(scene.backendId)){OperationStatus.finish(Lang.stored("worldbinder.network.identity_mismatch"));Chat.errorKey("worldbinder.network.identity_mismatch");return;}
                    prepareProjectScene(recoveryFolder, scene);
                });
            } catch (Exception exception) {
                Minecraft.getInstance().execute(() -> {
                    OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_load_failed"));
                    Chat.errorKey("worldbinder.chat.recovery_continue_failed");
                });
                WorldBinder.LOGGER.warn(Lang.string("worldbinder.log.recovery.continue_failed"), exception);
            }
        });
    }

    private void prepareProjectScene(Path folder, WorldScene scene) {
        Minecraft client = Minecraft.getInstance();
        if (scene.worldIdentity == null && client.level != null) {
            Screen parent = net.worldbinder.compat.ClientCompat.screen(client);
            net.worldbinder.compat.ClientCompat.setScreen(client, new net.minecraft.client.gui.screens.ConfirmScreen(accepted -> {
                net.worldbinder.compat.ClientCompat.setScreen(client, parent);
                if (accepted) {
                    scene.worldIdentity = WorldIdentity.current(client);
                    scene.dimension = WorldIdentity.dimension(client);
                    scene.storageNotes.add(net.worldbinder.util.Lang.stored("worldbinder.project.legacy_bound"));
                    applyRecoveryScene(folder, scene);
                }
            }, Lang.text("worldbinder.project.bind_title"), Lang.text("worldbinder.project.bind_message")));
        } else {
            if(scene.backendId!=null&&java.util.Objects.equals(scene.worldIdentity,WorldIdentity.current(client))){currentBackend=scene.backendId;currentBackendName=scene.backendName;backendNetwork=scene.worldIdentity;}
            WorldScene selected=scene;
            if(scene.captureSettings.multiDimension&&net.worldbinder.scene.ProjectDimensions.find(scene,WorldIdentity.dimension(client))!=null)
                selected=net.worldbinder.scene.ProjectDimensions.activate(scene,WorldIdentity.dimension(client),null);
            applyRecoveryScene(folder, selected);
        }
    }

    private void applyRecoveryScene(Path recoveryFolder, WorldScene scene) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_load_cancelled"));
            Chat.errorKey("worldbinder.chat.recovery_join_world");
            return;
        }
        if (isCapturing()) {
            OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_load_cancelled"));
            Chat.warnKey("worldbinder.chat.recovery_active_capture");
            return;
        }
        if (scene == null) {
            OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_load_failed"));
            Chat.errorKey("worldbinder.chat.recovery_file_read_failed");
            return;
        }

        String currentIdentity = WorldIdentity.current(client);
        if (scene.worldIdentity == null || !java.util.Objects.equals(scene.worldIdentity, currentIdentity)
                || !WorldIdentity.dimensionMatches(scene.dimension, WorldIdentity.dimension(client))) {
            OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.project.wrong_world"));
            Chat.errorKey("worldbinder.project.wrong_world");
            return;
        }
        originalChunks.clear();
        if(scene.backendId==null){scene.backendId=java.util.UUID.randomUUID().toString();scene.backendName=scene.name;}
        if(!library.isRecovery(recoveryFolder))net.worldbinder.scene.ProjectDimensions.all(scene).forEach(s->s.recordedChunkChanges.clear());
        currentBackend=scene.backendId;currentBackendName=scene.backendName;backendNetwork=scene.worldIdentity;
        originalChunks.addAll(net.worldbinder.scene.BlockList.of(scene.blocks).chunkKeys(scene.originX,scene.originZ));
        scene.chunkSnapshots.values().stream().filter(ChunkSnapshot::isDone)
                .forEach(s -> originalChunks.add(ChunkPos.pack(s.chunkX, s.chunkZ)));
        projectResume = true;
        scene.revision++;

        pendingBlocks.clear();
        pendingChunkKeys.clear();
        capturedBlockPositions.clear();
        entityStore.clear();
        queuedChunkKeys.clear();
        completedChunkKeys.clear();
        partialChunkKeys.clear();
        failedChunkKeys.clear();
        observedLoadedChunkAges.clear();
        queueSkippedUnloaded = 0L;
        queueSkippedFarAway = 0L;
        queuePacketEnqueued = 0L;
        queueLoadedViewEnqueued = 0L;
        activeScanChunkKeys.clear();
        liveChunkSnapshots.clear();
        blockStore.clear();

        containerCapture.clear();
        clearActiveScans();

        scene.chunkCacheFolder = null;
        activeScene = scene;
        if(scene.replayIdentity!=null)net.worldbinder.replay.ReplayPlayback.startContext();
        captureLevel=client.level;readDimensionMetadata(scene,client);
        containerScanner=new ContainerScanner();
        activeArchiveName = scene.name == null || scene.name.isBlank()
                ? recoveryFolder.getFileName().toString().replaceFirst("^_recovery_", "")
                : scene.name;
        scene.chunkCacheFolder = blockStore.resume(scene,
                activeArchiveName == null ? "recovery" : activeArchiveName);
        activeArchiveType = scene.archiveType == null || scene.archiveType.isBlank() ? "world" : scene.archiveType;
        activeOrigin = new BlockPos(scene.originX, scene.originY, scene.originZ);
        roamingCapture = true;
        finishing = false;
        selectionWork=scene.selectionBounds==null?null:new SelectionWork(scene.selectionBounds);
        if(selectionWork!=null){roamingCapture=false;finishing=true;selectionConfirmedBlocks=net.worldbinder.selection.RecordedCoverage.knownVolume(scene,scene.selectionBounds);}
        paused = false;
        saving = false;
        scheduledBlocks = scene.blockCount();
        processedBlocks = scene.blockCount();
        if(selectionWork!=null){scheduledBlocks=selectionWork.bounds.volume();processedBlocks=selectionConfirmedBlocks;}
        lastRecoverySaveMillis = 0L;
        recoverySaveRunning = false;

        if (scene.chunkSnapshots != null) {
            for (ChunkSnapshot snapshot : scene.chunkSnapshots.values()) {
                if (snapshot == null) continue;
                snapshot.dropDebugStateData();
                long key = ChunkPos.pack(snapshot.chunkX, snapshot.chunkZ);
                liveChunkSnapshots.put(key, snapshot);
                ChunkCaptureStatus status = snapshot.effectiveStatus();
                if (status == ChunkCaptureStatus.DONE) {
                    completedChunkKeys.add(key);
                } else if (status == ChunkCaptureStatus.FAILED) {
                    failedChunkKeys.add(key);
                } else {
                    snapshot.markRecovery();
                    partialChunkKeys.add(key);
                    if (selectionWork==null && queuedChunkKeys.add(key)) {
                        pendingChunkKeys.add(key);
                    }
                }
            }
        }
        stale.clear();
        if(roamingCapture)for(long key:completedChunkKeys)stale.check(key);
        if (scene.pendingChunks != null) for (ChunkSnapshot pending : scene.pendingChunks.values()) {
            long key = ChunkPos.pack(pending.chunkX, pending.chunkZ);
            completedChunkKeys.remove(key);
            liveChunkSnapshots.put(key, pending);
            if (selectionWork==null && queuedChunkKeys.add(key)) pendingChunkKeys.add(key);
            if(selectionWork!=null){
                var bounds=selectionWork.bounds;
                if(pending.chunkX>=(bounds.minX()>>4)&&pending.chunkX<=(bounds.maxX()>>4)&&pending.chunkZ>=(bounds.minZ()>>4)&&pending.chunkZ<=(bounds.maxZ()>>4)){
                    long index=((long)pending.chunkZ-(bounds.minZ()>>4))*((long)(bounds.maxX()>>4)-(bounds.minX()>>4)+1)+pending.chunkX-(bounds.minX()>>4);
                    if(queuedChunkKeys.add(key))selectionConfirmedBlocks-=net.worldbinder.selection.RecordedCoverage.knownVolume(scene,bounds.chunk(index));
                }
            }
        }
        if(selectionWork!=null)processedBlocks=selectionConfirmedBlocks;
        mapDataRevision++;
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_title"), net.worldbinder.util.Lang.stored("worldbinder.status.recovery_loaded"));
        Chat.warnKey("worldbinder.chat.recovery_loaded", activeArchiveName);
        if (largeSessionDetected()) {
            Chat.warnKey("worldbinder.chat.recovery_large_session");
        }
        WorldBinderActivityLog.add(net.worldbinder.util.Lang.stored("worldbinder.activity.recovery_continued", activeArchiveName));
    }
}
