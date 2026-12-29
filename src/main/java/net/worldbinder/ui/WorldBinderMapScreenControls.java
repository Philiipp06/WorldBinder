package net.worldbinder.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.worldbinder.WorldBinder;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.render.MapExplorer;
import net.worldbinder.render.MapExporter;
import net.worldbinder.render.MapMarkers;
import net.worldbinder.render.Map3DView;
import net.worldbinder.render.MapExporter3D;
import net.worldbinder.render.MapRenderer3D;
import net.worldbinder.render.MapVoxels;
import net.worldbinder.render.MapWaypoints;
import net.worldbinder.render.BlockMapColors;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.ui.component.WbButton;
import net.worldbinder.ui.component.WbEditBox;
import net.worldbinder.ui.component.WbIcon;
import net.worldbinder.ui.component.WbMotion;
import net.worldbinder.ui.component.WbSounds;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.ui.component.WbTooltips;
import net.worldbinder.util.Chat;
import net.worldbinder.util.Lang;
import java.util.Locale;

/** Buttons, menus and the actions behind them. */
abstract class WorldBinderMapScreenControls extends WorldBinderMapScreenView {
    protected WorldBinderMapScreenControls(Component title) {
        super(title);
    }

    protected static final int DROPDOWN_ROW = 22;

    protected enum Dropdown { NONE, LAYERS, FILTERS, EXPORT }
    private static boolean exportWithStatus;
    protected Dropdown dropdown = Dropdown.NONE;
    private int dropdownX;
    protected WorldBinderRegionScreen regionScreen(){return new WorldBinderRegionScreen(this,scopeDimension());}

    private Button toolbarButton(int x, String key, String tooltipKey, WbIcon icon, boolean labeled, int labeledWidth, Button.OnPress action) {
        Button button = WbButton.create(x, TOOLBAR_Y, labeled ? labeledWidth : 24, TOOLBAR_H, Lang.text(key), Lang.text(tooltipKey), action);
        return labeled ? WbButton.icon(button, icon) : WbButton.iconOnly(button, icon);
    }

