package net.worldbinder.ui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.worldbinder.WorldBinder;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.render.MapMarkers;
import net.worldbinder.render.Map3DView;
import net.worldbinder.render.MapRenderer3D;
import net.worldbinder.render.MapVoxels;
import net.worldbinder.render.MapWaypoints;
import net.worldbinder.render.BlockMapColors;
import net.worldbinder.ui.component.WbChrome;
import net.worldbinder.ui.component.WbIcon;
import net.worldbinder.ui.component.WbMotion;
import net.worldbinder.ui.component.WbText;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.util.Lang;
import java.util.EnumMap;
import java.util.Map;

/** The three-dimensional part of the live map and everything drawn on top of the model. */
abstract class WorldBinderMapScreen3D extends WorldBinderMapScreenData {
    protected WorldBinderMapScreen3D(Component title) {
        super(title);
    }

    protected long selectedChunk = Long.MIN_VALUE;
    protected int areaStartX,areaStartZ;
    private long areaCoverageRevision=Long.MIN_VALUE,areaKnown=-1;
    private net.worldbinder.selection.CaptureBounds areaCoverageBounds;
    private java.util.concurrent.CompletableFuture<Long> areaCoverageFuture;
    protected final Map<MapMarkers.Kind, Integer> nearbyEntities = new EnumMap<>(MapMarkers.Kind.class);
    protected boolean hoverValid;
    protected Entity hoveredEntity;
    protected boolean rotating;
    protected double renderResolution = 1.0D;
    protected WorldBinderConfig.MapWaypoint hoveredWaypoint;

    /** Draws the 3D view; returns false (drawing nothing) until the first frame is ready, so the 2D map shows meanwhile. */
    protected boolean drawMap3d(GuiGraphicsExtractor context, int mouseX, int mouseY, int mx, int my, int mw, int mh) {
        WorldBinderConfig config = WorldBinder.config();
        updateBase3d();
        MapVoxels.get().demand();
        Map3DView view = Map3DView.shared();
        long dataSignature = cachedRevision * 31L + cachedExplorerRevision * 17L + BlockMapColors.revision() * 7L + MapVoxels.get().revision() * 13L;
        MapRenderer3D.Camera camera = camera3d();
        if (!view.hasFrame()) {
            view.draw(context, cachedSnapshots, camera, mx, my, mw, mh, renderResolution, dataSignature, config.mapHillshade, true,liveView());
            return false;
        }
        context.fillGradient(mx, my, mx + mw, my + mh, 0xFF22303F, 0xFF0B1016);
        context.enableScissor(mx, my, mx + mw, my + mh);
        try {
            view.draw(context, cachedSnapshots, camera, mx, my, mw, mh, renderResolution, dataSignature, config.mapHillshade, transitioning(),liveView());
            hoverValid = false;
            if (insideMap(mouseX, mouseY)) {
                int[] hit = view.hit(mouseX - mx, mouseY - my, mw, mh);
                if (hit != null) {
                    hoverValid = true;
                    hoverBlockX = hit[0];
                    hoverBlockZ = hit[1];
                }
            }
            if (selectedChunk != Long.MIN_VALUE) {
                drawChunkOutline3d(context, view, chunkX(selectedChunk), chunkZ(selectedChunk), WbMotion.mix(WbTheme.ACCENT, 0xFFFFFFFF, WbMotion.pulse(1400L)));
            }
            if (hoverValid && !dragging && !rotating) {
                drawChunkOutline3d(context, view, Math.floorDiv(hoverBlockX, 16), Math.floorDiv(hoverBlockZ, 16), 0x90FFFFFF);
            }
            drawEntities3d(context, view, mouseX, mouseY, mx, my, mw, mh);
            drawWaypoints(context, mouseX, mouseY, true);
            drawLocalPlayer3d(context, view, mx, my, mw, mh);
            drawAreaSelection(context,true);
            MapRenderer3D.Camera shown = view.shownCamera();
            drawCompass3d(context, mx + mw - 30, my + 8, shown == null ? config.map3dYaw : shown.yawDegrees());
            int pillY = my + 8;
            WbChrome.drawPill(context, font, mx + 8, pillY, Lang.string("worldbinder.map.3d.badge", Math.round(config.map3dYaw), Math.round(config.map3dPitch),
                    config.map3dHeightPercent), WbTheme.ACCENT_RIGHT, WbIcon.CUBE);
            pillY += 18;
            if (config.mapExploreMode) {
                WbChrome.drawPill(context, font, mx + 8, pillY, Lang.string("worldbinder.map.exploring", exploredCount()), WbTheme.OK, WbIcon.GLOBE);
            }
            if (cachedSnapshots.isEmpty() && exploredCount() == 0 && voxelCount() == 0) {
                drawEmptyState(context, mx, my, mw, mh);
            }
        } finally {
            context.disableScissor();
        }
        WbChrome.roundedOutline(context, mx - 1, my - 1, mw + 2, mh + 2, WbTheme.withAlpha(WbTheme.ACCENT_RIGHT, 0x50));
        return true;
    }

