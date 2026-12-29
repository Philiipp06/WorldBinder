package net.worldbinder.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.worldbinder.WorldBinder;
import net.worldbinder.capture.SceneCaptureService;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.render.MapData;
import net.worldbinder.render.MapExplorer;
import net.worldbinder.render.MapMarkers;
import net.worldbinder.render.Map3DView;
import net.worldbinder.render.MapRenderer3D;
import net.worldbinder.render.MapVoxels;
import net.worldbinder.render.MapRegionTextures;
import net.worldbinder.scene.ChunkCaptureStatus;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.ui.component.WbIcon;
import net.worldbinder.ui.component.WbMotion;
import net.worldbinder.ui.component.WbSounds;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.util.Lang;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

/** What the live map shows: scope, camera, filters and the cached chunk states. Draws nothing itself. */
abstract class WorldBinderMapScreenData extends net.worldbinder.ui.component.WbScreen {
    protected WorldBinderMapScreenData(Component title) {
        super(title);
    }

    private static final double MIN_ZOOM = 0.5D;
    private static final double MAX_ZOOM = 16.0D;
    protected static final int MARGIN = 12;
    protected static final int TOOLBAR_Y = 10;
    protected static final int TOOLBAR_H = 22;
    protected static final int SIDEBAR_W = 212;

    protected enum StatusFilter {
        MISSING("worldbinder.map.filter.missing", WbIcon.SEARCH),
        DONE("worldbinder.map.filter.done", WbIcon.CHECK),
        PROGRESS("worldbinder.map.filter.progress", WbIcon.RECOVERY),
        FAILED("worldbinder.map.filter.failed", WbIcon.CLOSE),
        STALE("worldbinder.map.filter.stale", WbIcon.RESET);

        final String key;
        final WbIcon icon;

        StatusFilter(String key, WbIcon icon) {
            this.key = key;
            this.icon = icon;
        }
    }

    protected enum ContentFilter {
        ENTITIES("worldbinder.map.filter.entities", WbIcon.ENTITY),
        BLOCK_ENTITIES("worldbinder.map.filter.block_entities", WbIcon.CHEST),
        LOW_QUALITY("worldbinder.map.filter.low_quality", WbIcon.WARNING),
        RECENT("worldbinder.map.filter.recent", WbIcon.STAR),
        EXPLORED_ONLY("worldbinder.map.filter.explored_only", WbIcon.GLOBE);

        final String key;
        final WbIcon icon;

        ContentFilter(String key, WbIcon icon) {
            this.key = key;
            this.icon = icon;
        }
    }

    protected static final EnumSet<StatusFilter> STATUS_FILTERS = EnumSet.noneOf(StatusFilter.class);
    protected static final EnumSet<ContentFilter> CONTENT_FILTERS = EnumSet.noneOf(ContentFilter.class);
    protected static boolean filterInvert;
    protected static boolean filterHide;
    protected double camX;
    protected double camZ;
    protected double targetCamX;
    protected double targetCamZ;
    protected double zoom;
    protected double targetZoom;
    protected boolean followPlayer = true;
    private boolean cameraInitialized;
    protected boolean dragging;
    private long lastFrameNanos;

    private long nextDataRefreshMillis;
    protected long cachedRevision = Long.MIN_VALUE;
    protected long cachedExplorerRevision = Long.MIN_VALUE;
    protected Set<Long> cachedDone = Set.of();
    private Set<Long> cachedPartial = Set.of();
    protected Set<Long> cachedQueued = Set.of();
    private Set<Long> cachedFailed = Set.of();
    protected Map<Long, ChunkSnapshot> cachedSnapshots = Map.of();
    private String viewDimension,lastScope="";
    protected final MapRegionTextures dimensionTextures=MapRegionTextures.independent();
    private net.worldbinder.scene.WorldScene viewScope(){
        var root=WorldBinderClient.capture().exportPreview();if(root==null)return null;
        var scope=viewDimension==null?root:net.worldbinder.scene.ProjectDimensions.find(root,viewDimension);return scope==null?root:scope;
    }

