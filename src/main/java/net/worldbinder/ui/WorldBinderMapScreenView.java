package net.worldbinder.ui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.worldbinder.WorldBinder;
import net.worldbinder.capture.SceneCaptureService;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.render.MapData;
import net.worldbinder.render.MapMarkers;
import net.worldbinder.render.MapRegionTextures;
import net.worldbinder.render.MapStatusOverlay;
import net.worldbinder.scene.ChunkCaptureStatus;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.ui.component.WbChrome;
import net.worldbinder.ui.component.WbEditBox;
import net.worldbinder.ui.component.WbIcon;
import net.worldbinder.ui.component.WbMotion;
import net.worldbinder.ui.component.WbText;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.util.Lang;
import java.util.Locale;

/** The flat map, the side panel and the footer. */
abstract class WorldBinderMapScreenView extends WorldBinderMapScreen3D {
    protected WorldBinderMapScreenView(Component title) {
        super(title);
    }

    private static final MapStatusOverlay STATUS_OVERLAY = new MapStatusOverlay();
    protected EditBox goField;
    protected long footerMessageMillis;
    protected Component footerMessage;
    protected int footerAccent = WbTheme.OK;
    protected boolean exporting;
    protected boolean selectingArea,areaDragging;

    protected int zoomLabelX;

    protected void drawToolbarChrome(GuiGraphicsExtractor context) {
        String zoomText = zoomLabel();
        WbChrome.rounded(context, zoomLabelX + 2, TOOLBAR_Y + 3, 40, TOOLBAR_H - 6, 0x40000000);
        context.text(font, zoomText, zoomLabelX + 22 - font.width(zoomText) / 2, TOOLBAR_Y + 7, WbTheme.TEXT_SOFT, false);
        if (goField != null) {
            WbEditBox field = (WbEditBox) goField;
            WbChrome.drawField(context, field.chromeX(), field.chromeY(), field.chromeWidth(), field.chromeHeight(), WbTheme.ACCENT,
                    goField.isFocused(), false);
        }
    }

    private String zoomLabel() {
        return zoom >= 1.0D ? String.format(Locale.ROOT, "%.1fx", zoom) : String.format(Locale.ROOT, "1:%d", Math.round(1.0D / zoom));
    }