    protected void initScaled() {
        String pendingGo = goField == null ? "" : goField.getValue();
        WorldBinderConfig config = WorldBinder.config();
        boolean wideLabels = width >= 880;
        boolean labels = width >= 700;
        int x = MARGIN;
        if(hasDimensions()&&dropdown==Dropdown.NONE)addRenderableWidget(WbButton.create(MARGIN,TOOLBAR_Y+TOOLBAR_H+5,Math.min(310,width-180),20,Lang.text("worldbinder.dimensions.view",scopeDimension()),Lang.text("worldbinder.dimensions.view_help"),b->cycleDimension()));

        Button follow = toolbarButton(x, "worldbinder.map.follow", "worldbinder.map.tooltip.follow", WbIcon.FOLLOW, wideLabels, 72, b -> {
            followPlayer = !followPlayer;
            rebuild();
        });
        WbButton.tab(follow, WbTheme.ACCENT, followPlayer);
        WbTooltips.hint(follow, Component.literal("F"));
        addRenderableWidget(follow);
        x += follow.getWidth() + 4;

        Button center = toolbarButton(x, "worldbinder.map.player", "worldbinder.map.tooltip.player", WbIcon.TARGET, wideLabels, 72, b -> centerOnPlayer(true));
        WbTooltips.hint(center, Lang.text("worldbinder.key.space"));
        addRenderableWidget(center);
        x += center.getWidth() + 4;

        Button origin = toolbarButton(x, "worldbinder.map.origin", "worldbinder.map.tooltip.origin", WbIcon.HOME, wideLabels, 66, b -> jumpToOrigin());
        addRenderableWidget(origin);
        x += origin.getWidth() + 10;

        Button zoomOut = WbButton.iconOnly(WbButton.create(x, TOOLBAR_Y, 22, TOOLBAR_H, Lang.text("worldbinder.map.zoom_out"),
                Lang.text("worldbinder.map.tooltip.zoom_out"), b -> zoomBy(-1, mapX() + mapW() / 2.0, mapY() + mapH() / 2.0)), WbIcon.MINUS);
        WbTooltips.hint(zoomOut, Component.literal("-"));
        addRenderableWidget(zoomOut);
        zoomLabelX = x + 22;
        x += 22 + 44;
        Button zoomIn = WbButton.iconOnly(WbButton.create(x, TOOLBAR_Y, 22, TOOLBAR_H, Lang.text("worldbinder.map.zoom_in"),
                Lang.text("worldbinder.map.tooltip.zoom_in"), b -> zoomBy(1, mapX() + mapW() / 2.0, mapY() + mapH() / 2.0)), WbIcon.PLUS);
        WbTooltips.hint(zoomIn, Component.literal("+"));
        addRenderableWidget(zoomIn);
        x += 22 + 10;

        Button layers = toolbarButton(x, "worldbinder.map.layers", "worldbinder.map.tooltip.layers", WbIcon.LAYERS, labels, 84, b -> toggleDropdown(Dropdown.LAYERS));
        WbButton.dropdown(layers, WbTheme.INFO, dropdown == Dropdown.LAYERS);
        addRenderableWidget(layers);
        int layersX = x;
        x += layers.getWidth() + 4;

        Button filters = toolbarButton(x, "worldbinder.map.filters", "worldbinder.map.tooltip.filters", WbIcon.FILTER, labels, 84, b -> toggleDropdown(Dropdown.FILTERS));
        WbButton.dropdown(filters, activeFilterCount() > 0 ? WbTheme.OK : WbTheme.INFO, dropdown == Dropdown.FILTERS);
        if (activeFilterCount() > 0 && labels) {
            WbButton.badge(filters, Integer.toString(activeFilterCount()));
        }
        addRenderableWidget(filters);
        int filtersX = x;
        x += filters.getWidth() + 4;

        Button explore = toolbarButton(x, "worldbinder.map.explore", "worldbinder.map.tooltip.explore", WbIcon.GLOBE, labels, 84, b -> {
            WorldBinder.config().mapExploreMode = !WorldBinder.config().mapExploreMode;
            WorldBinder.config().save();
            footer(Component.translatable(WorldBinder.config().mapExploreMode ? "worldbinder.map.explore_on" : "worldbinder.map.explore_off"), WbTheme.INFO);
            rebuild();
        });
        WbButton.tab(explore, WbTheme.OK, config.mapExploreMode);
        WbTooltips.hint(explore, Component.literal("E"));
        addRenderableWidget(explore);
        x += explore.getWidth() + 4;

        Button view3d = toolbarButton(x, "worldbinder.map.view3d", "worldbinder.map.tooltip.view3d", WbIcon.CUBE, labels, 56, b -> toggle3d());
        WbButton.tab(view3d, WbTheme.ACCENT_RIGHT, config.map3d);
        WbTooltips.hint(view3d, Component.literal("V"));
        addRenderableWidget(view3d);
        x += view3d.getWidth() + 4;

        Button export = toolbarButton(x, "worldbinder.map.export", "worldbinder.map.tooltip.export", WbIcon.DOWNLOAD, labels, 84, b -> toggleDropdown(Dropdown.EXPORT));
        WbButton.dropdown(export, WbTheme.ACCENT_RIGHT, dropdown == Dropdown.EXPORT);
        export.active = !exporting;
        addRenderableWidget(export);
        int exportX = x;
        x += export.getWidth() + 10;

        int right = width - MARGIN;
        Button close = WbButton.icon(WbButton.quiet(WbButton.create(right - 68, TOOLBAR_Y, 68, TOOLBAR_H, Lang.text("worldbinder.gui.back"),
                Lang.text("worldbinder.tooltip.config.back"), b -> onClose())), WbIcon.BACK);
        WbTooltips.hint(close, Lang.text("worldbinder.key.escape"));
        addRenderableWidget(close);
        right -= 72;
        if (width >= 640) {
            Button sidebar = WbButton.iconOnly(WbButton.create(right - 22, TOOLBAR_Y, 22, TOOLBAR_H, Lang.text("worldbinder.map.sidebar"),
                    Lang.text("worldbinder.map.tooltip.sidebar"), b -> {
                        WorldBinder.config().mapShowSidebar = !WorldBinder.config().mapShowSidebar;
                        rebuild();
                    }), WbIcon.EYE);
            WbButton.tab(sidebar, WbTheme.ACCENT, config.mapShowSidebar);
            WbTooltips.hint(sidebar, Component.literal("H"));
            addRenderableWidget(sidebar);
            right -= 26;
        }
        int goW = 30;
        int fieldW = Math.min(110, right - goW - 4 - x);
        if (fieldW >= 64) {
            goField = new WbEditBox(font, right - goW - 4 - fieldW, TOOLBAR_Y, fieldW, TOOLBAR_H);
            goField.setBordered(false);
            goField.setMaxLength(32);
            goField.setHint(Lang.text("worldbinder.map.go_hint"));
            goField.setValue(pendingGo);
            goField.setTextColor(WbTheme.TEXT_SOFT);
            WbTooltips.register(goField, Lang.text("worldbinder.map.tooltip.go_field"));
            addRenderableWidget(goField);
            addRenderableWidget(WbButton.iconOnly(WbButton.primary(WbButton.create(right - goW, TOOLBAR_Y, goW, TOOLBAR_H, Lang.text("worldbinder.map.go"),
                    Lang.text("worldbinder.map.tooltip.go"), b -> jumpToField())), WbIcon.CHEVRON_RIGHT));
        } else {
            goField = null;
        }

        if (dropdown == Dropdown.LAYERS) {
            addLayerDropdown(layersX);
        } else if (dropdown == Dropdown.FILTERS) {
            addFilterDropdown(filtersX);
        } else if (dropdown == Dropdown.EXPORT) {
            addExportDropdown(exportX);
        }

        if (sidebarVisible()) {
            addSidebarActions();
        }
        if (config.map3d) {
            add3dControls();
        }
    }

