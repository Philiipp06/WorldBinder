package net.worldbinder.config;

import net.worldbinder.WorldBinder;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.util.SafeFiles;
import net.worldbinder.version.TargetMinecraftVersion;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;

public final class WorldBinderConfig {
    public enum MessageMode {
        CHAT, TOAST, CHAT_AND_TOAST, NONE;

        public boolean chat() { return this == CHAT || this == CHAT_AND_TOAST; }
        public boolean toast() { return this == TOAST || this == CHAT_AND_TOAST; }
    }

    public enum MovementHudStyle {
        DETAILED,
        COMPACT,
        ICONS
    }

    public MessageMode messageMode = MessageMode.TOAST;
    public boolean highContrastUi = false;
    public boolean reducedUiMotion = false;
    public net.worldbinder.movement.MovementSettings movement = new net.worldbinder.movement.MovementSettings();

    // Interface (1.6.0)
    public WbTheme.Accent uiAccent = WbTheme.Accent.AQUA;
    public int uiCustomAccentColor = 0xFF62C3EA;
    public int uiBackdropOpacityPercent = 82;
    public int uiAnimationSpeedPercent = 100;
    public boolean uiScreenTransitions = true;
    public boolean uiShowIcons = true;
    public boolean uiSounds = true;
    public int uiSoundVolumePercent = 100;
    public boolean uiHoverSounds = false;
    public boolean tooltipsEnabled = true;
    public int tooltipDelayMs = 300;
    public boolean tooltipShowHints = true;
    public boolean notificationSounds = true;

    // Movement (1.6.0)
    public boolean movementMasterEnabled = true;
    public boolean movementToggleFeedback = true;
    public boolean movementDisableOnServers = false;
    public boolean movementHudShowValues = true;
    public MovementHudStyle movementHudStyle = MovementHudStyle.DETAILED;

    // Live map (1.6.0)
    public boolean mapHillshade = true;
    public boolean mapShowGrid = true;
    public boolean mapShowStatusOverlay = true;
    public boolean mapShowPlayers = true;
    public boolean mapShowSidebar = true;
    public boolean mapSmoothCamera = true;
    public double mapZoom = 2.0D;
    public boolean mapExploreMode = false;
    public boolean scannerSkipVerified = true;
    public boolean worldChunkOverlay = false;
    /** Opt-in: records other players from the tab list and the world for the players.csv export. */
    public boolean recordPlayerList = false;
    /** Outlines received containers whose contents the project does not know yet (1.7.0). */
    public boolean containerHighlight = true;
    public int containerHighlightRadius = 24;
    public boolean containerHighlightPartial = true;
    public boolean containerHighlightVerified = false;
    public boolean containerHighlightThroughWalls = false;
    public boolean containerHighlightLabels = true;
    public int worldChunkOverlayRadius = 4;
    public boolean mapShowHostile = true;
    public boolean mapShowPassive = true;
    public boolean mapShowItems = false;
    public boolean mapShowOtherEntities = false;
    public boolean mapLimitPanning = true;

    // Live map 3D, block colors and waypoints (1.6.2)
    public MapBlockColors mapBlockColors = MapBlockColors.AUTO;
    public boolean map3d = false;
    public double map3dYaw = 45.0D;
    public double map3dPitch = 50.0D;
    public int map3dHeightPercent = 100;
    public boolean map3dShading = true;
    public boolean mapShowWaypoints = true;
    public boolean mapDeathWaypoint = true;
    /** Barriers, light blocks and structure voids on the map (hidden by default, like in game). */
    public boolean mapShowInvisibleBlocks = false;
    public java.util.List<MapWaypoint> mapWaypoints = new java.util.ArrayList<>();

    /** A named map point, stored per world/server and dimension. */
    public static final class MapWaypoint {
        public String name = "";
        public String world = "";
        public String dimension = "";
        public int x;
        public int y;
        public int z;
        public int color = 0xFF4FD1C5;
        public boolean death;
        public long createdAt;
    }