    protected void drawMap(GuiGraphicsExtractor context, SceneCaptureService capture, int mouseX, int mouseY) {
        if(liveView())MapData.demand();
        WorldBinderConfig config = WorldBinder.config();
        int mx = mapX();
        int my = mapY();
        int mw = mapW();
        int mh = mapH();
        WbChrome.softShadow(context, mx, my, mw, mh, 0x80);
        WbChrome.rounded(context, mx - 1, my - 1, mw + 2, mh + 2, WbMotion.mix(WbTheme.panelBorder(), WbTheme.ACCENT, 0.25F));
        context.fill(mx, my, mx + mw, my + mh, 0xFF0B1016);
        if (config.map3d && drawMap3d(context, mouseX, mouseY, mx, my, mw, mh)) {
            return;
        }

        double originX = mx + mw / 2.0 - camX * zoom;
        double originY = my + mh / 2.0 - camZ * zoom;
        int minChunkX = (int) Math.floor(blockAtScreenX(mx) / 16.0) - 1;
        int maxChunkX = (int) Math.floor(blockAtScreenX(mx + mw) / 16.0) + 1;
        int minChunkZ = (int) Math.floor(blockAtScreenY(my) / 16.0) - 1;
        int maxChunkZ = (int) Math.floor(blockAtScreenY(my + mh) / 16.0) + 1;
        int minRegionX = Math.floorDiv(minChunkX, MapRegionTextures.REGION_CHUNKS);
        int maxRegionX = Math.floorDiv(maxChunkX, MapRegionTextures.REGION_CHUNKS);
        int minRegionZ = Math.floorDiv(minChunkZ, MapRegionTextures.REGION_CHUNKS);
        int maxRegionZ = Math.floorDiv(maxChunkZ, MapRegionTextures.REGION_CHUNKS);

        MapRegionTextures textures = dimensionTextures;
        boolean terrain = effectiveMode() != WorldBinderConfig.MapLayerMode.CHUNKS_ONLY;
        long syncSignature = cachedRevision * 31L + cachedExplorerRevision * 17L + minChunkX * 7919L + minChunkZ * 104729L
                + maxChunkX * 31L + maxChunkZ + (config.mapHillshade ? 1 : 0);
        if (terrain && syncSignature != lastSyncSignature) {
            lastSyncSignature = syncSignature;
            textures.sync(lookup, minChunkX, minChunkZ, maxChunkX, maxChunkZ, config.mapHillshade);
        }
        if (terrain) {
            textures.paint(lookup, config.effectiveMaxUiWorkMs() * 1_000_000L);
        }
        long filterSignature = STATUS_FILTERS.hashCode() * 31L + CONTENT_FILTERS.hashCode() * 17L + (filterInvert ? 3 : 0) + (filterHide ? 5 : 0);
        long statusSignature = cachedRevision * 131L + filterSignature * 7L + effectiveMode().ordinal() * 16L
                + (config.mapShowStatusOverlay ? 64 : 0) + WbTheme.ACCENT
                + (CONTENT_FILTERS.contains(ContentFilter.EXPLORED_ONLY) || !STATUS_FILTERS.isEmpty() ? cachedExplorerRevision * 1009L : 0L)
                + (CONTENT_FILTERS.contains(ContentFilter.RECENT) ? System.currentTimeMillis() / 5000L : 0L);
        STATUS_OVERLAY.update(minRegionX, minRegionZ, maxRegionX, maxRegionZ, statusSignature, this::statusOverlayColor);

        context.enableScissor(mx, my, mx + mw, my + mh);
        try {
            drawBackgroundGrid(context, originX, originY, minRegionX, minRegionZ, maxRegionX, maxRegionZ);
            if (terrain) {
                textures.drawTerrain(context, originX, originY, zoom, minRegionX, minRegionZ, maxRegionX, maxRegionZ);
            }
            STATUS_OVERLAY.draw(context, originX, originY, zoom, minRegionX, minRegionZ, maxRegionX, maxRegionZ);
            if (config.mapShowGrid) {
                drawGrid(context, minChunkX, minChunkZ, maxChunkX, maxChunkZ, minRegionX, minRegionZ, maxRegionX, maxRegionZ);
            }
            drawCaptureRadius(context, capture);

            hoverValid = insideMap(mouseX, mouseY);
            if (hoverValid) {
                hoverBlockX = (int) Math.floor(blockAtScreenX(mouseX));
                hoverBlockZ = (int) Math.floor(blockAtScreenY(mouseY));
                if (!dragging) {
                    drawChunkOutline(context, Math.floorDiv(hoverBlockX, 16), Math.floorDiv(hoverBlockZ, 16), 0x90FFFFFF, 1);
                }
            }
            if (selectedChunk != Long.MIN_VALUE) {
                float pulse = WbMotion.pulse(1400L);
                drawChunkOutline(context, chunkX(selectedChunk), chunkZ(selectedChunk), WbMotion.mix(WbTheme.ACCENT, 0xFFFFFFFF, pulse), 2);
            }
            drawEntities(context, mouseX, mouseY);
            drawWaypoints(context, mouseX, mouseY, false);
            drawLocalPlayer(context);
            drawAreaSelection(context,false);
            drawCompass(context, mx + mw - 26, my + 8);
            drawScaleBar(context, mx + 10, my + mh - 20);
            int pending = textures.pendingChunks();
            int pillY = my + 8;
            if (pending > 0 && terrain) {
                WbChrome.drawPill(context, font, mx + 8, pillY, Lang.string("worldbinder.map.rendering", pending), WbTheme.INFO, WbIcon.PERFORMANCE);
                pillY += 18;
            }
            if (activeFilterCount() > 0) {
                WbChrome.drawPill(context, font, mx + 8, pillY, Lang.string("worldbinder.map.filters_active", activeFilterCount()), WbTheme.OK, WbIcon.FILTER);
                pillY += 18;
            }
            if (config.mapExploreMode) {
                float pulse = WbMotion.pulse(2000L);
                WbChrome.drawPill(context, font, mx + 8, pillY, Lang.string("worldbinder.map.exploring", exploredCount()),
                        WbMotion.mix(WbTheme.OK, 0xFFFFFFFF, pulse * 0.2F), WbIcon.GLOBE);
            }
            if (cachedSnapshots.isEmpty() && cachedDone.isEmpty() && cachedQueued.isEmpty() && exploredCount() == 0) {
                drawEmptyState(context, mx, my, mw, mh);
            }
        } finally {
            context.disableScissor();
        }
        WbChrome.roundedOutline(context, mx - 1, my - 1, mw + 2, mh + 2, WbTheme.withAlpha(WbTheme.ACCENT, 0x40));
    }