    /** Small control cluster at the bottom right of the 3D view: rotate, tilt, height and reset. */
    private void add3dControls() {
        WorldBinderConfig config = WorldBinder.config();
        int size = 20;
        int gap = 3;
        int count = 6;
        int x = mapX() + mapW() - 8 - count * size - (count - 1) * gap;
        int y = mapY() + mapH() - 8 - size;
        Button left = WbButton.iconOnly(WbButton.create(x, y, size, size, Lang.text("worldbinder.map.3d.rotate_left"),
                Lang.text("worldbinder.map.3d.rotate_left.tooltip"), b -> rotate3d(-45.0D)), WbIcon.ROTATE);
        WbTooltips.hint(left, Component.literal(","));
        addRenderableWidget(left);
        x += size + gap;
        Button right = WbButton.iconOnly(WbButton.create(x, y, size, size, Lang.text("worldbinder.map.3d.rotate_right"),
                Lang.text("worldbinder.map.3d.rotate_right.tooltip"), b -> rotate3d(45.0D)), WbIcon.CHEVRON_RIGHT);
        WbTooltips.hint(right, Component.literal("."));
        addRenderableWidget(right);
        x += size + gap;
        Button flatter = WbButton.iconOnly(WbButton.create(x, y, size, size, Lang.text("worldbinder.map.3d.tilt_down"),
                Lang.text("worldbinder.map.3d.tilt_down.tooltip"), b -> tilt3d(-10.0D)), WbIcon.TILT);
        WbTooltips.hint(flatter, Lang.text("worldbinder.key.page_down"));
        addRenderableWidget(flatter);
        x += size + gap;
        Button steeper = WbButton.iconOnly(WbButton.create(x, y, size, size, Lang.text("worldbinder.map.3d.tilt_up"),
                Lang.text("worldbinder.map.3d.tilt_up.tooltip"), b -> tilt3d(10.0D)), WbIcon.CHEVRON_DOWN);
        WbTooltips.hint(steeper, Lang.text("worldbinder.key.page_up"));
        addRenderableWidget(steeper);
        x += size + gap;
        Button height = WbButton.iconOnly(WbButton.create(x, y, size, size, Lang.text("worldbinder.map.3d.height"),
                Lang.text("worldbinder.map.3d.height.tooltip", config.map3dHeightPercent), b -> cycle3dHeight()), WbIcon.MOUNTAIN);
        addRenderableWidget(height);
        x += size + gap;
        Button reset = WbButton.iconOnly(WbButton.create(x, y, size, size, Lang.text("worldbinder.map.3d.reset"),
                Lang.text("worldbinder.map.3d.reset.tooltip"), b -> reset3d()), WbIcon.RESET);
        addRenderableWidget(reset);
    }

    protected int[] dropdownBounds() {
        int y = TOOLBAR_Y + TOOLBAR_H + 4;
        return switch (dropdown) {
            case LAYERS -> new int[] {dropdownX, y, 380, 10 + 14 + 8 * DROPDOWN_ROW + 2};
            case FILTERS -> new int[] {dropdownX, y, 380, 10 + 14 + 7 * DROPDOWN_ROW + 2};
            case EXPORT -> new int[] {dropdownX, y, 230, 10 + 8 * DROPDOWN_ROW + 6};
            case NONE -> new int[] {0, 0, 0, 0};
        };
    }