    public enum MapBlockColors {
        AUTO,
        VANILLA,
        TEXTURES
    }

    // Chunk radar (1.6.0)
    public boolean radarRotate = false;
    public boolean radarShowOutsideCapture = false;
    public boolean radarShowEntities = true;
    public boolean radarShowCoordinates = false;

    public MessageMode effectiveMessageMode() {
        return messageMode == null ? MessageMode.TOAST : messageMode;
    }

    public WbTheme.Accent effectiveUiAccent() {
        return uiAccent == null ? WbTheme.Accent.AQUA : uiAccent;
    }

    public MovementHudStyle effectiveMovementHudStyle() {
        return movementHudStyle == null ? MovementHudStyle.DETAILED : movementHudStyle;
    }
    private static final int MAX_ROAMING_RADIUS_CHUNKS = 12;
    private static final int DEFAULT_NOTIFICATION_SCALE_PERCENT = 100;
    private static final int MIN_NOTIFICATION_SCALE_PERCENT = 50;
    private static final int MAX_NOTIFICATION_SCALE_PERCENT = 160;
    private static final int DEFAULT_NOTIFICATION_DURATION_PERCENT = 100;
    private static final int MIN_NOTIFICATION_DURATION_PERCENT = 40;
    private static final int MAX_NOTIFICATION_DURATION_PERCENT = 250;

    public enum PerformancePreset {
        SAFE,
        BALANCED,
        FAST,
        EXTREME,
        CUSTOM;
        public String label(){return net.worldbinder.util.Lang.string(switch(this){
            case SAFE->"worldbinder.gui.preset_safe";case BALANCED->"worldbinder.gui.preset_balanced";
            case FAST->"worldbinder.gui.preset_fast";case EXTREME->"worldbinder.gui.preset_extreme";
            case CUSTOM->"worldbinder.gui.custom_mode";
        });}
    }

    public enum MapLayerMode {
        BOTH,
        CHUNKS_ONLY,
        MAP_ONLY
    }

    public enum RadarDetailMode {
        AUTO,
        LOW,
        MEDIUM,
        HIGH
    }

    public enum ResourcePackFallbackMode {
        DISABLED,
        ENABLED,
        LOWER_PROTOCOL_ONLY
    }

    public enum ReloadDisplayMode {
        VANILLA,
        COMPACT,
        HIDDEN
    }

    public enum NotificationAnchor {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT
    }

    public PerformancePreset performancePreset = PerformancePreset.BALANCED;
    public int blocksPerTick = 65536;
    public int commandsPerTick = 512;
    public int tickBudgetMillis = 18;
    public int chunkQueueLimit = 1024;
    public int newChunksPerTick = 8;
    public int hotChunksPerTick = 3;
    public int roamingRadiusChunks = 5;
    public int visibleChunkPriorityRadius = 2;
    public int customBlocksPerTick = 65536;
    public int customCommandsPerTick = 512;
    public int customTickBudgetMillis = 18;
    public int customChunkQueueLimit = 1024;
    public int customNewChunksPerTick = 8;
    public int customHotChunksPerTick = 3;
    public int customRoamingRadiusChunks = 5;
    public int customVisibleChunkPriorityRadius = 2;
    public boolean showLegalStartReminder = true;
    public ResourcePackFallbackMode resourcePackFallbackMode = ResourcePackFallbackMode.LOWER_PROTOCOL_ONLY;
    public ReloadDisplayMode reloadDisplayMode = ReloadDisplayMode.HIDDEN;
    public boolean reloadDisplayConfigured;
    public boolean showResourcePackFallbackWarning = true;
    public boolean queueDebugDiagnostics = false;
    public int queueLoadedChunkGraceTicks = 40;
    public int targetFps = 90;
    public boolean adaptivePerformance = true;
    public boolean adaptiveThrottle = true;
    public int maxUiWorkMs = 4;
    public int maxCaptureWorkMs = 8;
    public int maxArchiveWorkMs = 12;
    public boolean serverSafetyMode = true;
    public boolean autoSaveOnDisconnect = true;
    /** Records a chunk again when its blocks changed after the capture. */
    public boolean autoRescanStaleChunks = false;
    public net.worldbinder.scene.CaptureSettings captureDefaults = new net.worldbinder.scene.CaptureSettings();
    public boolean autoCaptureOnJoin;
    public java.util.Map<String,net.worldbinder.scene.NetworkProfile> networkProfiles=new java.util.LinkedHashMap<>();
    public boolean crashRecovery = true;
    public int recoveryAutosaveSeconds = 30;
    public int captureMinY = -64;
    public int captureMaxY = 319;

