package net.worldbinder.capture;

import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.client.gui.screens.Screen;
import net.worldbinder.WorldBinder;
import net.worldbinder.scene.BlockRecord;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.util.BlockStateStrings;
import net.worldbinder.util.Lang;

/** Turns what the client receives and touches into recorded data: containers, entities, maps, light and changed blocks. */
abstract class CaptureObservations extends CaptureState {
    protected final AuxiliaryCapture auxiliary = new AuxiliaryCapture();
    protected final ContainerCapture containerCapture = new ContainerCapture();
    protected ContainerScanner containerScanner=new ContainerScanner();
    public String scannerStatus(){return containerScanner.status();}
    public boolean scannerEnabled(){return containerScanner.enabled();}
    public int scannerRetries(){return containerScanner.retries();}
    public void toggleScanner(){containerScanner.toggle();}
    public void rescanContainers(){containerScanner.rescan();}
    public void resumeScanner(){containerScanner.resume();}
    public void onManualContainerInput(){containerScanner.manual();}
    protected BlockPos lastInteractedBlockEntityPos;
    protected Entity lastInteractedEntity;
    protected final java.util.ArrayDeque<Long> replayRefresh=new java.util.ArrayDeque<>();
    protected final java.util.Set<Long> replayRefreshKeys=new java.util.HashSet<>();
    protected final StaleChunks stale=new StaleChunks();
    private int staleCount;
    private long staleCountRevision=-1;
    /** A block of the loaded world was replaced, by another player, the server or the player. */
    public void onBlockChanged(BlockPos pos,net.minecraft.world.level.block.state.BlockState before,net.minecraft.world.level.block.state.BlockState after){
        if(StaleChunks.significant(before,after))onContentChanged(pos);
    }

    public void onContentChanged(BlockPos pos){
        if(activeScene==null||activeScene.replayIdentity!=null||!captureWorldMatches(Minecraft.getInstance()))return;
        if(activeScene.selectionBounds!=null&&!activeScene.selectionBounds.contains(pos.getX(),pos.getY(),pos.getZ()))return;
        int x=pos.getX()>>4,z=pos.getZ()>>4;
        if(stale.mark(activeScene,liveChunkSnapshots.get(ChunkPos.pack(x,z)),x,z,System.currentTimeMillis()))mapDataRevision++;
    }

    /** Recorded chunks whose blocks changed afterwards. */
    public int staleChunks(){
        if(staleCountRevision!=mapDataRevision){staleCountRevision=mapDataRevision;staleCount=StaleChunks.count(activeScene);}
        return staleCount;
    }

    public boolean rescanStaleChunks(){
        if(!isRoamingCapture()||saving||finishing||paused||staleChunks()==0)return false;
        stale.requestRescan();return true;
    }

    protected void tickStaleChunks(Minecraft client){
        if(activeScene.replayIdentity!=null||!roamingCapture)return;
        long now=System.currentTimeMillis();
        java.util.function.LongFunction<net.minecraft.world.level.chunk.LevelChunk> loaded=key->net.worldbinder.compat.ReceivedChunks.chunk(client.level,ChunkPos.getX(key),ChunkPos.getZ(key));
        if(stale.check(activeScene,loaded,now))mapDataRevision++;
        if(paused||finishing)return;
        Long key=stale.nextRescan(activeScene,WorldBinder.config().autoRescanStaleChunks,k->loaded.apply(k)!=null,now);
        if(key!=null&&!activeScanChunkKeys.contains(key))captureLoadedChunkHot(client,ChunkPos.getX(key),ChunkPos.getZ(key),key,"stale",true);
    }

    /** A chunk packet replaced the blocks at once; recorded chunks are compared on the next ticks. */
    public void onChunkReceived(int x,int z){
        onReplayBlockChange(x,z);
        if(activeScene!=null&&activeScene.replayIdentity==null&&completedChunkKeys.contains(ChunkPos.pack(x,z)))stale.check(ChunkPos.pack(x,z));
    }

    public void onReplayBlockChange(int x,int z){
        if(activeScene!=null&&activeScene.replayIdentity!=null&&!captureInputPaused()){
            long key=ChunkPos.pack(x,z);if(!activeScene.chunkSnapshots.containsKey(x+","+z)&&!activeScanChunkKeys.contains(key))return;if(replayRefreshKeys.add(key))replayRefresh.addLast(key);
        }
    }