    private void addLayerDropdown(int x) {
        dropdownX = Math.max(MARGIN, Math.min(x, width - MARGIN - 380));
        WorldBinderConfig config = WorldBinder.config();
        int top = TOOLBAR_Y + TOOLBAR_H + 4 + 5 + 14;
        int colW = 180;
        int left = dropdownX + 6;
        int rightCol = dropdownX + 6 + colW + 8;
        WorldBinderConfig.MapLayerMode[] modes = WorldBinderConfig.MapLayerMode.values();
        WbIcon[] modeIcons = {WbIcon.LAYERS, WbIcon.GRID, WbIcon.MAP};
        for (int i = 0; i < modes.length; i++) {
            WorldBinderConfig.MapLayerMode mode = modes[i];
            Button button = WbButton.create(left, top + i * DROPDOWN_ROW, colW, 20, Component.literal(modeLabel(mode)),
                    Lang.text("worldbinder.map.tooltip.view"), b -> {
                        WorldBinder.config().f10MapLayerMode = mode;
                        rebuild();
                    });
            addRenderableWidget(WbButton.icon(WbButton.tab(button, WbTheme.INFO, effectiveMode() == mode), modeIcons[i]));
        }
        int row = modes.length;
        addRenderableWidget(toggleRow(left, top + row++ * DROPDOWN_ROW, colW, "worldbinder.config.map.hillshade", "worldbinder.tooltip.config.map.hillshade",
                config.mapHillshade, v -> config.mapHillshade = v));
        addRenderableWidget(toggleRow(left, top + row++ * DROPDOWN_ROW, colW, "worldbinder.config.map.grid", "worldbinder.tooltip.config.map.grid",
                config.mapShowGrid, v -> config.mapShowGrid = v));
        addRenderableWidget(toggleRow(left, top + row++ * DROPDOWN_ROW, colW, "worldbinder.config.map.status", "worldbinder.tooltip.config.map.status",
                config.mapShowStatusOverlay, v -> config.mapShowStatusOverlay = v));
        WorldBinderConfig.MapBlockColors colors = config.mapBlockColors;
        addRenderableWidget(WbButton.icon(WbButton.create(left, top + row * DROPDOWN_ROW, colW, 20,
                Lang.text("worldbinder.map.layer.block_colors", Lang.string("worldbinder.map.block_colors." + colors.name().toLowerCase(Locale.ROOT))),
                Lang.text("worldbinder.map.layer.block_colors.tooltip"), b -> cycleBlockColors()), WbIcon.PALETTE));

        int r = 0;
        addRenderableWidget(markerRow(rightCol, top + r++ * DROPDOWN_ROW, colW, MapMarkers.Kind.PLAYER, "worldbinder.config.map.players", config.mapShowPlayers, v -> config.mapShowPlayers = v));
        addRenderableWidget(markerRow(rightCol, top + r++ * DROPDOWN_ROW, colW, MapMarkers.Kind.HOSTILE, "worldbinder.map.layer.hostile", config.mapShowHostile, v -> config.mapShowHostile = v));
        addRenderableWidget(markerRow(rightCol, top + r++ * DROPDOWN_ROW, colW, MapMarkers.Kind.PASSIVE, "worldbinder.map.layer.passive", config.mapShowPassive, v -> config.mapShowPassive = v));
        addRenderableWidget(markerRow(rightCol, top + r++ * DROPDOWN_ROW, colW, MapMarkers.Kind.ITEM, "worldbinder.map.layer.items", config.mapShowItems, v -> config.mapShowItems = v));
        addRenderableWidget(markerRow(rightCol, top + r++ * DROPDOWN_ROW, colW, MapMarkers.Kind.OTHER, "worldbinder.map.layer.other", config.mapShowOtherEntities, v -> config.mapShowOtherEntities = v));
        Button waypoints = toggleRow(rightCol, top + r++ * DROPDOWN_ROW, colW, "worldbinder.map.layer.waypoints", "worldbinder.map.layer.waypoints.tooltip",
                config.mapShowWaypoints, v -> config.mapShowWaypoints = v);
        int waypointCount = MapWaypoints.current().size();
        if (waypointCount > 0) WbButton.badge(waypoints, Integer.toString(waypointCount));
        addRenderableWidget(waypoints);
        addRenderableWidget(WbButton.icon(toggleRow(rightCol, top + r++ * DROPDOWN_ROW, colW, "worldbinder.map.layer.invisible", "worldbinder.map.layer.invisible.tooltip",
                config.mapShowInvisibleBlocks, v -> {
                    config.mapShowInvisibleBlocks = v;
                    config.save();
                    MapVoxels.get().clear();
                    MapExplorer.get().clear();
                    Map3DView.shared().invalidate();
                }), WbIcon.EYE));
        addRenderableWidget(toggleRow(rightCol, top + r * DROPDOWN_ROW, colW, "worldbinder.map.layer.limit", "worldbinder.map.tooltip.limit",
                config.mapLimitPanning, v -> config.mapLimitPanning = v));
    }