    public boolean captureEntities = true;
    public boolean captureAir = false;
    public boolean captureBlockEntities = true;
    public boolean includeEntityPlayers = false;
    public boolean useFullEntityNbtForPlacement = true;
    public boolean sendPlacementCommands = true;
    public int notificationScalePercent = DEFAULT_NOTIFICATION_SCALE_PERCENT;
    public int notificationDurationPercent = DEFAULT_NOTIFICATION_DURATION_PERCENT;
    public NotificationAnchor notificationAnchor = NotificationAnchor.BOTTOM_RIGHT;
    public boolean showBossbarOverlay = true;
    public boolean showChunkRadar = true;
    public boolean showArchiveStatsInMenu = true;
    public boolean autoOpenMenuFromPause = true;
    public boolean showWorldGizmos = true;
    public boolean includeServerResourcePack = true;
    public boolean exportGameRules = true;
    public String gameRulesOverride = "doDaylightCycle=false;doWeatherCycle=false;doMobSpawning=false;keepInventory=true;randomTickSpeed=0";
    public boolean autoDeleteRecovery = true;
    public boolean exportMaps = true;
    public boolean exportAdvancements = true;
    public boolean exportStats = true;
    /** Record objectives, scores and teams that the server shows. */
    public boolean captureScoreboard = true;
    public boolean captureWorldBorder = true;
    public boolean exportMetadata = true;
    public boolean zipWorldExport = false;
    /** Copy unchanged region files from the newest earlier export of the same project instead of writing them again. */
    public boolean incrementalWorldExport = true;
    /** Newest exported worlds of a project to keep after a capture; 0 keeps all. Worlds that were opened always stay. */
    public int keepRevisions = 0;
    public boolean confirmExistingWorld = true;

    public int bossbarScalePercent = 100;
    public int bossbarOffsetY = 14;
    public int bossbarWidgetXPercent = 50;
    public int bossbarWidgetYPercent = 2;
    public int bossbarAccentColor = 0xFF49D7BB;
    public int bossbarBackgroundColor = 0xE6142020;
    public int chunkRadarScalePercent = 100;
    public int chunkRadarWidgetXPercent = 100;
    public int chunkRadarWidgetYPercent = 12;
    public int chunkRadarAccentColor = 0xFF9AC2FF;
    public int chunkRadarBackgroundColor = 0xE6142020;
    public int notificationWidgetXPercent = 100;
    public int notificationWidgetYPercent = 100;
    public int notificationAccentColor = 0xFF9AC2FF;
    public int notificationBackgroundColor = 0xF0142020;
    public boolean showMovementBadges = true;
    public int movementBadgeScalePercent = 100;
    public int movementBadgeXPercent = 0;
    public int movementBadgeYPercent = 0;
    public int movementBadgeAccentColor = 0xFF84BFFF;
    public int movementBadgeBackgroundColor = 0xD8121C29;
    public MapLayerMode f10MapLayerMode = MapLayerMode.BOTH;
    public MapLayerMode radarLayerMode = MapLayerMode.BOTH;