    public void cacheEntityHot(Entity entity) {
        if (!isCapturing()) {
            return;
        }
        entityStore.cacheHot(entity, activeOrigin, activeScene, liveChunkSnapshots, captureInputPaused());
    }

    public void onEntityLoaded(Entity entity) {
        cacheEntityHot(entity);
    }

    public void onEntityRemoved(Entity entity) {
        cacheEntityHot(entity);
    }

    public void onInteractBlock(BlockHitResult hitResult) {
        if(net.worldbinder.replay.ReplayPlayback.state().present())return;
        containerScanner.manual();
        if (!isCapturing() || hitResult == null || captureInputPaused()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return;
        }
        BlockPos pos = hitResult.getBlockPos();
        containerCapture.target(pos);
        lastInteractedBlockEntityPos = pos.immutable();
        lastInteractedEntity = null;
        cacheBlockEntityHot(client, pos);
    }

    public void onInteractEntity(Entity entity) {
        if(net.worldbinder.replay.ReplayPlayback.state().present())return;
        containerScanner.manual();
        if (!isCapturing() || entity == null || captureInputPaused() || activeScene.captureSettings.excludes(entity)) {
            return;
        }
        containerCapture.target(entity);
        lastInteractedEntity = entity;
        lastInteractedBlockEntityPos = null;
        cacheEntityHot(entity);
    }

    public void onMapStateObserved(Object mapIdComponent) {
        if (!isCapturing() || activeScene == null || mapIdComponent == null || !WorldBinder.config().exportMaps || captureInputPaused()) {
            return;
        }
        Integer id = extractMapId(mapIdComponent);
        if (id != null && !activeScene.mapIds.contains(id)) {
            activeScene.mapIds.add(id);
            activeScene.includesMapData = true;
            activeScene.storageNotes.add(net.worldbinder.util.Lang.stored("worldbinder.capture.map_observed", id));
        }
    }

    public void onContainerScreenClosed(Screen screen) {
        containerScanner.screenClosed();
        containerCapture.clear();
        lastInteractedBlockEntityPos = null;
        lastInteractedEntity = null;
    }

    public void onContainerOpened(int id) {
        if (isCapturing() && !captureInputPaused()) {containerCapture.opened(activeScene,Minecraft.getInstance(), id);
            if(activeScene.captureSettings.manualContainerMerge)containerScanner.manual();
            if(containerCapture.attached(id))containerScanner.opened(id);else containerScanner.suspend();}
    }

    public void onContainerContent(net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket packet) {
        if (isCapturing() && !captureInputPaused()) {containerCapture.content(activeScene, Minecraft.getInstance(), packet.containerId(), packet.stateId(), packet.items());
            if(containerCapture.verified(packet.containerId()))containerScanner.verified(packet.containerId());}
    }

    public void onContainerSlot(net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket packet) {
        if (isCapturing() && !captureInputPaused()) {
            containerCapture.slot(activeScene, Minecraft.getInstance(), packet.getContainerId(), packet.getStateId(), packet.getSlot(), packet.getItem());
            if(containerCapture.verified(packet.getContainerId()))containerScanner.verified(packet.getContainerId());
        }
    }

    public void onContainerData(net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket packet) {
        if (isCapturing() && !captureInputPaused()) containerCapture.data(activeScene, Minecraft.getInstance(), packet.getContainerId(), packet.getId(), packet.getValue());
    }

    public void onMountOpened(net.minecraft.network.protocol.game.ClientboundMountScreenOpenPacket packet) {
        var client = Minecraft.getInstance();
        if (!isCapturing() || captureInputPaused() || client.level == null) return;
        Entity mount = client.level.getEntity(packet.getEntityId());
        if (mount == null || activeScene.captureSettings.excludes(mount)) return;
        containerScanner.manual();
        containerCapture.openedMount(activeScene, client, packet.getContainerId(), mount);
        cacheEntityHot(mount);
    }