    protected boolean liveView(){var root=WorldBinderClient.capture().exportPreview();return root==null||viewScope()==root&&WorldBinderClient.capture().projectMatchesCurrentWorld();}
    protected int exploredCount(){return liveView()?MapExplorer.get().size():0;}
    protected int voxelCount(){return liveView()?MapVoxels.get().size():0;}
    protected boolean hasDimensions(){var root=WorldBinderClient.capture().exportPreview();return root!=null&&!root.dimensions.isEmpty();}
    protected String scopeDimension(){var scope=viewScope();return scope==null?net.worldbinder.capture.WorldIdentity.dimension(minecraft):net.worldbinder.scene.ProjectDimensions.canonical(scope.dimension);}
    protected void cycleDimension(){
        var root=WorldBinderClient.capture().exportPreview();if(root==null)return;
        var ids=net.worldbinder.scene.ProjectDimensions.all(root).stream().map(d->net.worldbinder.scene.ProjectDimensions.canonical(d.dimension)).sorted().toList();
        viewDimension=ids.get((ids.indexOf(scopeDimension())+1)%ids.size());followPlayer=false;cameraInitialized=false;cachedRevision=Long.MIN_VALUE;rebuild();
    }

    protected LongFunction<ChunkSnapshot> lookup = key -> null;
    protected int[] cachedBounds;
    protected int statDone;
    protected int statPartial;
    protected int statQueued;
    protected int statFailed;
    protected int statStale;
    protected int statKnown;
    private int statWithEntities;
    private int statWithBlockEntities;
    protected long lastSyncSignature = Long.MIN_VALUE;

    protected int hoverBlockX;
    protected int hoverBlockZ;

    // ------------------------------------------------------------------ layout

    protected boolean sidebarVisible() {
        return WorldBinder.config().mapShowSidebar && width >= 640;
    }

    protected int mapX() {
        return MARGIN;
    }

    protected int mapY() {
        return TOOLBAR_Y + TOOLBAR_H + (hasDimensions()?34:10);
    }

    protected int mapW() {
        return Math.max(120, width - MARGIN * 2 - (sidebarVisible() ? SIDEBAR_W + 10 : 0));
    }

    protected int mapH() {
        return Math.max(90, height - mapY() - 30);
    }

    protected int sidebarX() {
        return width - MARGIN - SIDEBAR_W;
    }

    protected int selectedCardY() {
        return mapY() + 250;
    }

    protected void rebuild() {
        clearWidgets();
        init();
    }

    // ------------------------------------------------------------------ camera