    public int chunkRadarSize = 11;
    public int chunkRadarCellSize = 5;
    public int chunkRadarOffsetX = 12;
    public int chunkRadarOffsetY = 56;
    public boolean chunkRadarRightAligned = true;
    public int radarMaxRenderedChunks = 169;
    public RadarDetailMode radarDetailMode = RadarDetailMode.AUTO;
    public int radarUpdateRate = 12;

    public String defaultArchiveName = "worldbinder_export";
    public boolean appendTimestampToArchiveName = true;
    public String targetMinecraftVersion = TargetMinecraftVersion.CURRENT;
    public String languageMode = "system";


    private static final Path BACKUP_FILE = WorldBinderPaths.CONFIG_FILE.resolveSibling("config.json.bak");
    /** What {@link #load()} had to repair; shown to the player once a world is open. */
    private static String loadNotice;

    public static WorldBinderConfig load() {
        WorldBinderPaths.ensureBaseFolders();
        boolean present = Files.exists(WorldBinderPaths.CONFIG_FILE);
        if (present) try {
            return read(WorldBinderPaths.CONFIG_FILE);
        } catch (Exception exception) {
            WorldBinder.LOGGER.warn("WorldBinder config is unreadable; trying its backup", exception);
            keepDamaged();
        }
        // A crash between two moves can leave only the backup.
        if (Files.exists(BACKUP_FILE)) try {
            WorldBinderConfig restored = read(BACKUP_FILE);
            SafeFiles.write(WorldBinderPaths.CONFIG_FILE, WorldBinder.GSON.toJson(restored), null);
            loadNotice = "worldbinder.chat.config_restored";
            return restored;
        } catch (Exception exception) {
            WorldBinder.LOGGER.warn("WorldBinder config backup is unreadable", exception);
        }
        if (present) loadNotice = "worldbinder.chat.config_reset";
        WorldBinderConfig config = new WorldBinderConfig();
        config.save();
        return config;
    }

    /** Language key of a repaired or reset configuration, reported once. */
    public static String takeLoadNotice() {
        String notice = loadNotice;
        loadNotice = null;
        return notice;
    }

    /** Waypoints and network profiles in a damaged file may still be readable by hand, so it is never discarded. */
    private static void keepDamaged() {
        String time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        try { SafeFiles.replace(WorldBinderPaths.CONFIG_FILE, WorldBinderPaths.CONFIG_FILE.resolveSibling("config.damaged-" + time + ".json")); }
        catch (IOException exception) { WorldBinder.LOGGER.warn("Could not set the damaged WorldBinder config aside", exception); }
    }

    private static WorldBinderConfig read(Path file) throws IOException {
        com.google.gson.JsonObject json;
        try (Reader reader = Files.newBufferedReader(file)) { json = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject(); }
        WorldBinderConfig config = WorldBinder.GSON.fromJson(json, WorldBinderConfig.class);
        if (!json.has("messageMode")) {
            boolean chat = json.has("showDetailedChatFeedback") && json.get("showDetailedChatFeedback").getAsBoolean();
            boolean toast = !json.has("showNotifications") || json.get("showNotifications").getAsBoolean();
            config.messageMode = chat ? (toast ? MessageMode.CHAT_AND_TOAST : MessageMode.CHAT)
                    : (toast ? MessageMode.TOAST : MessageMode.NONE);
        }
        return config.normalized();
    }

    public void save() {
        normalized();
        WorldBinderPaths.ensureBaseFolders();
        try {
            SafeFiles.write(WorldBinderPaths.CONFIG_FILE, WorldBinder.GSON.toJson(this), BACKUP_FILE);
        } catch (IOException exception) {
            WorldBinder.LOGGER.error("Failed to save WorldBinder config", exception);
        }
    }

    public int effectiveBlocksPerTick() {
        return switch (performancePreset) {
            case SAFE -> 8192;
            case BALANCED -> 65536;
            case FAST -> 262144;
            case EXTREME -> Integer.MAX_VALUE;
            case CUSTOM -> blocksPerTick < 0 ? Integer.MAX_VALUE : blocksPerTick;
        };
    }