    private void addFilterDropdown(int x) {
        dropdownX = Math.max(MARGIN, Math.min(x, width - MARGIN - 380));
        int top = TOOLBAR_Y + TOOLBAR_H + 4 + 5 + 14;
        int colW = 180;
        int left = dropdownX + 6;
        int rightCol = dropdownX + 6 + colW + 8;
        int row = 0;
        for (StatusFilter filter : StatusFilter.values()) {
            Button button = filterRow(left, top + row++ * DROPDOWN_ROW, colW, filter.key, filter.key + ".tooltip", filter.icon,
                    STATUS_FILTERS.contains(filter), v -> {
                        if (v) STATUS_FILTERS.add(filter); else STATUS_FILTERS.remove(filter);
                    });
            String count = statusCount(filter);
            if (count != null) WbButton.badge(button, count);
            addRenderableWidget(button);
        }
        row = 0;
        for (ContentFilter filter : ContentFilter.values()) {
            Button button = filterRow(rightCol, top + row++ * DROPDOWN_ROW, colW, filter.key, filter.key + ".tooltip", filter.icon,
                    CONTENT_FILTERS.contains(filter), v -> {
                        if (v) CONTENT_FILTERS.add(filter); else CONTENT_FILTERS.remove(filter);
                    });
            String count = contentCount(filter);
            if (count != null) WbButton.badge(button, count);
            addRenderableWidget(button);
        }
        int actionY = top + 5 * DROPDOWN_ROW + 2;
        int third = (380 - 12 - 8) / 3;
        addRenderableWidget(toggleRow(left, actionY, third, "worldbinder.map.filter.invert", "worldbinder.map.filter.invert.tooltip", filterInvert, v -> filterInvert = v));
        addRenderableWidget(toggleRow(left + third + 4, actionY, third, "worldbinder.map.filter.hide", "worldbinder.map.filter.hide.tooltip", filterHide, v -> filterHide = v));
        addRenderableWidget(WbButton.icon(WbButton.quiet(WbButton.create(left + (third + 4) * 2, actionY, third, 20, Lang.text("worldbinder.map.clear_filters"),
                Lang.text("worldbinder.map.tooltip.clear_filters"), b -> clearFilters())), WbIcon.RESET));
        Button rescan = WbButton.icon(WbButton.create(left, actionY + DROPDOWN_ROW, 380 - 12, 20, Lang.text("worldbinder.map.rescan_stale", statStale),
                Lang.text("worldbinder.map.rescan_stale.tooltip"), b -> {
                    boolean started = liveView() && WorldBinderClient.capture().rescanStaleChunks();
                    footer(Lang.text(started ? "worldbinder.map.rescan_stale.started" : "worldbinder.map.rescan_stale.unavailable"), started ? WbTheme.OK : WbTheme.WARN);
                }), WbIcon.RESET);
        rescan.active = statStale > 0 && liveView();
        addRenderableWidget(rescan);
    }

    private void addExportDropdown(int x) {
        dropdownX = Math.max(MARGIN, Math.min(x, width - MARGIN - 230));
        int top = TOOLBAR_Y + TOOLBAR_H + 4 + 5;
        int w = 218;
        int left = dropdownX + 6;
        addRenderableWidget(WbButton.create(left,top+DROPDOWN_ROW*6+6,w,20,Lang.text("worldbinder.area.select_map"),Lang.text("worldbinder.area.drag_hint"),b->{selectingArea=true;dropdown=Dropdown.NONE;WorldBinder.config().map3d=false;rebuild();}));
        addRenderableWidget(WbButton.create(left,top+DROPDOWN_ROW*7+6,w,20,Lang.text("worldbinder.area.title"),Lang.text("worldbinder.area.real_blocks"),b->net.worldbinder.compat.ClientCompat.setScreen(minecraft,regionScreen())));
        addRenderableWidget(WbButton.icon(WbButton.create(left, top, w, 20, Lang.text("worldbinder.map.export.full"),
                Lang.text("worldbinder.map.export.full.tooltip"), b -> startExport(MapExporter.Mode.FULL)), WbIcon.MAP));
        addRenderableWidget(WbButton.icon(WbButton.create(left, top + DROPDOWN_ROW, w, 20, Lang.text("worldbinder.map.export.tiles"),
                Lang.text("worldbinder.map.export.tiles.tooltip"), b -> startExport(MapExporter.Mode.TILES)), WbIcon.GRID));
        addRenderableWidget(toggleRow(left, top + DROPDOWN_ROW * 2, w, "worldbinder.map.export.status", "worldbinder.map.export.status.tooltip",
                exportWithStatus, v -> exportWithStatus = v));
        addRenderableWidget(WbButton.icon(WbButton.create(left, top + DROPDOWN_ROW * 3 + 6, w, 20, Lang.text("worldbinder.map.export.model"),
                Lang.text("worldbinder.map.export.model.tooltip"), b -> startExport3d(MapExporter3D.Mode.MODEL)), WbIcon.CUBE));
        addRenderableWidget(WbButton.icon(WbButton.create(left, top + DROPDOWN_ROW * 4 + 6, w, 20, Lang.text("worldbinder.map.export.render"),
                Lang.text("worldbinder.map.export.render.tooltip"), b -> startExport3d(MapExporter3D.Mode.RENDER)), WbIcon.MOUNTAIN));
        addRenderableWidget(WbButton.icon(WbButton.quiet(WbButton.create(left, top + DROPDOWN_ROW * 5 + 6, w, 20, Lang.text("worldbinder.map.export.folder"),
                Lang.text("worldbinder.map.export.folder.tooltip"), b -> {
                    java.nio.file.Path folder = WorldBinderPaths.RECOVERY_ROOT.resolve("map_exports");
                    try {
                        java.nio.file.Files.createDirectories(folder);
                    } catch (java.io.IOException ignored) {
                        // PathOpener reports missing folders itself.
                    }
                    net.worldbinder.util.PathOpener.open(folder);
                })), WbIcon.FOLDER));
    }