    private void drawChunkOutline3d(GuiGraphicsExtractor context, Map3DView view, int cx, int cz, int color) {
        double y = heightAtBlock(cx * 16 + 8, cz * 16 + 8) + 1.0D;
        double[][] world = {{cx * 16.0, cz * 16.0}, {cx * 16.0 + 16, cz * 16.0}, {cx * 16.0 + 16, cz * 16.0 + 16}, {cx * 16.0, cz * 16.0 + 16}};
        double[][] corners = new double[4][];
        for (int i = 0; i < 4; i++) {
            corners[i] = view.project(world[i][0], y, world[i][1], mapW(), mapH());
            if (corners[i] == null) return;
        }
        for (int i = 0; i < 4; i++) {
            double[] a = corners[i];
            double[] b = corners[(i + 1) % 4];
            drawLine(context, mapX() + a[0], mapY() + a[1], mapX() + b[0], mapY() + b[1], color);
        }
    }

    private void drawLine(GuiGraphicsExtractor context, double x0, double y0, double x1, double y1, int color) {
        int steps = (int) Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        if (steps > 4000) return;
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : i / (double) steps;
            int x = (int) Math.round(x0 + (x1 - x0) * t);
            int y = (int) Math.round(y0 + (y1 - y0) * t);
            context.fill(x, y, x + 1, y + 1, color);
        }
    }

    protected void updateArea(double mouseX,double mouseY){
        var manager=net.worldbinder.client.WorldBinderClient.selections();var previous=manager.getSelection();
        int minY=previous.complete()?previous.min().getY():WorldBinder.config().effectiveCaptureMinY();
        int maxY=previous.complete()?previous.max().getY():WorldBinder.config().effectiveCaptureMaxY();
        manager.setSelection(new net.worldbinder.selection.Selection(new net.minecraft.core.BlockPos(areaStartX,minY,areaStartZ),new net.minecraft.core.BlockPos((int)Math.floor(blockAtScreenX(mouseX)),maxY,(int)Math.floor(blockAtScreenY(mouseY)))));
    }

    protected void drawAreaSelection(GuiGraphicsExtractor graphics,boolean threeDimensional){
        var selection=net.worldbinder.client.WorldBinderClient.selections().getSelection();if(!selection.complete())return;
        var bounds=net.worldbinder.selection.CaptureBounds.of(selection);int color=0xFF62E7DE;
        if(threeDimensional){
            var view=Map3DView.shared();double[][] points=new double[8][];
            for(int i=0;i<8;i++){double x=(i&1)==0?bounds.minX():(double)bounds.maxX()+1,y=(i&2)==0?bounds.minY():(double)bounds.maxY()+1,z=(i&4)==0?bounds.minZ():(double)bounds.maxZ()+1;points[i]=view.project(x,y,z,mapW(),mapH());}
            for(int i=0;i<8;i++)for(int axis:new int[]{1,2,4})if((i&axis)==0&&points[i]!=null&&points[i|axis]!=null)drawLine(graphics,mapX()+points[i][0],mapY()+points[i][1],mapX()+points[i|axis][0],mapY()+points[i|axis][1],color);
        }else{
            int x0=(int)Math.round(screenXOfBlock(bounds.minX())),z0=(int)Math.round(screenYOfBlock(bounds.minZ()));
            int x1=(int)Math.round(screenXOfBlock((double)bounds.maxX()+1)),z1=(int)Math.round(screenYOfBlock((double)bounds.maxZ()+1));
            graphics.fill(x0,z0,x1,z1,0x224ED8CA);graphics.fill(x0,z0,x1,z0+2,color);graphics.fill(x0,z1-2,x1,z1,color);graphics.fill(x0,z0,x0+2,z1,color);graphics.fill(x1-2,z0,x1,z1,color);
        }
        var capture=net.worldbinder.client.WorldBinderClient.capture();long revision=capture.mapDataRevision();
        if((!bounds.equals(areaCoverageBounds)||revision!=areaCoverageRevision)&&(areaCoverageFuture==null||areaCoverageFuture.isDone())){
            areaCoverageBounds=bounds;areaCoverageRevision=revision;var source=capture.exportPreview();
            if(source==null){areaKnown=0;areaCoverageFuture=null;}else{var frozen=new net.worldbinder.scene.WorldScene();frozen.chunkSnapshots=new java.util.LinkedHashMap<>(source.chunkSnapshots);areaCoverageFuture=java.util.concurrent.CompletableFuture.supplyAsync(()->net.worldbinder.selection.RecordedCoverage.knownVolume(frozen,bounds));}
        }
        if(areaCoverageFuture!=null&&areaCoverageFuture.isDone()){if(!areaCoverageFuture.isCompletedExceptionally())areaKnown=areaCoverageFuture.join();areaCoverageFuture=null;}
        String label=Lang.string("worldbinder.area.size",bounds.width(),bounds.height(),bounds.length(),bounds.volume())+" · "+(areaKnown<0?Lang.string("worldbinder.filters.counting"):Lang.string("worldbinder.area.coverage",areaKnown,bounds.volume()));
        WbText.drawClipped(graphics,font,Component.literal(label),mapX()+8,mapY()+mapH()-34,mapW()-16,color);
    }

    private void drawEntities3d(GuiGraphicsExtractor context, Map3DView view, int mouseX, int mouseY, int mx, int my, int mw, int mh) {
        if(!liveView())return;
        Minecraft mc = Minecraft.getInstance();
        hoveredEntity = null;
        nearbyEntities.clear();
        if (mc.level == null) {
            return;
        }
        WorldBinderConfig config = WorldBinder.config();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        double best = 25.0D;
        int radius = zoom >= 4.0D ? 3 : 2;
        MapRenderer3D.Camera shown = view.shownCamera();
        float viewYaw = shown == null ? 0.0F : (float) shown.yawDegrees();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity == mc.player) continue;
            MapMarkers.Kind kind = MapMarkers.kind(entity);
            nearbyEntities.merge(kind, 1, Integer::sum);
            if (!MapMarkers.visible(kind, config)) continue;
            double ex = entity.xo + (entity.getX() - entity.xo) * partial;
            double ey = entity.yo + (entity.getY() - entity.yo) * partial;
            double ez = entity.zo + (entity.getZ() - entity.zo) * partial;
            double[] foot = view.project(ex, ey, ez, mw, mh);
            double[] body = view.project(ex, ey + entity.getBbHeight() * 0.5D, ez, mw, mh);
            if (foot == null || body == null) continue;
            int fx = (int) Math.round(mx + foot[0]);
            int fy = (int) Math.round(my + foot[1]);
            int bx = (int) Math.round(mx + body[0]);
            int by = (int) Math.round(my + body[1]);
            if (!insideMap(bx, by)) continue;
            boolean hidden = view.depthAt(foot[0], foot[1] - 1, mw, mh) < foot[2] - 0.6D;
            if (!hidden) {
                context.fill(fx - 2, fy, fx + 3, fy + 1, 0x60000000);
            }
            if (entity instanceof Player other) {
                MapMarkers.drawPlayerArrow(context, bx, by, net.worldbinder.render.MarkerAngles.projected(
                                net.worldbinder.render.MarkerAngles.look(other, partial), viewYaw, shown == null ? 90 : shown.pitchDegrees()), 0.7F,
                        hidden ? WbTheme.withAlpha(MapMarkers.Kind.PLAYER.color, 0x90) : MapMarkers.Kind.PLAYER.color, false);
                String name = other.getName().getString();
                int w = font.width(name) + 8;
                WbChrome.rounded(context, bx - w / 2, by - 20, w, 11, 0xC0000000);
                context.text(font, name, bx - font.width(name) / 2, by - 18, WbTheme.TEXT, false);
            } else if (hidden) {
                WbChrome.circleOutline(context, bx, by, radius, WbTheme.withAlpha(kind.color, 0xB0));
            } else {
                MapMarkers.drawEntity(context, bx, by, kind, radius);
            }
            double dx = bx - mouseX;
            double dy = by - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < best) {
                best = distance;
                hoveredEntity = entity;
            }
        }
    }

    /**
     * The local player stands on the terrain: a ground shadow and the navigation arrow lying flat on the ground
     * (squashed by the view tilt). When terrain covers the player, a dimmed outline and a short beacon show where.
     */
    private void drawLocalPlayer3d(GuiGraphicsExtractor context, Map3DView view, int mx, int my, int mw, int mh) {
        if(!liveView())return;
        Minecraft mc = Minecraft.getInstance();
        MapRenderer3D.Camera shown = view.shownCamera();
        if (mc.player == null || shown == null) return;
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        double px = mc.player.xo + (mc.player.getX() - mc.player.xo) * partial;
        double py = mc.player.yo + (mc.player.getY() - mc.player.yo) * partial;
        double pz = mc.player.zo + (mc.player.getZ() - mc.player.zo) * partial;
        double[] foot = view.project(px, py, pz, mw, mh);
        if (foot == null) return;
        float fx = (float) (mx + foot[0]);
        float fy = (float) (my + foot[1]);
        boolean hidden = view.depthAt(foot[0], foot[1] - 1, mw, mh) < foot[2] - 0.6D;
        float tilt = (float) Math.max(0.35D, Math.sin(Math.toRadians(shown.pitchDegrees())));
        float yaw = net.worldbinder.render.MarkerAngles.normalize(net.worldbinder.render.MarkerAngles.look(mc.player,partial) - (float) shown.yawDegrees());
        if (hidden) {
            int color = WbTheme.withAlpha(WbTheme.ACCENT, 0xA0);
            context.fill(Math.round(fx), Math.round(fy) - 14, Math.round(fx) + 1, Math.round(fy), color);
            WbChrome.circleOutline(context, Math.round(fx), Math.round(fy) - 17, 3, color);
        }
        context.pose().pushMatrix();
        context.pose().translate(fx, fy);
        context.pose().scale(1.0F, tilt);
        WbChrome.fillCircle(context, 1, 2, 8, 0x50000000);
        MapMarkers.drawPlayerArrow(context, 0.0F, 0.0F, yaw, 0.9F, hidden ? WbTheme.withAlpha(WbTheme.ACCENT, 0x90) : WbTheme.ACCENT, true);
        context.pose().popMatrix();
    }

    private void drawCompass3d(GuiGraphicsExtractor context, int x, int y, double yaw) {
        int size = 22;
        int cx = x + size / 2;
        int cy = y + size / 2;
        WbChrome.fillCircle(context, cx, cy, size / 2, 0xC0101720);
        WbChrome.circleOutline(context, cx, cy, size / 2, WbTheme.withAlpha(WbTheme.ACCENT, 0x90));
        for (int i = 0; i < 4; i++) {
            double angle = Math.toRadians(i * 90.0D - yaw);
            int lx = (int) Math.round(cx + Math.sin(angle) * 7.0D);
            int ly = (int) Math.round(cy - Math.cos(angle) * 7.0D);
            if (i == 0) {
                context.text(font, Component.literal("N").withStyle(ChatFormatting.BOLD), lx - 2, ly - 4, WbTheme.ERROR, false);
            } else {
                context.fill(lx - 1, ly - 1, lx + 1, ly + 1, WbTheme.TEXT_SOFT);
            }
        }
    }

    // ------------------------------------------------------------------ waypoints

    private double[] waypointScreen(WorldBinderConfig.MapWaypoint point, boolean view3d) {
        if (view3d) {
            double[] p = Map3DView.shared().project(point.x + 0.5D, point.y, point.z + 0.5D, mapW(), mapH());
            return p == null ? null : new double[] {mapX() + p[0], mapY() + p[1]};
        }
        return new double[] {screenXOfBlock(point.x + 0.5D), screenYOfBlock(point.z + 0.5D)};
    }

    protected void drawWaypoints(GuiGraphicsExtractor context, int mouseX, int mouseY, boolean view3d) {
        if(!liveView())return;
        hoveredWaypoint = null;
        if (!WorldBinder.config().mapShowWaypoints) {
            return;
        }
        double best = 64.0D;
        int left = mapX() + 8;
        int top = mapY() + 8;
        int right = mapX() + mapW() - 8;
        int bottom = mapY() + mapH() - 8;
        for (WorldBinderConfig.MapWaypoint point : MapWaypoints.current()) {
            double[] p = waypointScreen(point, view3d);
            if (p == null) continue;
            int x = (int) Math.round(p[0]);
            int y = (int) Math.round(p[1]);
            boolean inside = x >= left && x <= right && y >= top + 24 && y <= bottom;
            if (!inside) {
                // edge marker pointing towards the off-screen waypoint
                int ex = Math.max(left, Math.min(right, x));
                int ey = Math.max(top, Math.min(bottom, y));
                WbChrome.fillCircle(context, ex, ey, 4, 0xD0050709);
                WbChrome.fillCircle(context, ex, ey, 3, point.color);
                continue;
            }
            float pulse = point.death ? WbMotion.pulse(1600L) : 0.0F;
            int stem = view3d ? 10 : 6;
            int headY = y - stem - 4;
            context.fill(x, y - stem, x + 1, y, 0xC0000000 | (point.color & 0xFFFFFF));
            context.fill(x - 2, y, x + 3, y + 1, 0x70000000);
            WbChrome.fillCircle(context, x, headY, 6, 0xE0050709);
            WbChrome.fillCircle(context, x, headY, 5, WbMotion.mix(point.color, 0xFFFFFFFF, pulse * 0.35F));
            (point.death ? WbIcon.CLOSE : WbIcon.STAR).draw(context, x - 3, headY - 3, 1, 0xFF0B1016);
            String label = MapWaypoints.label(point);
            if (zoom >= 0.75D || view3d) {
                int w = font.width(label) + 8;
                WbChrome.rounded(context, x - w / 2, headY - 18, w, 11, 0xC0000000);
                context.text(font, label, x - font.width(label) / 2, headY - 16, WbTheme.TEXT, false);
            }
            double dx = x - mouseX;
            double dy = headY - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < best) {
                best = distance;
                hoveredWaypoint = point;
            }
        }
        if (hoveredWaypoint != null) {
            hoveredEntity = null;
        }
    }

    protected void drawCompass(GuiGraphicsExtractor context, int x, int y) {
        WbChrome.rounded(context, x, y, 18, 24, 0xB0101720);
        WbChrome.roundedOutline(context, x, y, 18, 24, WbTheme.withAlpha(WbTheme.ACCENT, 0x80));
        WbIcon.COMPASS.draw(context, x + 6, y + 3, 1, WbTheme.ERROR);
        context.text(font, "N", x + 9 - font.width("N") / 2, y + 13, WbTheme.TEXT, false);
    }

    protected void drawEmptyState(GuiGraphicsExtractor context, int mx, int my, int mw, int mh) {
        int w = Math.min(340, mw - 40);
        int h = 86;
        int x = mx + (mw - w) / 2;
        int y = my + (mh - h) / 2;
        WbChrome.drawCardSurface(context, x, y, w, h, WbTheme.ACCENT, false, false);
        WbIcon.MAP.draw(context, x + 14, y + 12, 2, WbTheme.ACCENT);
        context.text(font, Component.literal(Lang.string("worldbinder.map.empty_title")).withStyle(ChatFormatting.BOLD), x + 36, y + 14, WbTheme.TEXT, true);
        WbText.drawWrapped(context, font, Lang.string("worldbinder.map.empty_hint_explore"), x + 14, y + 34, w - 28, WbTheme.TEXT_SOFT, 4);
    }
}