    public int effectiveCommandsPerTick() {
        return switch (performancePreset) {
            case SAFE -> 64;
            case BALANCED -> 512;
            case FAST -> 2048;
            case EXTREME -> Integer.MAX_VALUE;
            case CUSTOM -> commandsPerTick < 0 ? Integer.MAX_VALUE : commandsPerTick;
        };
    }

    public int effectiveTickBudgetMillis() {
        return switch (performancePreset) {
            case SAFE -> 6;
            case BALANCED -> 18;
            case FAST -> 40;
            case EXTREME -> 90;
            case CUSTOM -> tickBudgetMillis < 0 ? 250 : tickBudgetMillis;
        };
    }

    public int effectiveNewChunksPerTick() {
        return switch (performancePreset) {
            case SAFE -> 4;
            case BALANCED -> 8;
            case FAST -> 16;
            case EXTREME -> 32;
            case CUSTOM -> newChunksPerTick < 0 ? 32 : newChunksPerTick;
        };
    }

    public int effectiveHotChunksPerTick() {
        return switch (performancePreset) {
            case SAFE -> 1;
            case BALANCED -> 3;
            case FAST -> 6;
            case EXTREME -> 12;
            case CUSTOM -> hotChunksPerTick < 0 ? 12 : hotChunksPerTick;
        };
    }

    public int effectiveChunkQueueLimit() {
        return switch (performancePreset) {
            case SAFE -> 256;
            case BALANCED -> 1024;
            case FAST -> 4096;
            case EXTREME -> 16384;
            case CUSTOM -> chunkQueueLimit < 0 ? 16384 : chunkQueueLimit;
        };
    }


    public int effectiveRoamingRadiusChunks() {
        if (roamingRadiusChunks < 0) {
            return MAX_ROAMING_RADIUS_CHUNKS;
        }
        return Math.max(1, Math.min(MAX_ROAMING_RADIUS_CHUNKS, roamingRadiusChunks));
    }

    public int effectiveVisibleChunkPriorityRadius() {
        if (visibleChunkPriorityRadius < 0) {
            return Math.max(1, Math.min(8, effectiveRoamingRadiusChunks()));
        }
        return Math.max(1, Math.min(visibleChunkPriorityRadius, effectiveRoamingRadiusChunks()));
    }

    public int effectiveQueueLoadedChunkGraceTicks() {
        if (queueLoadedChunkGraceTicks < 0) {
            return 200;
        }
        return Math.max(1, Math.min(400, queueLoadedChunkGraceTicks));
    }

    public boolean resourcePackFallbackEnabled() {
        return resourcePackFallbackMode != ResourcePackFallbackMode.DISABLED;
    }

    public int effectiveRadarMaxRenderedChunks() {
        int requested = radarMaxRenderedChunks < 0 ? 1024 : radarMaxRenderedChunks;
        return Math.max(9, Math.min(1024, requested));
    }

    public int effectiveRadarUpdateIntervalMillis() {
        if (radarUpdateRate < 0) {
            return 0;
        }
        return Math.max(16, 1000 / Math.max(1, radarUpdateRate));
    }

    public int effectiveNotificationScalePercent() {
        return Math.max(MIN_NOTIFICATION_SCALE_PERCENT, Math.min(MAX_NOTIFICATION_SCALE_PERCENT, notificationScalePercent));
    }

    public int effectiveBossbarScalePercent() {
        return Math.max(50, Math.min(180, bossbarScalePercent));
    }

    public int effectiveChunkRadarScalePercent() {
        return Math.max(50, Math.min(180, chunkRadarScalePercent));
    }

    public int effectiveWidgetPositionPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    public int effectiveNotificationDurationPercent() {
        return Math.max(MIN_NOTIFICATION_DURATION_PERCENT, Math.min(MAX_NOTIFICATION_DURATION_PERCENT, notificationDurationPercent));
    }