    private void drawBackgroundGrid(GuiGraphicsExtractor context, double originX, double originY,
                                    int minRegionX, int minRegionZ, int maxRegionX, int maxRegionZ) {
        double regionSize = MapRegionTextures.REGION_BLOCKS * zoom;
        for (int rz = minRegionZ; rz <= maxRegionZ; rz++) {
            for (int rx = minRegionX; rx <= maxRegionX; rx++) {
                if (((rx + rz) & 1) == 0) {
                    continue;
                }
                int x1 = (int) Math.floor(originX + rx * regionSize);
                int y1 = (int) Math.floor(originY + rz * regionSize);
                context.fill(x1, y1, (int) Math.floor(originX + (rx + 1) * regionSize), (int) Math.floor(originY + (rz + 1) * regionSize), 0x0CFFFFFF);
            }
        }
    }

    private void drawGrid(GuiGraphicsExtractor context, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ,
                          int minRegionX, int minRegionZ, int maxRegionX, int maxRegionZ) {
        int top = mapY();
        int bottom = mapY() + mapH();
        int left = mapX();
        int right = mapX() + mapW();
        double chunkPixels = zoom * 16.0D;
        if (chunkPixels >= 6.0D) {
            int alpha = (int) Math.min(0x22, (chunkPixels - 6.0D) * 3.0D + 6.0D);
            int color = alpha << 24 | 0xFFFFFF;
            for (int cx = minChunkX; cx <= maxChunkX + 1; cx++) {
                int x = (int) Math.round(screenXOfBlock(cx * 16.0));
                context.fill(x, top, x + 1, bottom, color);
            }
            for (int cz = minChunkZ; cz <= maxChunkZ + 1; cz++) {
                int y = (int) Math.round(screenYOfBlock(cz * 16.0));
                context.fill(left, y, right, y + 1, color);
            }
        }
        int regionColor = 0x38FFFFFF;
        for (int rx = minRegionX; rx <= maxRegionX + 1; rx++) {
            int x = (int) Math.round(screenXOfBlock(rx * (double) MapRegionTextures.REGION_BLOCKS));
            context.fill(x, top, x + 1, bottom, regionColor);
        }
        for (int rz = minRegionZ; rz <= maxRegionZ + 1; rz++) {
            int y = (int) Math.round(screenYOfBlock(rz * (double) MapRegionTextures.REGION_BLOCKS));
            context.fill(left, y, right, y + 1, regionColor);
        }
    }

    private void drawChunkOutline(GuiGraphicsExtractor context, int cx, int cz, int color, int thickness) {
        int x1 = (int) Math.round(screenXOfBlock(cx * 16.0));
        int y1 = (int) Math.round(screenYOfBlock(cz * 16.0));
        int x2 = (int) Math.round(screenXOfBlock(cx * 16.0 + 16.0));
        int y2 = (int) Math.round(screenYOfBlock(cz * 16.0 + 16.0));
        if (x2 - x1 < 3) {
            x2 = x1 + 3;
            y2 = y1 + 3;
        }
        context.fill(x1, y1, x2, y1 + thickness, color);
        context.fill(x1, y2 - thickness, x2, y2, color);
        context.fill(x1, y1, x1 + thickness, y2, color);
        context.fill(x2 - thickness, y1, x2, y2, color);
    }