    private Button toggleRow(int x, int y, int w, String key, String tooltipKey, boolean value, java.util.function.Consumer<Boolean> setter) {
        Button button = WbButton.create(x, y, w, 20, Lang.text(key), Lang.text(tooltipKey), b -> {
            boolean next = !WbButton.isSelected(b);
            setter.accept(next);
            WbButton.selected(b, next);
            lastSyncSignature = Long.MIN_VALUE;
        });
        return WbButton.toggle(button, WbTheme.ACCENT, value);
    }

    private Button markerRow(int x, int y, int w, MapMarkers.Kind kind, String key, boolean value, java.util.function.Consumer<Boolean> setter) {
        Button button = toggleRow(x, y, w, key, "worldbinder.map.tooltip.marker", value, setter);
        WbButton.style(button, WbButton.Style.TOGGLE, kind.color, value);
        Integer count = nearbyEntities.get(kind);
        if (count != null && count > 0) {
            WbButton.badge(button, Integer.toString(count));
        }
        return button;
    }

    private Button filterRow(int x, int y, int w, String key, String tooltipKey, WbIcon icon, boolean value, java.util.function.Consumer<Boolean> setter) {
        Button button = WbButton.create(x, y, w, 20, Lang.text(key), Lang.text(tooltipKey), b -> {
            boolean next = !WbButton.isSelected(b);
            setter.accept(next);
            WbButton.selected(b, next);
        });
        return WbButton.icon(WbButton.tab(button, WbTheme.OK, value), icon);
    }

    private void addSidebarActions() {
        if (selectedChunk == Long.MIN_VALUE) {
            return;
        }
        int x = sidebarX() + 10;
        int w = SIDEBAR_W - 20;
        int y = selectedCardY() + 150;
        if (y + 22 > mapY() + mapH()) {
            return;
        }
        int bw = (w - 8) / 3;
        addRenderableWidget(WbButton.icon(WbButton.create(x, y, bw, 20, Lang.text("worldbinder.map.action.rescan"),
                Lang.text("worldbinder.map.tooltip.rescan"), b -> queueSelectedRescan()), WbIcon.RECOVERY));
        addRenderableWidget(WbButton.icon(WbButton.create(x + bw + 4, y, bw, 20, Lang.text("worldbinder.map.action.copy"),
                Lang.text("worldbinder.map.tooltip.copy"), b -> copySelectedChunkCenter()), WbIcon.COPY));
        addRenderableWidget(WbButton.icon(WbButton.create(x + (bw + 4) * 2, y, bw, 20, Lang.text("worldbinder.map.action.center"),
                Lang.text("worldbinder.map.tooltip.center"), b -> centerOnChunk(selectedChunk)), WbIcon.TARGET));
    }

    private void toggleDropdown(Dropdown target) {
        dropdown = dropdown == target ? Dropdown.NONE : target;
        rebuild();
    }

    protected void toggle3d() {
        WorldBinderConfig config = WorldBinder.config();
        boolean entering = !config.map3d || transitionToFlat && transitioning();
        boolean animate = !WbMotion.reduced();
        if (entering) {
            config.map3d = true;
            config.save();
            transitionToFlat = false;
            transitionStart = animate ? System.nanoTime() : 0L;
        } else if (animate) {
            transitionToFlat = true;
            transitionStart = System.nanoTime();
        } else {
            config.map3d = false;
            config.save();
            Map3DView.shared().reset();
        }
        Map3DView.shared().invalidate();
        WbSounds.toggle(entering);
        footer(Component.translatable(entering ? "worldbinder.map.3d.on" : "worldbinder.map.3d.off"), WbTheme.ACCENT_RIGHT);
        rebuild();
    }

