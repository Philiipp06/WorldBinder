package net.worldbinder.ui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.worldbinder.WorldBinder;
import net.worldbinder.capture.SceneCaptureService;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.render.MapMarkers;
import net.worldbinder.render.MapRenderer3D;
import net.worldbinder.render.MapWaypoints;
import net.worldbinder.scene.ChunkCaptureStatus;
import net.worldbinder.ui.component.WbChrome;
import net.worldbinder.ui.component.WbLayout;
import net.worldbinder.ui.component.WbMotion;
import net.worldbinder.ui.component.WbSounds;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.ui.component.WbTooltips;
import net.worldbinder.ui.component.WbTransition;
import net.worldbinder.util.Lang;
import java.util.List;

/**
 * WorldBinder live map (F10). Terrain is rendered from cached region textures with optional relief shading,
 * the capture status is a second texture layer, and all panels only refresh when the map data changes.
 * Explore mode adds loaded chunks without capturing, entities can be shown as markers, and the map can be
 * exported as a PNG or as region tiles.
 */
public final class WorldBinderMapScreen extends WorldBinderMapScreenControls {

    private final Screen parent;
    private double dragDistance;

    public WorldBinderMapScreen(Screen parent) {
        super(Component.translatable("worldbinder.map.title"));
        this.parent = parent;
        double stored = WorldBinder.config().mapZoom;
        this.zoom = this.targetZoom = clampZoom(Double.isFinite(stored) ? stored : 2.0D);
    }

    @Override
    protected void init() {
        int realWidth = width;
        int realHeight = height;
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
            initScaled();
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }

    private boolean rightClickShift;

    /** Right click on the map: removes a hovered waypoint, Shift places one, otherwise queues a chunk rescan. */
    private void rightClickMap(double vx, double vy, boolean shift) {
        if(!liveView()){footer(Lang.text("worldbinder.dimensions.read_only"),WbTheme.INFO);return;}
        if (hoveredWaypoint != null) {
            String label = MapWaypoints.label(hoveredWaypoint);
            MapWaypoints.remove(hoveredWaypoint);
            hoveredWaypoint = null;
            footer(Component.translatable("worldbinder.map.waypoint.removed", label), WbTheme.WARN);
            WbSounds.click();
            return;
        }
        if (shift) {
            addWaypointAtHover();
            return;
        }
        long key = chunkUnderCursor(vx, vy);
        if (key == Long.MIN_VALUE) {
            return;
        }
        selectedChunk = key;
        WorldBinderClient.capture().queueChunkForRescan(chunkX(key), chunkZ(key));
        footer(Component.translatable("worldbinder.map.rescan_queued", chunkX(key), chunkZ(key)), WbTheme.OK);
        WbSounds.mapPing();
        rebuild();
    }

    // ------------------------------------------------------------------ rendering

    @Override protected void extractFrame(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        int realWidth = width;
        int realHeight = height;
        boolean transition = WbTransition.begin(context, this, realWidth, realHeight);
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        int vmx = uiScale.toVirtualX(mouseX);
        int vmy = uiScale.toVirtualY(mouseY);
        context.fill(0, 0, realWidth, realHeight, WbTheme.BACKDROP);
        context.pose().pushMatrix();
        context.pose().translate(uiScale.offsetX(), uiScale.offsetY());
        context.pose().scale(uiScale.scale(), uiScale.scale());
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        List<String> hoverLines = null;
        String hoverTitle = null;
        int hoverAccent = WbTheme.ACCENT;
        try {
            WbChrome.drawBackdrop(context, width, height);
            renderResolution = Math.max(1.0D, Math.min(2.0D, uiScale.scale() * (minecraft == null ? 1 : minecraft.getWindow().getGuiScale())));
            SceneCaptureService capture = WorldBinderClient.capture();
            refreshData(capture);
            updateCamera();

            drawToolbarChrome(context);
            drawMap(context, capture, vmx, vmy);
            if (sidebarVisible()) {
                drawSidebar(context, capture);
            }
            drawFooter(context);

            if (dropdown != Dropdown.NONE) {
                context.nextStratum();
                drawDropdownChrome(context);
            }
            super.extractFrame(context, vmx, vmy, delta);

            if (!dragging && dropdown == Dropdown.NONE && insideMap(vmx, vmy)) {
                if (hoveredWaypoint != null) {
                    hoverTitle = MapWaypoints.label(hoveredWaypoint);
                    hoverLines = waypointDetails(hoveredWaypoint);
                    hoverAccent = hoveredWaypoint.color;
                } else if (hoveredEntity != null) {
                    MapMarkers.Kind kind = MapMarkers.kind(hoveredEntity);
                    hoverTitle = hoveredEntity.getName().getString();
                    hoverLines = entityDetails(hoveredEntity, kind);
                    hoverAccent = kind.color;
                } else if (hoverValid) {
                    long key = ChunkPos.pack(Math.floorDiv(hoverBlockX, 16), Math.floorDiv(hoverBlockZ, 16));
                    ChunkCaptureStatus status = statusOf(key);
                    hoverTitle = Lang.string("worldbinder.map.tooltip.chunk_line", chunkX(key), chunkZ(key));
                    hoverLines = hoverDetails(key, status);
                    hoverAccent = statusColor(status);
                }
            }
        } finally {
            width = realWidth;
            height = realHeight;
            context.pose().popMatrix();
        }
        if (hoverLines != null) {
            WbTooltips.drawCard(context, font, hoverTitle, hoverLines, hoverAccent, mouseX, mouseY, realWidth, realHeight);
        } else {
            WbTooltips.showHovered(this, context, font, vmx, vmy, mouseX, mouseY);
        }
        WbTransition.end(context, transition);
        WbTransition.veil(context, this, realWidth, realHeight);
    }