    public void onMerchantOffers(net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket packet) {
        if (isCapturing() && !captureInputPaused()) containerCapture.trades(activeScene, Minecraft.getInstance(), packet);
    }

    public int containerKnownSlots(){return isCapturing()&&captureWorldMatches(Minecraft.getInstance())?containerCapture.knownSlots():0;}
    public int containerTotalSlots(){return isCapturing()&&captureWorldMatches(Minecraft.getInstance())?containerCapture.totalSlots():0;}
    public boolean mergeContainer(net.worldbinder.scene.ContainerMerging.Strategy choice,boolean projectDefault){
        if(!isCapturing()||saving||!captureWorldMatches(Minecraft.getInstance()))return false;
        containerScanner.manual();return containerCapture.apply(activeScene,Minecraft.getInstance(),choice,projectDefault);
    }

    public void onMapPacket(net.minecraft.network.protocol.game.ClientboundMapItemDataPacket packet) {
        auxiliary.map(isCapturing() && !captureInputPaused() ? activeScene : null, Minecraft.getInstance(), packet);
    }

    public void onStatsPacket(net.minecraft.network.protocol.game.ClientboundAwardStatsPacket packet) {
        auxiliary.stats(isCapturing() && !captureInputPaused() ? activeScene : null, Minecraft.getInstance(), packet);
    }

    public void onAdvancementsPacket(net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket packet) {
        auxiliary.advancements(isCapturing() && !captureInputPaused() ? activeScene : null, Minecraft.getInstance(), packet);
    }

    public void onLightPacket(int x, int z, net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData data) {
        auxiliary.light(Minecraft.getInstance(), x, z, data);
    }

    @Override protected void captureChunkExtras(net.minecraft.world.level.chunk.LevelChunk chunk, ChunkSnapshot snapshot) {
        auxiliary.sections(Minecraft.getInstance(), chunk, snapshot);
        if(roamingCapture&&activeScene.replayIdentity==null)snapshot.fingerprint=StaleChunks.fingerprint(chunk);
    }

    private Integer extractMapId(Object component) {
        for (String methodName : new String[]{"id", "getId"}) {
            try {
                Object value = component.getClass().getMethod(methodName).invoke(component);
                if (value instanceof Number number) return number.intValue();
            } catch (Throwable ignored) {}
        }
        try {
            java.lang.reflect.Field field = component.getClass().getDeclaredField("id");
            field.setAccessible(true);
            Object value = field.get(component);
            if (value instanceof Number number) return number.intValue();
        } catch (Throwable ignored) {}
        return null;
    }

    private void cacheBlockEntityHot(Minecraft client, BlockPos pos) {
        if (activeScene == null || client.level == null || pos == null) {
            return;
        }
        if(activeScene.selectionBounds!=null)return; // Bounded scans commit their block entities with the corresponding tile.
        BlockEntity blockEntity = client.level.getBlockEntity(pos);
        if (blockEntity == null) {
            return;
        }
        long key=ChunkPos.pack(pos.getX()>>4,pos.getZ()>>4);
        ChunkSnapshot snapshot = liveChunkSnapshots.compute(key, (ignored,current) -> detachedMetadataSnapshot(current,activeScene.chunkSnapshots.get((pos.getX()>>4)+","+(pos.getZ()>>4)),pos.getX()>>4,pos.getZ()>>4));
        snapshot.markScanned(true, true);
        try {
            CompoundTag nbt = net.worldbinder.compat.NbtCompat.saveWithFullMetadata(blockEntity, client.level.registryAccess());
            String stateString = BlockStateStrings.toCommandString(client.level.getBlockState(pos));
            appendBlockRecord(pos, new BlockRecord(
                    pos.getX() - activeOrigin.getX(),
                    pos.getY() - activeOrigin.getY(),
                    pos.getZ() - activeOrigin.getZ(),
                    stateString,
                    true,
                    nbt.toString()
            ));
            activeScene.storageNotes.add(net.worldbinder.util.Lang.stored("worldbinder.capture.container_refreshed", pos.toShortString()));
        } catch (Throwable throwable) {
            snapshot.markError(net.worldbinder.util.Lang.stored("worldbinder.capture.interacted_block_entity_failed", pos.toShortString()));
            failedChunkKeys.add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
            mapDataRevision++;
            WorldBinder.LOGGER.warn(Lang.string("worldbinder.log.capture.hot_block_entity_failed", pos), throwable);
        }
    }