    protected void rotate3d(double degrees) {
        WorldBinderConfig config = WorldBinder.config();
        config.map3dYaw = (((config.map3dYaw + degrees) % 360.0D) + 360.0D) % 360.0D;
        WbSounds.sliderTick();
    }

    protected void tilt3d(double degrees) {
        WorldBinderConfig config = WorldBinder.config();
        config.map3dPitch = Math.max(20.0D, Math.min(89.0D, config.map3dPitch + degrees));
        WbSounds.sliderTick();
    }

    private void cycle3dHeight() {
        WorldBinderConfig config = WorldBinder.config();
        int[] steps = {50, 100, 150, 200, 300};
        int next = steps[0];
        for (int step : steps) {
            if (step > config.map3dHeightPercent) {
                next = step;
                break;
            }
        }
        config.map3dHeightPercent = next;
        footer(Component.translatable("worldbinder.map.3d.height_set", next), WbTheme.ACCENT_RIGHT);
        WbSounds.click();
        rebuild();
    }

    private void reset3d() {
        WorldBinderConfig config = WorldBinder.config();
        config.map3dYaw = 45.0D;
        config.map3dPitch = 50.0D;
        config.map3dHeightPercent = 100;
        WbSounds.click();
        rebuild();
    }

    private void cycleBlockColors() {
        WorldBinderConfig config = WorldBinder.config();
        WorldBinderConfig.MapBlockColors[] values = WorldBinderConfig.MapBlockColors.values();
        config.mapBlockColors = values[(config.mapBlockColors.ordinal() + 1) % values.length];
        config.save();
        BlockMapColors.invalidate();
        // explored chunks are sampled again with the new colors; captured chunks keep their recorded colors
        MapExplorer.get().clear();
        lastSyncSignature = Long.MIN_VALUE;
        footer(Component.translatable("worldbinder.map.block_colors_set",
                Lang.string("worldbinder.map.block_colors." + config.mapBlockColors.name().toLowerCase(Locale.ROOT))), WbTheme.INFO);
        WbSounds.click();
        rebuild();
    }

    private void startExport3d(MapExporter3D.Mode mode) {
        if (exporting) {
            return;
        }
        if (cachedSnapshots.isEmpty() && exploredCount() == 0) {
            footer(Component.translatable("worldbinder.map.export.empty"), WbTheme.WARN);
            WbSounds.warning();
            return;
        }
        exporting = true;
        dropdown = Dropdown.NONE;
        rebuild();
        MapRenderer3D.Camera camera = camera3d();
        MapExporter3D.export(cachedSnapshots, mode, camera, mapW(), mapH(), WorldBinder.config().mapHillshade,liveView()).whenComplete((result, error) ->
                Minecraft.getInstance().execute(() -> {
                    exporting = false;
                    if (error == null) {
                        footer(Component.translatable(mode == MapExporter3D.Mode.MODEL ? "worldbinder.map.export.model_done" : "worldbinder.map.export.render_done",
                                result.chunks()), WbTheme.OK);
                        Chat.info(Lang.string("worldbinder.map.export.done_chat", result.path().toAbsolutePath()));
                        WbSounds.success();
                        net.worldbinder.util.PathOpener.open(result.path().getParent());
                    } else {
                        footer(Component.translatable("worldbinder.map.export.failed"), WbTheme.ERROR);
                        Chat.error(Lang.string("worldbinder.map.export.failed"));
                        WorldBinder.LOGGER.warn("Live map 3D export failed", error);
                        WbSounds.error();
                    }
                    if (minecraft != null && net.worldbinder.compat.ClientCompat.screen(minecraft) == this) {
                        rebuild();
                    }
                }));
    }

    protected void addWaypointAtHover() {
        Minecraft mc = Minecraft.getInstance();
        int x;
        int z;
        if (hoverValid) {
            x = hoverBlockX;
            z = hoverBlockZ;
        } else if (liveView()&&mc.player != null) {
            x = mc.player.getBlockX();
            z = mc.player.getBlockZ();
        } else {
            return;
        }
        int y = (int) Math.floor(heightAtBlock(x, z)) + 1;
        WorldBinderConfig.MapWaypoint point = MapWaypoints.add(x, y, z);
        if (point == null) {
            footer(Component.translatable("worldbinder.map.waypoint.limit", MapWaypoints.MAX_PER_WORLD), WbTheme.WARN);
            WbSounds.warning();
            return;
        }
        WorldBinder.config().mapShowWaypoints = true;
        footer(Component.translatable("worldbinder.map.waypoint.added", point.name, x, y, z), WbTheme.OK);
        WbSounds.mapPing();
    }