    public long effectiveNotificationDurationMillis(long defaultMillis) {
        long safeDefault = Math.max(1_000L, Math.min(30_000L, defaultMillis));
        long scaled = Math.round(safeDefault * (effectiveNotificationDurationPercent() / 100.0D));
        return Math.max(1_000L, Math.min(30_000L, scaled));
    }

    public NotificationAnchor effectiveNotificationAnchor() {
        return notificationAnchor == null ? NotificationAnchor.BOTTOM_RIGHT : notificationAnchor;
    }

    public boolean effectiveAdaptiveThrottleEnabled() {
        return adaptivePerformance && adaptiveThrottle;
    }

    public int effectiveMaxUiWorkMs() {
        return Math.max(1, maxUiWorkMs < 0 ? 50 : maxUiWorkMs);
    }

    public int effectiveMaxCaptureWorkMs() {
        return Math.max(1, maxCaptureWorkMs < 0 ? 250 : maxCaptureWorkMs);
    }

    public int effectiveMaxArchiveWorkMs() {
        return Math.max(1, maxArchiveWorkMs < 0 ? 250 : maxArchiveWorkMs);
    }

    public int effectiveCaptureMinY() {
        return Math.min(captureMinY, captureMaxY);
    }

    public int effectiveCaptureMaxY() {
        return Math.max(captureMinY, captureMaxY);
    }

    public int effectiveCaptureHeight() {
        return Math.max(1, effectiveCaptureMaxY() - effectiveCaptureMinY() + 1);
    }

    public String presetDescription() {
        return switch (performancePreset) {
            case SAFE -> net.worldbinder.util.Lang.string("worldbinder.config.preset_desc.safe");
            case BALANCED -> net.worldbinder.util.Lang.string("worldbinder.config.preset_desc.balanced");
            case FAST -> net.worldbinder.util.Lang.string("worldbinder.config.preset_desc.fast");
            case EXTREME -> net.worldbinder.util.Lang.string("worldbinder.config.preset_desc.extreme");
            case CUSTOM -> net.worldbinder.util.Lang.string("worldbinder.config.preset_desc.custom");
        };
    }

    public TargetMinecraftVersion.Entry targetVersion() {
        return TargetMinecraftVersion.resolve(targetMinecraftVersion);
    }

    public String targetVersionLabel() {
        TargetMinecraftVersion.Entry version = targetVersion();
        return version.name() + " • " + net.worldbinder.util.Lang.string(
                TargetMinecraftVersion.profileTranslationKey(version.name())
        );
    }

    public void cycleTargetVersion(boolean backwards) {
        targetMinecraftVersion = backwards
                ? TargetMinecraftVersion.previous(targetMinecraftVersion)
                : TargetMinecraftVersion.next(targetMinecraftVersion);
        save();
    }

    public void setPreset(PerformancePreset preset) {
        applyPreset(preset);
        save();
    }

    public void applyPreset(PerformancePreset preset) {
        PerformancePreset next = preset == null ? PerformancePreset.BALANCED : preset;
        if (performancePreset == PerformancePreset.CUSTOM) {
            rememberCurrentCustomValues();
        }
        performancePreset = next;
        if (next == PerformancePreset.CUSTOM) {
            restoreRememberedCustomValues();
        } else {
            applyPresetValues(next);
        }
    }

    public void rememberCurrentCustomValues() {
        customBlocksPerTick = blocksPerTick;
        customCommandsPerTick = commandsPerTick;
        customTickBudgetMillis = tickBudgetMillis;
        customChunkQueueLimit = chunkQueueLimit;
        customNewChunksPerTick = newChunksPerTick;
        customHotChunksPerTick = hotChunksPerTick;
        customRoamingRadiusChunks = roamingRadiusChunks;
        customVisibleChunkPriorityRadius = visibleChunkPriorityRadius;
    }