    protected static double clampZoom(double value) {
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, value));
    }

    protected void zoomBy(int direction, double anchorX, double anchorY) {
        double next = clampZoom(targetZoom * (direction > 0 ? 1.35D : 1.0D / 1.35D));
        if (next == targetZoom) {
            return;
        }
        double centerX = mapX() + mapW() / 2.0;
        double centerY = mapY() + mapH() / 2.0;
        double anchorBlockX = targetCamX + (anchorX - centerX) / targetZoom;
        double anchorBlockZ = targetCamZ + (anchorY - centerY) / targetZoom;
        targetZoom = next;
        if (!followPlayer) {
            targetCamX = anchorBlockX - (anchorX - centerX) / next;
            targetCamZ = anchorBlockZ - (anchorY - centerY) / next;
        }
        WbSounds.sliderTick();
    }

    protected void updateCamera() {
        long now = System.nanoTime();
        long elapsed = lastFrameNanos == 0L ? 0L : now - lastFrameNanos;
        lastFrameNanos = now;
        Minecraft mc = Minecraft.getInstance();
        if (!cameraInitialized) {
            cameraInitialized = true;
            if (liveView()&&mc.player != null) {
                camX = targetCamX = mc.player.getX();
                camZ = targetCamZ = mc.player.getZ();
            } else if (cachedBounds != null) {
                camX = targetCamX = (cachedBounds[0] + cachedBounds[2] + 1) * 8.0;
                camZ = targetCamZ = (cachedBounds[1] + cachedBounds[3] + 1) * 8.0;
            }
        }
        if (liveView()&&followPlayer && mc.player != null) {
            targetCamX = mc.player.getX();
            targetCamZ = mc.player.getZ();
        } else {
            clampTarget();
        }
        boolean smooth = WorldBinder.config().mapSmoothCamera && !WbMotion.reduced();
        if (!smooth || dragging) {
            camX = targetCamX;
            camZ = targetCamZ;
            zoom = targetZoom;
            if (!smooth) return;
        }
        float seconds = Math.min(0.05F, elapsed / 1_000_000_000.0F);
        double blend = 1.0D - Math.exp(-14.0D * seconds);
        camX += (targetCamX - camX) * blend;
        camZ += (targetCamZ - camZ) * blend;
        double zoomBlend = 1.0D - Math.exp(-16.0D * seconds);
        zoom = Math.exp(Math.log(zoom) + (Math.log(targetZoom) - Math.log(zoom)) * zoomBlend);
        if (Math.abs(zoom - targetZoom) < 0.0005D) zoom = targetZoom;
    }

    /** Keeps the camera center inside the known map area (plus a margin) so you cannot pan into the void. */
    private void clampTarget() {
        if (!WorldBinder.config().mapLimitPanning) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        double minX;
        double minZ;
        double maxX;
        double maxZ;
        if (cachedBounds != null) {
            minX = cachedBounds[0] * 16.0;
            minZ = cachedBounds[1] * 16.0;
            maxX = (cachedBounds[2] + 1) * 16.0;
            maxZ = (cachedBounds[3] + 1) * 16.0;
        } else if (liveView()&&mc.player != null) {
            minX = maxX = mc.player.getX();
            minZ = maxZ = mc.player.getZ();
        } else {
            return;
        }
        if (liveView()&&mc.player != null) {
            minX = Math.min(minX, mc.player.getX());
            maxX = Math.max(maxX, mc.player.getX());
            minZ = Math.min(minZ, mc.player.getZ());
            maxZ = Math.max(maxZ, mc.player.getZ());
        }
        double margin = 48.0 + Math.min(mapW(), mapH()) / 4.0 / Math.max(MIN_ZOOM, targetZoom);
        targetCamX = Math.max(minX - margin, Math.min(maxX + margin, targetCamX));
        targetCamZ = Math.max(minZ - margin, Math.min(maxZ + margin, targetCamZ));
    }

    protected void centerOnPlayer(boolean enableFollow) {
        if(!liveView())return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        targetCamX = mc.player.getX();
        targetCamZ = mc.player.getZ();
        if (enableFollow && !followPlayer) {
            followPlayer = true;
            rebuild();
        }
    }

    protected void centerOnChunk(long key) {
        if (key == Long.MIN_VALUE) {
            return;
        }
        setFollow(false);
        targetCamX = chunkX(key) * 16 + 8;
        targetCamZ = chunkZ(key) * 16 + 8;
    }

    protected void setFollow(boolean value) {
        if (followPlayer != value) {
            followPlayer = value;
            rebuild();
        }
    }

    protected double blockAtScreenX(double screenX) {
        return camX + (screenX - (mapX() + mapW() / 2.0)) / zoom;
    }

    protected double blockAtScreenY(double screenY) {
        return camZ + (screenY - (mapY() + mapH() / 2.0)) / zoom;
    }

    protected double screenXOfBlock(double blockX) {
        return mapX() + mapW() / 2.0 + (blockX - camX) * zoom;
    }

    protected double screenYOfBlock(double blockZ) {
        return mapY() + mapH() / 2.0 + (blockZ - camZ) * zoom;
    }

    protected boolean insideMap(double x, double y) {
        return x >= mapX() && y >= mapY() && x < mapX() + mapW() && y < mapY() + mapH();
    }

    // ------------------------------------------------------------------ 3D view

    private double base3dY = Double.NaN;

    private static final long TRANSITION_NANOS = 700_000_000L;
    protected long transitionStart;
    protected boolean transitionToFlat;

    /** 0 = flat 2D map, 1 = full 3D view; animated while switching. */
    private double transition3d() {
        if (transitionStart == 0L) {
            return 1.0D;
        }
        double t = Math.min(1.0D, (System.nanoTime() - transitionStart) / (double) TRANSITION_NANOS);
        double eased = t < 0.5D ? 4.0D * t * t * t : 1.0D - Math.pow(-2.0D * t + 2.0D, 3) / 2.0D;
        if (t >= 1.0D) {
            transitionStart = 0L;
            if (transitionToFlat) {
                WorldBinder.config().map3d = false;
                WorldBinder.config().save();
                Map3DView.shared().reset();
                rebuild();
                return 0.0D;
            }
            return 1.0D;
        }
        return transitionToFlat ? 1.0D - eased : eased;
    }

    protected boolean transitioning() {
        return transitionStart != 0L;
    }

    protected MapRenderer3D.Camera camera3d() {
        WorldBinderConfig config = WorldBinder.config();
        if (Double.isNaN(base3dY)) {
            Minecraft mc = Minecraft.getInstance();
            base3dY = mc.player != null ? mc.player.getY() : 64.0D;
        }
        double t = transition3d();
        double yaw = config.map3dYaw > 180.0D ? config.map3dYaw - 360.0D : config.map3dYaw;
        yaw *= t;
        double pitch = 90.0D + (config.map3dPitch - 90.0D) * t;
        double height = config.map3dHeightPercent / 100.0D * (0.05D + 0.95D * t);
        return new MapRenderer3D.Camera(camX, camZ, base3dY, yaw, pitch, zoom, height);
    }

    private long pivotKey = Long.MIN_VALUE;
    private double pivotHeight = Double.NaN;

    /**
     * Keeps the rotation pivot at the typical terrain height around the view center (median of the surrounding
     * columns, so single towers or holes do not shift the whole landscape), smoothly.
     */
    protected void updateBase3d() {
        int bx = (int) Math.floor(camX);
        int bz = (int) Math.floor(camZ);
        long key = (((long) (bx >> 3)) * 73856093L) ^ (((long) (bz >> 3)) * 19349663L) ^ (cachedRevision * 31L + cachedExplorerRevision);
        if (key != pivotKey) {
            pivotKey = key;
            int radius = (int) Math.max(24, Math.min(160, Math.min(mapW(), mapH()) / 3.0D / Math.max(0.25D, zoom)));
            int stride = Math.max(2, radius / 12);
            List<Integer> samples = new ArrayList<>();
            for (int z = bz - radius; z <= bz + radius; z += stride) {
                for (int x = bx - radius; x <= bx + radius; x += stride) {
                    ChunkSnapshot snapshot = lookup.apply(ChunkPos.pack(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
                    if (snapshot == null || snapshot.heights == null || snapshot.heights.length != 256) continue;
                    int value = snapshot.heights[Math.floorMod(z, 16) * 16 + Math.floorMod(x, 16)];
                    if (value != Integer.MIN_VALUE) samples.add(value);
                }
            }
            if (samples.isEmpty()) {
                pivotHeight = Double.NaN;
            } else {
                samples.sort(null);
                pivotHeight = samples.get(samples.size() / 2) + 1;
            }
        }
        double target = pivotHeight;
        if (Double.isNaN(target)) {
            Minecraft mc = Minecraft.getInstance();
            target = mc.player != null ? mc.player.getY() : Double.isNaN(base3dY) ? 64.0D : base3dY;
        }
        if (Double.isNaN(base3dY)) {
            base3dY = target;
        } else {
            base3dY += (target - base3dY) * 0.10D;
        }
        if (Math.abs(target - base3dY) < 0.05D) base3dY = target;
    }

    protected double heightAtBlock(int x, int z) {
        ChunkSnapshot snapshot = lookup.apply(ChunkPos.pack(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
        if (snapshot != null && snapshot.heights != null && snapshot.heights.length == 256) {
            int value = snapshot.heights[Math.floorMod(z, 16) * 16 + Math.floorMod(x, 16)];
            if (value != Integer.MIN_VALUE) return value;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) return mc.player.getY() - 1.0D;
        return Double.isNaN(base3dY) ? 64.0D : base3dY - 1.0D;
    }

    protected List<String> waypointDetails(WorldBinderConfig.MapWaypoint point) {
        List<String> details = new ArrayList<>();
        details.add(Lang.string("worldbinder.map.tooltip.block_line", point.x, point.y, point.z));
        Minecraft mc = Minecraft.getInstance();
        if (liveView()&&mc.player != null) {
            double distance = Math.sqrt(mc.player.distanceToSqr(point.x + 0.5D, point.y, point.z + 0.5D));
            details.add(Lang.string("worldbinder.map.entity.distance", Math.round(distance)));
        }
        details.add("");
        details.add(Lang.string("worldbinder.map.waypoint.remove_hint"));
        return details;
    }

    /** Chunk under a virtual mouse position (2D projection or 3D hit test), or {@link Long#MIN_VALUE}. */
    protected long chunkUnderCursor(double vx, double vy) {
        if (WorldBinder.config().map3d) {
            int[] hit = Map3DView.shared().hit(vx - mapX(), vy - mapY(), mapW(), mapH());
            return hit == null ? Long.MIN_VALUE : ChunkPos.pack(Math.floorDiv(hit[0], 16), Math.floorDiv(hit[1], 16));
        }
        return ChunkPos.pack(Math.floorDiv((int) Math.floor(blockAtScreenX(vx)), 16), Math.floorDiv((int) Math.floor(blockAtScreenY(vy)), 16));
    }

    // ------------------------------------------------------------------ data

    protected void refreshData(SceneCaptureService capture) {
        var scope=viewScope();var root=capture.exportPreview();
        String scopeKey=(root==null?"":root.projectId)+"/"+scopeDimension()+"/"+liveView();
        if(!scopeKey.equals(lastScope)){lastScope=scopeKey;cachedRevision=Long.MIN_VALUE;cachedExplorerRevision=Long.MIN_VALUE;dimensionTextures.clear();Map3DView.shared().reset();cameraInitialized=false;}
        long now = System.currentTimeMillis();
        long revision = capture.mapDataRevision();
        long explorerRevision = liveView()?MapExplorer.get().revision():0;
        if (revision == cachedRevision && explorerRevision == cachedExplorerRevision && now < nextDataRefreshMillis) {
            return;
        }
        nextDataRefreshMillis = now + 250L;
        boolean dataChanged = revision != cachedRevision || explorerRevision != cachedExplorerRevision;
        cachedRevision = revision;
        cachedExplorerRevision = explorerRevision;
        cachedDone = capture.downloadedChunksView();
        cachedPartial = capture.partialChunksView();
        cachedQueued = capture.queuedChunksView();
        cachedFailed = capture.failedChunksView();
        cachedSnapshots = capture.chunkSnapshotsView();
        if(scope!=null&&scope!=root){
            var snapshots=new java.util.LinkedHashMap<Long,ChunkSnapshot>();scope.chunkSnapshots.values().forEach(d->snapshots.put(ChunkPos.pack(d.chunkX,d.chunkZ),d));
            cachedSnapshots=snapshots;cachedDone=snapshots.entrySet().stream().filter(e->e.getValue().isDone()).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());cachedQueued=java.util.Set.of();cachedPartial=java.util.Set.of();cachedFailed=snapshots.entrySet().stream().filter(e->e.getValue().effectiveStatus()==ChunkCaptureStatus.FAILED).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
        }
        lookup = liveView()?MapData.lookup(cachedSnapshots):cachedSnapshots::get;
        statDone = cachedDone.size();
        statPartial = cachedPartial.size();
        statQueued = cachedQueued.size();
        statFailed = cachedFailed.size();
        statKnown = Math.max(cachedSnapshots.size(), statDone + statPartial);
        if (dataChanged) {
            cachedBounds = MapData.bounds(cachedSnapshots,liveView());
            int withEntities = 0;
            int withBlockEntities = 0;
            int stale = 0;
            for (ChunkSnapshot snapshot : cachedSnapshots.values()) {
                if (snapshot.entityCount > 0) withEntities++;
                if (snapshot.blockEntityCount > 0) withBlockEntities++;
                if (snapshot.isStale()) stale++;
            }
            statStale = stale;
            statWithEntities = withEntities;
            statWithBlockEntities = withBlockEntities;
        }
        lastSyncSignature = Long.MIN_VALUE;
    }

    protected ChunkCaptureStatus statusOf(long key) {
        ChunkSnapshot snapshot = cachedSnapshots.get(key);
        if (cachedFailed.contains(key) || (snapshot != null && snapshot.exportError)) return ChunkCaptureStatus.FAILED;
        if (cachedPartial.contains(key)) {
            return snapshot != null && snapshot.effectiveStatus() == ChunkCaptureStatus.PARTIAL ? ChunkCaptureStatus.PARTIAL : ChunkCaptureStatus.SCANNING;
        }
        if (cachedQueued.contains(key)) return ChunkCaptureStatus.QUEUED;
        if (cachedDone.contains(key)) return snapshot != null && snapshot.isStale() ? ChunkCaptureStatus.STALE : ChunkCaptureStatus.DONE;
        return snapshot == null ? ChunkCaptureStatus.UNKNOWN : snapshot.effectiveStatus();
    }

    protected boolean explored(long key) {
        return liveView()&&!cachedSnapshots.containsKey(key) && MapExplorer.get().snapshot(key) != null;
    }

    private boolean passesFilter(long key, ChunkCaptureStatus status) {
        ChunkSnapshot snapshot = cachedSnapshots.get(key);
        boolean ok = true;
        if (!STATUS_FILTERS.isEmpty()) {
            boolean any = false;
            for (StatusFilter filter : STATUS_FILTERS) {
                any |= switch (filter) {
                    case MISSING -> status == ChunkCaptureStatus.UNKNOWN;
                    case DONE -> status == ChunkCaptureStatus.DONE || status == ChunkCaptureStatus.STALE;
                    case PROGRESS -> status == ChunkCaptureStatus.QUEUED || status == ChunkCaptureStatus.SCANNING
                            || status == ChunkCaptureStatus.PARTIAL || status == ChunkCaptureStatus.RECOVERY;
                    case FAILED -> status == ChunkCaptureStatus.FAILED;
                    case STALE -> status == ChunkCaptureStatus.STALE;
                };
            }
            ok = any;
        }
        for (ContentFilter filter : CONTENT_FILTERS) {
            ok &= switch (filter) {
                case ENTITIES -> snapshot != null && snapshot.entityCount > 0;
                case BLOCK_ENTITIES -> snapshot != null && snapshot.blockEntityCount > 0;
                case LOW_QUALITY -> snapshot != null && snapshot.qualityScore(WorldBinder.config().effectiveCaptureHeight()) < 0.55D;
                case RECENT -> snapshot != null && System.currentTimeMillis() - snapshot.lastScannedAtMillis < 120_000L;
                case EXPLORED_ONLY -> explored(key);
            };
        }
        return filterInvert != ok;
    }

    protected int activeFilterCount() {
        return STATUS_FILTERS.size() + CONTENT_FILTERS.size();
    }

    protected String statusCount(StatusFilter filter) {
        return switch (filter) {
            case MISSING -> null;
            case DONE -> Integer.toString(statDone);
            case PROGRESS -> Integer.toString(statPartial + statQueued);
            case FAILED -> Integer.toString(statFailed);
            case STALE -> Integer.toString(statStale);
        };
    }

    protected String contentCount(ContentFilter filter) {
        return switch (filter) {
            case ENTITIES -> Integer.toString(statWithEntities);
            case BLOCK_ENTITIES -> Integer.toString(statWithBlockEntities);
            case EXPLORED_ONLY -> exploredCount() > 0 ? Integer.toString(exploredCount()) : null;
            default -> null;
        };
    }

    protected WorldBinderConfig.MapLayerMode effectiveMode() {
        WorldBinderConfig.MapLayerMode mode = WorldBinder.config().f10MapLayerMode;
        return mode == null ? WorldBinderConfig.MapLayerMode.BOTH : mode;
    }

    protected int statusOverlayColor(long key) {
        ChunkCaptureStatus status = statusOf(key);
        boolean chunksOnly = effectiveMode() == WorldBinderConfig.MapLayerMode.CHUNKS_ONLY;
        if (activeFilterCount() > 0 || filterInvert) {
            boolean pass = passesFilter(key, status);
            if (!pass) {
                return filterHide ? 0xFF0B1016 : 0xC0070A0E;
            }
            if (lookup.apply(key) == null) {
                return 0x50FFFFFF;
            }
        }
        if (effectiveMode() == WorldBinderConfig.MapLayerMode.MAP_ONLY || !WorldBinder.config().mapShowStatusOverlay && !chunksOnly) {
            return 0;
        }
        return statusTint(status, chunksOnly);
    }

    protected static int statusTint(ChunkCaptureStatus status, boolean strong) {
        int alpha = strong ? 0xD0 : 0x58;
        return switch (status) {
            case DONE -> strong ? WbTheme.withAlpha(0xFF3F8F67, alpha) : 0;
            case PARTIAL, RECOVERY -> WbTheme.withAlpha(WbTheme.WARN, alpha);
            case QUEUED -> WbTheme.withAlpha(WbTheme.ACCENT_RIGHT, alpha);
            case SCANNING -> WbTheme.withAlpha(WbTheme.INFO, strong ? alpha : 0x70);
            case FAILED -> WbTheme.withAlpha(WbTheme.ERROR, strong ? alpha : 0x88);
            case STALE -> WbTheme.withAlpha(WbTheme.STALE, strong ? alpha : 0x70);
            case UNKNOWN -> 0;
        };
    }

    protected static String heightAt(ChunkSnapshot snapshot, int blockX, int blockZ) {
        if (snapshot == null || snapshot.heights == null || snapshot.heights.length != 256) {
            return "?";
        }
        int height = snapshot.heights[(blockZ & 15) * 16 + (blockX & 15)];
        return height == Integer.MIN_VALUE ? "?" : Integer.toString(height);
    }

    protected List<String> hoverDetails(long key, ChunkCaptureStatus status) {
        ChunkSnapshot snapshot = cachedSnapshots.get(key);
        List<String> details = new ArrayList<>();
        details.add(Lang.string("worldbinder.map.tooltip.status_line", statusLabel(status))
                + (explored(key) ? "  ·  " + Lang.string("worldbinder.map.status.explored") : ""));
        details.add(Lang.string("worldbinder.map.tooltip.block_line", hoverBlockX, heightAt(lookup.apply(key), hoverBlockX, hoverBlockZ), hoverBlockZ));
        if (snapshot == null) {
            details.add(Lang.string("worldbinder.map.tooltip.not_recorded"));
        } else {
            details.add(Lang.string("worldbinder.map.tooltip.blocks_line", snapshot.savedBlocks + " / " + snapshot.scannedBlocks));
            details.add(Lang.string("worldbinder.map.tooltip.entities_line", snapshot.entityCount)
                    + "  ·  " + Lang.string("worldbinder.map.tooltip.blockentities_line", snapshot.blockEntityCount));
        }
        details.add("");
        details.add(Lang.string("worldbinder.map.tooltip.click_hint"));
        return details;
    }

    protected List<String> entityDetails(Entity entity, MapMarkers.Kind kind) {
        Minecraft mc = Minecraft.getInstance();
        List<String> details = new ArrayList<>();
        details.add(Lang.string("worldbinder.map.entity.kind", Lang.string("worldbinder.map.entity.kind." + kind.name().toLowerCase(Locale.ROOT)),
                entity.getType().getDescription().getString()));
        details.add(Lang.string("worldbinder.map.tooltip.block_line", (int) Math.floor(entity.getX()), (int) Math.floor(entity.getY()), (int) Math.floor(entity.getZ())));
        if (liveView()&&mc.player != null) {
            details.add(Lang.string("worldbinder.map.entity.distance", Math.round(mc.player.distanceTo(entity))));
        }
        return details;
    }

    protected static int statusColor(ChunkCaptureStatus status) {
        return switch (status == null ? ChunkCaptureStatus.UNKNOWN : status) {
            case DONE -> WbTheme.OK;
            case PARTIAL, RECOVERY -> WbTheme.WARN;
            case QUEUED -> WbTheme.ACCENT_RIGHT;
            case SCANNING -> WbTheme.INFO;
            case FAILED -> WbTheme.ERROR;
            case STALE -> WbTheme.STALE;
            case UNKNOWN -> WbTheme.TEXT_DIM;
        };
    }

    protected static WbIcon statusIcon(ChunkCaptureStatus status) {
        return switch (status == null ? ChunkCaptureStatus.UNKNOWN : status) {
            case DONE -> WbIcon.CHECK;
            case PARTIAL, RECOVERY -> WbIcon.WARNING;
            case QUEUED -> WbIcon.CHUNK;
            case SCANNING -> WbIcon.SEARCH;
            case FAILED -> WbIcon.CLOSE;
            case STALE -> WbIcon.RESET;
            case UNKNOWN -> WbIcon.INFO;
        };
    }

    protected static String statusLabel(ChunkCaptureStatus status) {
        return switch (status == null ? ChunkCaptureStatus.UNKNOWN : status) {
            case UNKNOWN -> Lang.string("worldbinder.map.status.unknown");
            case QUEUED -> Lang.string("worldbinder.map.status.queued");
            case SCANNING -> Lang.string("worldbinder.map.status.scanning");
            case DONE -> Lang.string("worldbinder.map.status.done");
            case PARTIAL -> Lang.string("worldbinder.map.status.partial");
            case FAILED -> Lang.string("worldbinder.map.status.error");
            case RECOVERY -> Lang.string("worldbinder.map.status.recovery");
            case STALE -> Lang.string("worldbinder.map.status.stale");
        };
    }

    protected static String modeLabel(WorldBinderConfig.MapLayerMode mode) {
        return switch (mode == null ? WorldBinderConfig.MapLayerMode.BOTH : mode) {
            case BOTH -> Lang.string("worldbinder.config.map_mode.both");
            case CHUNKS_ONLY -> Lang.string("worldbinder.config.map_mode.chunks");
            case MAP_ONLY -> Lang.string("worldbinder.config.map_mode.map");
        };
    }

    protected static int chunkX(long key) {
        return key == Long.MIN_VALUE ? 0 : (int) key;
    }

    protected static int chunkZ(long key) {
        return key == Long.MIN_VALUE ? 0 : (int) (key >> 32);
    }

    protected void pan(double dx, double dz) {
        if (followPlayer) {
            followPlayer = false;
            rebuild();
        }
        if (WorldBinder.config().map3d) {
            double yaw = Math.toRadians(WorldBinder.config().map3dYaw);
            targetCamX += dx * Math.cos(yaw) - dz * Math.sin(yaw);
            targetCamZ += dx * Math.sin(yaw) + dz * Math.cos(yaw);
            return;
        }
        targetCamX += dx;
        targetCamZ += dz;
    }
}