    /** Metadata failures belong to the live update; they must not invalidate the last committed revision. */
    static ChunkSnapshot detachedMetadataSnapshot(ChunkSnapshot live,ChunkSnapshot committed,int x,int z){
        return live==null?new ChunkSnapshot(x,z):live==committed?live.copy():live;
    }

    protected void readDimensionMetadata(WorldScene scene,Minecraft client){
        if(client.level==null)return;
        scene.dimensionMinY=client.level.getMinY();scene.dimensionHeight=client.level.getHeight();
        try{
            var holder=client.level.dimensionTypeRegistration();
            scene.dimensionType=holder.unwrapKey().map(k->k.identifier().toString()).orElse(null);
            var ops=client.level.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
            scene.dimensionTypeNbt=net.minecraft.world.level.dimension.DimensionType.DIRECT_CODEC.encodeStart(ops,holder.value()).result().map(Object::toString).orElse(null);
        }catch(RuntimeException error){WorldBinder.LOGGER.debug("Received dimension type could not be encoded",error);}
    }

    protected void updatePlayerSpawn(Player player) {
        if (activeScene == null || player == null || !captureWorldMatches(Minecraft.getInstance())) {
            return;
        }
        activeScene.hasPlayerSpawn = true;
        activeScene.playerSpawnX = player.getX();
        activeScene.playerSpawnY = player.getY();
        activeScene.playerSpawnZ = player.getZ();
        activeScene.playerSpawnYaw = player.getYRot();
        activeScene.playerSpawnPitch = player.getXRot();
    }

    protected void captureNearbyEntities(Minecraft client, boolean wide) {
        if(!captureWorldMatches(client))return;
        entityStore.captureNearby(client, wide, roamingCapture, activeScene, activeOrigin,
                liveChunkSnapshots, captureInputPaused());
    }

    @Override public void queueChunkForRescan(int x,int z){
        if(selectionWork==null){super.queueChunkForRescan(x,z);return;}
        if(saving||!projectMatchesCurrentWorld())return;
        var bounds=selectionWork.bounds;
        if(x<(bounds.minX()>>4)||x>(bounds.maxX()>>4)||z<(bounds.minZ()>>4)||z>(bounds.maxZ()>>4))return;
        long index=((long)z-(bounds.minZ()>>4))*((long)(bounds.maxX()>>4)-(bounds.minX()>>4)+1)+x-(bounds.minX()>>4);
        var tile=bounds.chunk(index);long key=ChunkPos.pack(x,z);
        if(queuedChunkKeys.add(key))selectionConfirmedBlocks-=net.worldbinder.selection.RecordedCoverage.knownVolume(activeScene,tile);
        if(selectionWork.tile!=null&&(selectionWork.tile.minX()>>4)==x&&(selectionWork.tile.minZ()>>4)==z){blockStore.discard(key);selectionWork.clear();}
        failedChunkKeys.remove(key);completedChunkKeys.remove(key);var snapshot=new ChunkSnapshot(x,z);snapshot.captureBox=tile.array();snapshot.captureMinY=tile.minY();snapshot.captureMaxY=tile.maxY();snapshot.markQueued("manual-rescan","selection");
        liveChunkSnapshots.put(key,snapshot);activeScene.pendingChunks.put(x+","+z,snapshot);selectionWork.nextChunk=index;processedBlocks=selectionConfirmedBlocks;mapDataRevision++;
    }

    @Override
    protected void expandBounds(BlockPos pos) {
        if (activeScene == null || activeOrigin == null) {
            return;
        }
        int relX = pos.getX() - activeOrigin.getX();
        int relY = pos.getY() - activeOrigin.getY();
        int relZ = pos.getZ() - activeOrigin.getZ();
        activeScene.sizeX = Math.max(activeScene.sizeX, Math.abs(relX) + 1);
        activeScene.sizeY = Math.max(activeScene.sizeY, Math.abs(relY) + 1);
        activeScene.sizeZ = Math.max(activeScene.sizeZ, Math.abs(relZ) + 1);
    }
}