    private void restoreRememberedCustomValues() {
        blocksPerTick = customBlocksPerTick;
        commandsPerTick = customCommandsPerTick;
        tickBudgetMillis = customTickBudgetMillis;
        chunkQueueLimit = customChunkQueueLimit;
        newChunksPerTick = customNewChunksPerTick;
        hotChunksPerTick = customHotChunksPerTick;
        roamingRadiusChunks = customRoamingRadiusChunks;
        visibleChunkPriorityRadius = customVisibleChunkPriorityRadius;
    }

    private void applyPresetValues(PerformancePreset preset) {
        blocksPerTick = switch (preset) {
            case SAFE -> 8192;
            case BALANCED -> 65536;
            case FAST -> 262144;
            case EXTREME -> -1;
            case CUSTOM -> customBlocksPerTick;
        };
        commandsPerTick = switch (preset) {
            case SAFE -> 64;
            case BALANCED -> 512;
            case FAST -> 2048;
            case EXTREME -> -1;
            case CUSTOM -> customCommandsPerTick;
        };
        tickBudgetMillis = switch (preset) {
            case SAFE -> 6;
            case BALANCED -> 18;
            case FAST -> 40;
            case EXTREME -> 90;
            case CUSTOM -> customTickBudgetMillis;
        };
        newChunksPerTick = switch (preset) {
            case SAFE -> 4;
            case BALANCED -> 8;
            case FAST -> 16;
            case EXTREME -> 32;
            case CUSTOM -> customNewChunksPerTick;
        };
        hotChunksPerTick = switch (preset) {
            case SAFE -> 1;
            case BALANCED -> 3;
            case FAST -> 6;
            case EXTREME -> 12;
            case CUSTOM -> customHotChunksPerTick;
        };
        chunkQueueLimit = switch (preset) {
            case SAFE -> 256;
            case BALANCED -> 1024;
            case FAST -> 4096;
            case EXTREME -> 16384;
            case CUSTOM -> customChunkQueueLimit;
        };
        roamingRadiusChunks = switch (preset) {
            case SAFE -> 3;
            case BALANCED -> 5;
            case FAST -> 8;
            case EXTREME -> MAX_ROAMING_RADIUS_CHUNKS;
            case CUSTOM -> customRoamingRadiusChunks;
        };
        visibleChunkPriorityRadius = switch (preset) {
            case SAFE -> 1;
            case BALANCED -> 2;
            case FAST -> 4;
            case EXTREME -> 8;
            case CUSTOM -> customVisibleChunkPriorityRadius;
        };
    }