    // ------------------------------------------------------------------ actions

    protected void footer(Component message, int accent) {
        footerMessage = message;
        footerAccent = accent;
        footerMessageMillis = System.currentTimeMillis();
    }

    private void startExport(MapExporter.Mode mode) {
        if (exporting) {
            return;
        }
        if (cachedSnapshots.isEmpty() && exploredCount() == 0) {
            footer(Component.translatable("worldbinder.map.export.empty"), WbTheme.WARN);
            WbSounds.warning();
            return;
        }
        exporting = true;
        dropdown = Dropdown.NONE;
        rebuild();
        java.util.function.LongToIntFunction status = exportWithStatus ? key -> statusTint(statusOf(key), false) : null;
        MapExporter.export(cachedSnapshots, mode, WorldBinder.config().mapHillshade, status,liveView()).whenComplete((result, error) ->
                Minecraft.getInstance().execute(() -> {
                    exporting = false;
                    if (error == null) {
                        footer(Component.translatable("worldbinder.map.export.done", result.files(), result.chunks()), WbTheme.OK);
                        Chat.info(Lang.string("worldbinder.map.export.done_chat", result.path().toAbsolutePath()));
                        WbSounds.success();
                        net.worldbinder.util.PathOpener.open(result.path());
                    } else {
                        footer(Component.translatable("worldbinder.map.export.failed"), WbTheme.ERROR);
                        Chat.error(Lang.string("worldbinder.map.export.failed"));
                        WorldBinder.LOGGER.warn("Live map export failed", error);
                        WbSounds.error();
                    }
                    if (minecraft != null && net.worldbinder.compat.ClientCompat.screen(minecraft) == this) {
                        rebuild();
                    }
                }));
    }

    protected void jumpToField() {
        if (goField == null) {
            return;
        }
        String[] parts = goField.getValue().trim().replace(',', ' ').split("\\s+");
        try {
            double x;
            double z;
            if (parts.length >= 3) {
                x = Double.parseDouble(parts[0]);
                z = Double.parseDouble(parts[2]);
            } else if (parts.length == 2) {
                x = Double.parseDouble(parts[0]);
                z = Double.parseDouble(parts[1]);
            } else {
                WbSounds.error();
                return;
            }
            setFollow(false);
            targetCamX = x;
            targetCamZ = z;
            WbSounds.mapPing();
        } catch (NumberFormatException ignored) {
            WbSounds.error();
        }
    }

    private void jumpToOrigin() {
        ChunkSnapshot first = WorldBinderClient.capture().chunkSnapshotsView().values().stream().findFirst().orElse(null);
        if (first != null) {
            setFollow(false);
            targetCamX = first.chunkX * 16 + 8;
            targetCamZ = first.chunkZ * 16 + 8;
        } else if (cachedBounds != null) {
            setFollow(false);
            targetCamX = (cachedBounds[0] + cachedBounds[2] + 1) * 8.0;
            targetCamZ = (cachedBounds[1] + cachedBounds[3] + 1) * 8.0;
        }
    }

    private void queueSelectedRescan() {
        if(!liveView()){footer(Lang.text("worldbinder.dimensions.read_only"),WbTheme.INFO);return;}
        if (selectedChunk != Long.MIN_VALUE) {
            WorldBinderClient.capture().queueChunkForRescan(chunkX(selectedChunk), chunkZ(selectedChunk));
            footer(Component.translatable("worldbinder.map.rescan_queued", chunkX(selectedChunk), chunkZ(selectedChunk)), WbTheme.OK);
            WbSounds.mapPing();
        }
    }

    protected void copySelectedChunkCenter() {
        int x = (chunkX(selectedChunk) << 4) + 8;
        int z = (chunkZ(selectedChunk) << 4) + 8;
        int y = 80;
        Minecraft mc = Minecraft.getInstance();
        String height = heightAt(lookup.apply(selectedChunk), x, z);
        if (!height.equals("?")) {
            y = Integer.parseInt(height) + 1;
        } else if (liveView()&&mc.player != null) {
            y = mc.player.blockPosition().getY();
        }
        String coordinate = x + " " + y + " " + z;
        mc.keyboardHandler.setClipboard(coordinate);
        footer(Component.translatable("worldbinder.chat.copied_chunk_center", coordinate), WbTheme.OK);
        Chat.info(Lang.string("worldbinder.chat.copied_chunk_center", coordinate));
    }

    private void clearFilters() {
        STATUS_FILTERS.clear();
        CONTENT_FILTERS.clear();
        filterInvert = false;
        filterHide = false;
        rebuild();
    }
}