    private void drawDropdownChrome(GuiGraphicsExtractor context) {
        int[] b = dropdownBounds();
        int accent = dropdown == Dropdown.EXPORT ? WbTheme.ACCENT_RIGHT : dropdown == Dropdown.FILTERS ? WbTheme.OK : WbTheme.INFO;
        WbChrome.softShadow(context, b[0], b[1], b[2], b[3], 0xB0);
        WbChrome.rounded(context, b[0], b[1], b[2], b[3], WbMotion.mix(WbTheme.panelBorder(), accent, 0.4F));
        WbChrome.roundedGradient(context, b[0] + 1, b[1] + 1, b[2] - 2, b[3] - 2, WbTheme.PANEL_TOP, WbTheme.PANEL_INNER);
        context.fill(b[0] + 2, b[1] + 1, b[0] + b[2] - 2, b[1] + 2, accent);
        if (dropdown == Dropdown.LAYERS || dropdown == Dropdown.FILTERS) {
            String left = Lang.string(dropdown == Dropdown.LAYERS ? "worldbinder.map.layer.header_map" : "worldbinder.map.filter.header_status");
            String right = Lang.string(dropdown == Dropdown.LAYERS ? "worldbinder.map.layer.header_markers" : "worldbinder.map.filter.header_content");
            context.text(font, Component.literal(left).withStyle(ChatFormatting.BOLD), b[0] + 10, b[1] + 7, WbTheme.TEXT_MUTED, false);
            context.text(font, Component.literal(right).withStyle(ChatFormatting.BOLD), b[0] + 10 + 188, b[1] + 7, WbTheme.TEXT_MUTED, false);
            context.fill(b[0] + 190, b[1] + 8, b[0] + 191, b[1] + b[3] - (dropdown == Dropdown.FILTERS ? 30 : 6), WbTheme.divider());
            if (dropdown == Dropdown.FILTERS) {
                context.fill(b[0] + 8, b[1] + b[3] - 28, b[0] + b[2] - 8, b[1] + b[3] - 27, WbTheme.divider());
            }
        }
        if (dropdown == Dropdown.EXPORT) {
            int dividerY = b[1] + 5 + DROPDOWN_ROW * 3 + 1;
            context.fill(b[0] + 8, dividerY, b[0] + b[2] - 8, dividerY + 1, WbTheme.divider());
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        WbLayout.UiScale uiScale = WbLayout.uiScale(width, height);
        double vx = uiScale.toVirtualX(mouseX);
        double vy = uiScale.toVirtualY(mouseY);
        int realWidth = width;
        int realHeight = height;
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
            if (insideMap(vx, vy) && dropdown == Dropdown.NONE && verticalAmount != 0) {
                if (WorldBinder.config().map3d) {
                    zoomBy(verticalAmount > 0 ? 1 : -1, mapX() + mapW() / 2.0, mapY() + mapH() / 2.0);
                } else {
                    zoomBy(verticalAmount > 0 ? 1 : -1, vx, vy);
                }
                return true;
            }
            return super.mouseScrolled(vx, vy, horizontalAmount, verticalAmount);
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        MouseButtonEvent virtualEvent = WbLayout.virtualMouseEvent(event, width, height);
        int realWidth = width;
        int realHeight = height;
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
            double vx = virtualEvent.x();
            double vy = virtualEvent.y();
            if (dropdown != Dropdown.NONE) {
                int[] b = dropdownBounds();
                boolean insidePanel = vx >= b[0] && vx <= b[0] + b[2] && vy >= b[1] && vy <= b[1] + b[3];
                if (!insidePanel && vy > TOOLBAR_Y + TOOLBAR_H) {
                    dropdown = Dropdown.NONE;
                    rebuild();
                    WbSounds.dropdown(false);
                    return true;
                }
            }
            if (super.mouseClicked(virtualEvent, doubleClick)) {
                return true;
            }
            if (insideMap(vx, vy)) {
                long key = chunkUnderCursor(vx, vy);
                if (virtualEvent.button() == net.worldbinder.compat.ClientCompat.mouseRight()) {
                    if (WorldBinder.config().map3d) {
                        // right drag rotates and tilts; a plain right click acts on release
                        rotating = true;
                        dragDistance = 0;
                        rightClickShift = virtualEvent.hasShiftDown();
                        return true;
                    }
                    rightClickMap(vx, vy, virtualEvent.hasShiftDown());
                    return true;
                }
                if (virtualEvent.button() == net.worldbinder.compat.ClientCompat.mouseMiddle()) {
                    addWaypointAtHover();
                    return true;
                }
                if (virtualEvent.button() == net.worldbinder.compat.ClientCompat.mouseLeft()) {
                    if(selectingArea){areaDragging=true;areaStartX=(int)Math.floor(blockAtScreenX(vx));areaStartZ=(int)Math.floor(blockAtScreenY(vy));updateArea(vx,vy);return true;}
                    dragging = true;
                    dragDistance = 0;
                    if (doubleClick && key != Long.MIN_VALUE) {
                        centerOnChunk(key);
                    }
                    return true;
                }
            }
            return false;
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double offsetX, double offsetY) {
        if(areaDragging){var point=WbLayout.virtualMouseEvent(event,width,height);int realWidth=width,realHeight=height;var scale=WbLayout.uiScale(width,height);width=scale.virtualWidth();height=scale.virtualHeight();try{updateArea(point.x(),point.y());}finally{width=realWidth;height=realHeight;}return true;}
        WbLayout.UiScale uiScale = WbLayout.uiScale(width, height);
        if (rotating) {
            double dx = uiScale.toVirtualDelta(offsetX);
            double dy = uiScale.toVirtualDelta(offsetY);
            dragDistance += Math.abs(dx) + Math.abs(dy);
            if (dragDistance > 2.0D) {
                WorldBinderConfig config = WorldBinder.config();
                config.map3dYaw = (((config.map3dYaw + dx * 0.5D) % 360.0D) + 360.0D) % 360.0D;
                config.map3dPitch = Math.max(20.0D, Math.min(89.0D, config.map3dPitch - dy * 0.35D));
            }
            return true;
        }
        if (dragging) {
            double dx = uiScale.toVirtualDelta(offsetX);
            double dy = uiScale.toVirtualDelta(offsetY);
            dragDistance += Math.abs(dx) + Math.abs(dy);
            if (dragDistance > 2.0D) {
                if (followPlayer) {
                    followPlayer = false;
                    rebuild();
                }
                if (WorldBinder.config().map3d) {
                    double[] moved = MapRenderer3D.panTarget(new MapRenderer3D.Camera(targetCamX, targetCamZ, 0, WorldBinder.config().map3dYaw,
                            WorldBinder.config().map3dPitch, zoom, 1.0D), dx, dy);
                    targetCamX = moved[0];
                    targetCamZ = moved[1];
                } else {
                    targetCamX -= dx / zoom;
                    targetCamZ -= dy / zoom;
                }
            }
            return true;
        }
        return super.mouseDragged(WbLayout.virtualMouseEvent(event, width, height), uiScale.toVirtualDelta(offsetX), uiScale.toVirtualDelta(offsetY));
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        MouseButtonEvent virtualEvent = WbLayout.virtualMouseEvent(event, width, height);
        if(areaDragging){
            int realWidth=width,realHeight=height;var scale=WbLayout.uiScale(width,height);width=scale.virtualWidth();height=scale.virtualHeight();
            try{updateArea(virtualEvent.x(),virtualEvent.y());}finally{width=realWidth;height=realHeight;}
            areaDragging=false;selectingArea=false;net.worldbinder.compat.ClientCompat.setScreen(minecraft,regionScreen());return true;
        }
        if (rotating) {
            rotating = false;
            WorldBinder.config().save();
            if (dragDistance <= 2.0D) {
                int realWidth = width;
                int realHeight = height;
                WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
                width = uiScale.virtualWidth();
                height = uiScale.virtualHeight();
                try {
                    rightClickMap(virtualEvent.x(), virtualEvent.y(), rightClickShift);
                } finally {
                    width = realWidth;
                    height = realHeight;
                }
            }
            return true;
        }
        if (dragging) {
            dragging = false;
            if (dragDistance <= 2.0D) {
                int realWidth = width;
                int realHeight = height;
                WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
                width = uiScale.virtualWidth();
                height = uiScale.virtualHeight();
                try {
                    long key = chunkUnderCursor(virtualEvent.x(), virtualEvent.y());
                    if (key != Long.MIN_VALUE) {
                        selectedChunk = selectedChunk == key ? Long.MIN_VALUE : key;
                    }
                    WbSounds.click();
                    rebuild();
                } finally {
                    width = realWidth;
                    height = realHeight;
                }
            }
            return true;
        }
        return super.mouseReleased(virtualEvent);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (goField != null && getFocused() == goField) {
            if (event.key() == net.worldbinder.compat.ClientCompat.key("KEY_RETURN") || event.key() == net.worldbinder.compat.ClientCompat.key("KEY_NUMPADENTER")) {
                jumpToField();
                return true;
            }
            return super.keyPressed(event);
        }
        if (event.isCopy() && selectedChunk != Long.MIN_VALUE) {
            copySelectedChunkCenter();
            return true;
        }
        int key = event.key();
        double step = 48.0D / zoom;
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_W") || key == net.worldbinder.compat.ClientCompat.key("KEY_UP")) { pan(0, -step); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_S") || key == net.worldbinder.compat.ClientCompat.key("KEY_DOWN")) { pan(0, step); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_A") || key == net.worldbinder.compat.ClientCompat.key("KEY_LEFT")) { pan(-step, 0); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_D") || key == net.worldbinder.compat.ClientCompat.key("KEY_RIGHT")) { pan(step, 0); return true; }
        WbLayout.UiScale uiScale = WbLayout.uiScale(width, height);
        double cx = MARGIN + (uiScale.virtualWidth() - MARGIN * 2) / 2.0;
        double cy = uiScale.virtualHeight() / 2.0;
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_EQUALS") || key == net.worldbinder.compat.ClientCompat.key("KEY_ADD")) { zoomBy(1, cx, cy); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_MINUS") || key == net.worldbinder.compat.ClientCompat.key("KEY_ADD") - 1 /* adjacent keypad subtract in supported GLFW/SDL key tables */) { zoomBy(-1, cx, cy); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_SPACE")) { centerOnPlayer(true); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_F")) { followPlayer = !followPlayer; rebuild(); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_G")) { WorldBinder.config().mapShowGrid = !WorldBinder.config().mapShowGrid; WbSounds.toggle(WorldBinder.config().mapShowGrid); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_H")) { WorldBinder.config().mapShowSidebar = !WorldBinder.config().mapShowSidebar; rebuild(); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_V")) { toggle3d(); return true; }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_P")) { addWaypointAtHover(); return true; }
        if (WorldBinder.config().map3d) {
            if (key == net.worldbinder.compat.ClientCompat.key("KEY_COMMA")) { rotate3d(-15.0D); return true; }
            if (key == net.worldbinder.compat.ClientCompat.key("KEY_PERIOD")) { rotate3d(15.0D); return true; }
            if (key == net.worldbinder.compat.ClientCompat.key("KEY_PAGEUP")) { tilt3d(5.0D); return true; }
            if (key == net.worldbinder.compat.ClientCompat.key("KEY_PAGEDOWN")) { tilt3d(-5.0D); return true; }
        }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_E")) {
            WorldBinder.config().mapExploreMode = !WorldBinder.config().mapExploreMode;
            WbSounds.toggle(WorldBinder.config().mapExploreMode);
            rebuild();
            return true;
        }
        if (key == net.worldbinder.compat.ClientCompat.key("KEY_TAB")) {
            WbTooltips.noteKeyboardNavigation();
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        dimensionTextures.clear();
        WorldBinder.config().mapZoom = targetZoom;
        WorldBinder.config().save();
        net.worldbinder.compat.ClientCompat.setScreen(minecraft, parent);
    }

    @Override public void removed(){dimensionTextures.clear();lastSyncSignature=Long.MIN_VALUE;super.removed();}
}