    private void drawCaptureRadius(GuiGraphicsExtractor context, SceneCaptureService capture) {
        Minecraft mc = Minecraft.getInstance();
        if (capture == null || !capture.isRoamingCapture() || mc.player == null) {
            return;
        }
        int radius = WorldBinder.config().effectiveRoamingRadiusChunks();
        int pcx = mc.player.blockPosition().getX() >> 4;
        int pcz = mc.player.blockPosition().getZ() >> 4;
        int x1 = (int) Math.round(screenXOfBlock((pcx - radius) * 16.0));
        int y1 = (int) Math.round(screenYOfBlock((pcz - radius) * 16.0));
        int x2 = (int) Math.round(screenXOfBlock((pcx + radius + 1) * 16.0));
        int y2 = (int) Math.round(screenYOfBlock((pcz + radius + 1) * 16.0));
        float pulse = WbMotion.pulse(2200L);
        int color = WbTheme.withAlpha(WbTheme.OK, 0x60 + Math.round(0x50 * pulse));
        int dash = 6;
        for (int x = x1; x < x2; x += dash * 2) {
            context.fill(x, y1, Math.min(x + dash, x2), y1 + 1, color);
            context.fill(x, y2 - 1, Math.min(x + dash, x2), y2, color);
        }
        for (int y = y1; y < y2; y += dash * 2) {
            context.fill(x1, y, x1 + 1, Math.min(y + dash, y2), color);
            context.fill(x2 - 1, y, x2, Math.min(y + dash, y2), color);
        }
    }