    private WorldBinderConfig normalized() {
        if(captureDefaults==null)captureDefaults=new net.worldbinder.scene.CaptureSettings();
        captureDefaults.normalize();
        if(networkProfiles==null)networkProfiles=new java.util.LinkedHashMap<>();
        networkProfiles.values().removeIf(java.util.Objects::isNull);
        for(var profile:networkProfiles.values()){
            if(profile.backends==null)profile.backends=new java.util.LinkedHashMap<>();
            profile.backends.entrySet().removeIf(e->e.getValue()==null||!e.getKey().equals(e.getValue().id));
            if(profile.captureSettings!=null)profile.captureSettings.normalize();
        }
        messageMode = effectiveMessageMode();
        if (movement == null) movement = new net.worldbinder.movement.MovementSettings();
        movement.normalize();
        if (performancePreset == null) {
            performancePreset = PerformancePreset.BALANCED;
        }
        if (f10MapLayerMode == null) {
            f10MapLayerMode = MapLayerMode.BOTH;
        }
        if (radarLayerMode == null) {
            radarLayerMode = MapLayerMode.BOTH;
        }
        if (radarDetailMode == null) {
            radarDetailMode = RadarDetailMode.AUTO;
        }
        if (resourcePackFallbackMode == null) {
            resourcePackFallbackMode = ResourcePackFallbackMode.LOWER_PROTOCOL_ONLY;
        }
        if (reloadDisplayMode == null || reloadDisplayMode == ReloadDisplayMode.COMPACT
                || !reloadDisplayConfigured && reloadDisplayMode == ReloadDisplayMode.VANILLA) {
            reloadDisplayMode = ReloadDisplayMode.HIDDEN;
        }
        reloadDisplayConfigured = true;
        if (notificationAnchor == null) {
            notificationAnchor = NotificationAnchor.BOTTOM_RIGHT;
        }
        if (notificationScalePercent == 0) {
            notificationScalePercent = DEFAULT_NOTIFICATION_SCALE_PERCENT;
        }
        if (notificationDurationPercent == 0) {
            notificationDurationPercent = DEFAULT_NOTIFICATION_DURATION_PERCENT;
        }
        notificationScalePercent = effectiveNotificationScalePercent();
        notificationDurationPercent = effectiveNotificationDurationPercent();
        bossbarScalePercent = effectiveBossbarScalePercent();
        chunkRadarScalePercent = effectiveChunkRadarScalePercent();
        bossbarWidgetXPercent = effectiveWidgetPositionPercent(bossbarWidgetXPercent);
        bossbarWidgetYPercent = effectiveWidgetPositionPercent(bossbarWidgetYPercent);
        chunkRadarWidgetXPercent = effectiveWidgetPositionPercent(chunkRadarWidgetXPercent);
        chunkRadarWidgetYPercent = effectiveWidgetPositionPercent(chunkRadarWidgetYPercent);
        notificationWidgetXPercent = effectiveWidgetPositionPercent(notificationWidgetXPercent);
        notificationWidgetYPercent = effectiveWidgetPositionPercent(notificationWidgetYPercent);
        movementBadgeScalePercent = Math.max(50, Math.min(180, movementBadgeScalePercent));
        movementBadgeXPercent = effectiveWidgetPositionPercent(movementBadgeXPercent);
        movementBadgeYPercent = effectiveWidgetPositionPercent(movementBadgeYPercent);
        if (defaultArchiveName == null || defaultArchiveName.isBlank()) {
            defaultArchiveName = "worldbinder_export";
        }
        keepRevisions = Math.max(0, Math.min(1_000, keepRevisions));
        targetMinecraftVersion = TargetMinecraftVersion.normalize(targetMinecraftVersion);
        if (gameRulesOverride == null) {
            gameRulesOverride = "";
        }
        uiAccent = effectiveUiAccent();
        uiCustomAccentColor = 0xFF000000 | (uiCustomAccentColor & 0xFFFFFF);
        uiBackdropOpacityPercent = Math.max(20, Math.min(100, uiBackdropOpacityPercent == 0 ? 82 : uiBackdropOpacityPercent));
        uiAnimationSpeedPercent = Math.max(50, Math.min(200, uiAnimationSpeedPercent == 0 ? 100 : uiAnimationSpeedPercent));
        uiSoundVolumePercent = Math.max(0, Math.min(200, uiSoundVolumePercent));
        tooltipDelayMs = Math.max(0, Math.min(1500, tooltipDelayMs));
        movementHudStyle = effectiveMovementHudStyle();
        if (!Double.isFinite(mapZoom)) {
            mapZoom = 2.0D;
        }
        mapZoom = Math.max(0.25D, Math.min(16.0D, mapZoom));
        if (mapBlockColors == null) {
            mapBlockColors = MapBlockColors.AUTO;
        }
        map3dYaw = Double.isFinite(map3dYaw) ? ((map3dYaw % 360.0D) + 360.0D) % 360.0D : 45.0D;
        map3dPitch = Double.isFinite(map3dPitch) ? Math.max(20.0D, Math.min(89.0D, map3dPitch)) : 50.0D;
        map3dHeightPercent = Math.max(25, Math.min(300, map3dHeightPercent));
        if (mapWaypoints == null) {
            mapWaypoints = new java.util.ArrayList<>();
        }
        mapWaypoints.removeIf(java.util.Objects::isNull);
        return this;
    }
}