    private void drawEntities(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        if(!liveView())return;
        Minecraft mc = Minecraft.getInstance();
        hoveredEntity = null;
        nearbyEntities.clear();
        if (mc.level == null) {
            return;
        }
        WorldBinderConfig config = WorldBinder.config();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        double bestDistance = 25.0D;
        int radius = zoom >= 4.0D ? 3 : 2;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity == mc.player) {
                continue;
            }
            MapMarkers.Kind kind = MapMarkers.kind(entity);
            nearbyEntities.merge(kind, 1, Integer::sum);
            if (!MapMarkers.visible(kind, config)) {
                continue;
            }
            double ex = entity.xo + (entity.getX() - entity.xo) * partial;
            double ez = entity.zo + (entity.getZ() - entity.zo) * partial;
            int sx = (int) Math.round(screenXOfBlock(ex));
            int sy = (int) Math.round(screenYOfBlock(ez));
            if (!insideMap(sx, sy)) {
                continue;
            }
            if (entity instanceof Player other) {
                MapMarkers.drawPlayerArrow(context, sx, sy, net.worldbinder.render.MarkerAngles.look(other,partial), 0.7F, MapMarkers.Kind.PLAYER.color, false);
                if (zoom >= 1.0D) {
                    String name = other.getName().getString();
                    int w = font.width(name) + 8;
                    WbChrome.rounded(context, sx - w / 2, sy - 20, w, 11, 0xC0000000);
                    context.text(font, name, sx - font.width(name) / 2, sy - 18, WbTheme.TEXT, false);
                }
            } else {
                MapMarkers.drawEntity(context, sx, sy, kind, radius);
            }
            double dx = sx - mouseX;
            double dy = sy - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                bestDistance = distance;
                hoveredEntity = entity;
            }
        }
        if (hoveredEntity != null) {
            int sx = (int) Math.round(screenXOfBlock(hoveredEntity.getX()));
            int sy = (int) Math.round(screenYOfBlock(hoveredEntity.getZ()));
            WbChrome.circleOutline(context, sx, sy, radius + 4, 0xE0FFFFFF);
        }
    }

    private void drawLocalPlayer(GuiGraphicsExtractor context) {
        if(!liveView())return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        double px = mc.player.xo + (mc.player.getX() - mc.player.xo) * partial;
        double pz = mc.player.zo + (mc.player.getZ() - mc.player.zo) * partial;
        float sx = (float) screenXOfBlock(px);
        float sy = (float) screenYOfBlock(pz);
        MapMarkers.drawPlayerArrow(context, sx, sy, net.worldbinder.render.MarkerAngles.look(mc.player,partial), 1.0F, WbTheme.ACCENT, true);
    }

    private void drawScaleBar(GuiGraphicsExtractor context, int x, int y) {
        double[] steps = {1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048};
        double blocks = steps[0];
        for (double step : steps) {
            blocks = step;
            if (step * zoom >= 48.0D) {
                break;
            }
        }
        int pixels = (int) Math.round(blocks * zoom);
        String label = Lang.string("worldbinder.map.scale_blocks", (int) blocks);
        int w = Math.max(pixels, font.width(label)) + 12;
        WbChrome.rounded(context, x - 4, y - 12, w, 20, 0xA0080C12);
        context.fill(x, y + 2, x + pixels, y + 4, WbTheme.TEXT);
        context.fill(x, y - 1, x + 1, y + 4, WbTheme.TEXT);
        context.fill(x + pixels - 1, y - 1, x + pixels, y + 4, WbTheme.TEXT);
        context.text(font, label, x, y - 10, WbTheme.TEXT_SOFT, false);
    }

    // ------------------------------------------------------------------ sidebar

    protected void drawSidebar(GuiGraphicsExtractor context, SceneCaptureService capture) {
        int x = sidebarX();
        int y = mapY();
        int w = SIDEBAR_W;
        int bottom = mapY() + mapH();

        int cardH = 158;
        WbChrome.drawCardSurface(context, x, y, w, cardH, WbTheme.ACCENT, false, false);
        cardTitle(context, x, y, WbIcon.MAP, Lang.string("worldbinder.map.coverage"));
        int total = Math.max(1, statDone + statPartial + statQueued + statFailed);
        int rowY = y + 26;
        statRow(context, x + 10, rowY, w - 20, Lang.string("worldbinder.map.saved"), statDone, total, WbTheme.OK); rowY += 20;
        statRow(context, x + 10, rowY, w - 20, Lang.string("worldbinder.map.partial"), statPartial, total, WbTheme.WARN); rowY += 20;
        statRow(context, x + 10, rowY, w - 20, Lang.string("worldbinder.map.queued"), statQueued, total, WbTheme.ACCENT_RIGHT); rowY += 20;
        statRow(context, x + 10, rowY, w - 20, Lang.string("worldbinder.map.errors"), statFailed, total, WbTheme.ERROR); rowY += 20;
        statRow(context, x + 10, rowY, w - 20, Lang.string("worldbinder.map.stale"), statStale, total, WbTheme.STALE);
        double areaKm2 = statDone * 256.0D / 1_000_000.0D;
        WbText.drawClipped(context, font, Lang.string("worldbinder.map.area", String.format(Locale.ROOT, "%.2f", areaKm2), statKnown),
                x + 10, y + cardH - 26, w - 20, WbTheme.TEXT_DIM);
        String explored = Lang.string("worldbinder.map.explored_count", exploredCount());
        WbIcon.GLOBE.draw(context, x + 10, y + cardH - 13, 1, WorldBinder.config().mapExploreMode ? WbTheme.OK : WbTheme.TEXT_DIM);
        WbText.drawClipped(context, font, explored, x + 21, y + cardH - 13, w - 31, WbTheme.TEXT_DIM);

        int cursorY = y + cardH + 8;
        int cursorH = 76;
        WbChrome.drawCardSurface(context, x, cursorY, w, cursorH, WbTheme.INFO, false, false);
        cardTitle(context, x, cursorY, WbIcon.TARGET, Lang.string("worldbinder.map.cursor"));
        if (hoverValid) {
            long key = ChunkPos.pack(Math.floorDiv(hoverBlockX, 16), Math.floorDiv(hoverBlockZ, 16));
            String height = heightAt(lookup.apply(key), hoverBlockX, hoverBlockZ);
            infoRow(context, x + 10, cursorY + 26, w - 20, Lang.string("worldbinder.map.position"), hoverBlockX + " / " + height + " / " + hoverBlockZ);
            infoRow(context, x + 10, cursorY + 40, w - 20, Lang.string("worldbinder.map.chunk"), chunkX(key) + ", " + chunkZ(key)
                    + "  (r " + Math.floorDiv(chunkX(key), 32) + ", " + Math.floorDiv(chunkZ(key), 32) + ")");
            statusRow(context, x + 10, cursorY + 56, statusOf(key), explored(key));
        } else {
            entityCounts(context, x + 10, cursorY + 28, w - 20);
        }

        int selY = selectedCardY();
        int selH = Math.min(176, bottom - selY);
        if (selH < 60) {
            return;
        }
        WbChrome.drawCardSurface(context, x, selY, w, selH, selectedChunk == Long.MIN_VALUE ? WbTheme.PANEL_BORDER : WbTheme.ACCENT, false, selectedChunk != Long.MIN_VALUE);
        cardTitle(context, x, selY, WbIcon.CHUNK, Lang.string("worldbinder.map.inspector"));
        if (selectedChunk == Long.MIN_VALUE) {
            WbText.drawWrapped(context, font, Lang.string("worldbinder.map.inspector.empty"), x + 10, selY + 28, w - 20, WbTheme.TEXT_DIM, 4);
            return;
        }
        ChunkSnapshot snapshot = cachedSnapshots.get(selectedChunk);
        ChunkCaptureStatus status = statusOf(selectedChunk);
        int cx = chunkX(selectedChunk);
        int cz = chunkZ(selectedChunk);
        int line = selY + 26;
        infoRow(context, x + 10, line, w - 20, Lang.string("worldbinder.map.chunk"), cx + ", " + cz); line += 13;
        infoRow(context, x + 10, line, w - 20, Lang.string("worldbinder.map.blocks_range"), (cx << 4) + ".." + ((cx << 4) + 15) + " / " + (cz << 4) + ".." + ((cz << 4) + 15)); line += 13;
        statusRow(context, x + 10, line, status, explored(selectedChunk)); line += 15;
        infoRow(context, x + 10, line, w - 20, Lang.string("worldbinder.map.blocks"), snapshot == null ? "0" : snapshot.savedBlocks + " / " + snapshot.scannedBlocks); line += 13;
        infoRow(context, x + 10, line, w - 20, Lang.string("worldbinder.map.entities"), snapshot == null ? "0" : Integer.toString(snapshot.entityCount)); line += 13;
        infoRow(context, x + 10, line, w - 20, Lang.string("worldbinder.map.blockentities"), snapshot == null ? "0" : Integer.toString(snapshot.blockEntityCount)); line += 13;
        infoRow(context, x + 10, line, w - 20, Lang.string("worldbinder.map.last_scanned"), snapshot == null ? Lang.string("worldbinder.common.never") : snapshot.lastScannedText()); line += 15;
        double quality = snapshot == null ? 0.0D : snapshot.qualityScore(WorldBinder.config().effectiveCaptureHeight());
        context.text(font, Lang.string("worldbinder.map.quality", (int) Math.round(quality * 100.0D)), x + 10, line, WbTheme.TEXT_MUTED, false);
        WbChrome.drawProgressTrack(context, x + 10, line + 11, w - 20, 6, (int) Math.round((w - 22) * quality),
                quality > 0.9D ? WbTheme.OK : quality > 0.55D ? WbTheme.WARN : WbTheme.ERROR);
        if (WorldBinder.config().queueDebugDiagnostics) {
            WbText.drawClipped(context, font, capture.queueDiagnosticsLine(), x + 10, selY + selH + 4, w - 20, WbTheme.TEXT_DIM);
        }
    }

    private void entityCounts(GuiGraphicsExtractor context, int x, int y, int w) {
        WbText.drawClipped(context, font, Lang.string("worldbinder.map.nearby_entities"), x, y, w, WbTheme.TEXT_DIM);
        int cx = x;
        int cy = y + 16;
        for (MapMarkers.Kind kind : new MapMarkers.Kind[] {MapMarkers.Kind.HOSTILE, MapMarkers.Kind.PASSIVE, MapMarkers.Kind.ITEM, MapMarkers.Kind.PLAYER}) {
            int count = nearbyEntities.getOrDefault(kind, 0);
            MapMarkers.drawEntity(context, cx + 3, cy + 4, kind, 3);
            String text = Integer.toString(count);
            context.text(font, text, cx + 10, cy, WbTheme.TEXT_SOFT, false);
            cx += 14 + font.width(text) + 10;
            if (cx > x + w - 30) {
                cx = x;
                cy += 14;
            }
        }
        WbText.drawClipped(context, font, Lang.string("worldbinder.map.cursor_hint_short"), x, y + 34, w, WbTheme.TEXT_DIM);
    }

    private void cardTitle(GuiGraphicsExtractor context, int x, int y, WbIcon icon, String title) {
        icon.draw(context, x + 10, y + 9, 1, WbTheme.ACCENT);
        context.text(font, Component.literal(title).withStyle(ChatFormatting.BOLD), x + 22, y + 8, WbTheme.TEXT, true);
        WbChrome.drawDivider(context, x + 8, y + 20, SIDEBAR_W - 16);
    }

    private void statRow(GuiGraphicsExtractor context, int x, int y, int w, String label, int value, int total, int color) {
        WbChrome.rounded(context, x, y + 1, 7, 7, color);
        context.text(font, label, x + 11, y, WbTheme.TEXT_SOFT, false);
        String text = Integer.toString(value);
        context.text(font, text, x + w - font.width(text), y, WbTheme.TEXT, false);
        WbChrome.drawProgressTrack(context, x + 11, y + 10, w - 11, 4, (int) Math.round((w - 13) * Math.min(1.0D, value / (double) total)), color);
    }

    private void infoRow(GuiGraphicsExtractor context, int x, int y, int w, String label, String value) {
        int labelW = Math.min(64, font.width(label) + 6);
        WbText.drawClipped(context, font, label, x, y, labelW, WbTheme.TEXT_DIM);
        WbText.drawClipped(context, font, value, x + labelW, y, w - labelW, WbTheme.TEXT_SOFT);
    }

    private void statusRow(GuiGraphicsExtractor context, int x, int y, ChunkCaptureStatus status, boolean explored) {
        int width = WbChrome.drawPill(context, font, x, y - 3, statusLabel(status), statusColor(status), statusIcon(status));
        if (explored) {
            WbChrome.drawPill(context, font, x + width + 4, y - 3, Lang.string("worldbinder.map.status.explored"), WbTheme.OK, WbIcon.GLOBE);
        }
    }

    protected void drawFooter(GuiGraphicsExtractor context) {
        int y = height - 22;
        int x = MARGIN;
        if(selectingArea){
            WbText.drawClipped(context,font,Lang.text("worldbinder.area.drag_hint"),x,y,width-24,WbTheme.ACCENT);
        }else if (exporting) {
            WbChrome.drawPill(context, font, x, y - 2, Lang.string("worldbinder.map.exporting"), WbTheme.ACCENT_RIGHT, WbIcon.DOWNLOAD);
        } else if (footerMessage != null && System.currentTimeMillis() - footerMessageMillis < 3200L) {
            WbChrome.drawPill(context, font, x, y - 2, WbText.ellipsize(font, footerMessage.getString(), width - 360), footerAccent, WbIcon.CHECK);
        } else if (hoverValid) {
            String coords = Lang.string("worldbinder.map.footer_coords", hoverBlockX, hoverBlockZ,
                    Math.floorDiv(hoverBlockX, 16), Math.floorDiv(hoverBlockZ, 16));
            WbIcon.TARGET.draw(context, x, y + 1, 1, WbTheme.ACCENT);
            context.text(font, coords, x + 12, y, WbTheme.TEXT_SOFT, false);
        } else {
            Minecraft mc = Minecraft.getInstance();
            String line = mc.player == null ? Lang.string("worldbinder.map.footer_no_player")
                    : Lang.string("worldbinder.map.footer_player", mc.player.blockPosition().getX(), mc.player.blockPosition().getY(), mc.player.blockPosition().getZ());
            WbIcon.PLAYER.draw(context, x, y + 1, 1, WbTheme.ACCENT);
            context.text(font, line, x + 12, y, WbTheme.TEXT_MUTED, false);
        }
        if (width >= 700) {
            int hx = width - MARGIN;
            hx = WorldBinder.config().map3d
                    ? hint(context, hx, y, Lang.string("worldbinder.map.hint_rotate"), Lang.string("worldbinder.map.key_right_drag"))
                    : hint(context, hx, y, Lang.string("worldbinder.map.hint_rescan"), Lang.string("worldbinder.map.key_right_click"));
            hx = hint(context, hx - 10, y, Lang.string("worldbinder.map.hint_waypoint"), Lang.string("worldbinder.map.key_waypoint"));
            hx = hint(context, hx - 10, y, Lang.string("worldbinder.map.hint_zoom"), Lang.string("worldbinder.map.key_scroll"));
            hint(context, hx - 10, y, Lang.string("worldbinder.map.hint_pan"), Lang.string("worldbinder.map.key_drag"));
        }
    }

    private int hint(GuiGraphicsExtractor context, int right, int y, String text, String key) {
        int textW = font.width(text);
        int keyW = Math.max(14, font.width(key) + 8);
        int x = right - textW - keyW - 4;
        WbChrome.drawKeycap(context, font, x, y - 2, key);
        context.text(font, text, x + keyW + 4, y, WbTheme.TEXT_DIM, false);
        return x;
    }
}
