package net.worldbinder.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.worldbinder.compat.ClientCompat;
import net.worldbinder.placement.ScenePlacementService;
import net.worldbinder.storage.StorageProgress;
import net.worldbinder.ui.component.*;
import net.worldbinder.util.*;

/** Placing a project changes the open world, on servers too. This screen shows what will happen before it starts. */
public final class WorldBinderPlacementScreen extends WbScaledScreen {
    private final Screen parent;
    private final ScenePlacementService placement;
    private final ScenePlacementService.Plan plan;
    private boolean replace;

    public WorldBinderPlacementScreen(Screen parent, ScenePlacementService placement, ScenePlacementService.Plan plan) {
        super(Lang.text("worldbinder.placement.title"));
        this.parent = parent; this.placement = placement; this.plan = plan;
    }

    private int panelWidth() { return Math.max(260, Math.min(460, width - 24)); }
    private int panelHeight() { return Math.min(226, height - 12); }
    private int left() { return (width - panelWidth()) / 2; }
    private int top() { return (height - panelHeight()) / 2; }

    @Override protected void initContent() {
        int x = left() + 20, w = panelWidth() - 40, half = (w - 8) / 2, bottom = top() + panelHeight() - 32;
        addRenderableWidget(WbButton.toggle(WbButton.create(x, bottom - 28, w, 22,
                Lang.text(replace ? "worldbinder.placement.mode.replace" : "worldbinder.placement.mode.keep"),
                Lang.text("worldbinder.placement.mode.tooltip"), b -> { replace = !replace; rebuild(); }), replace ? WbTheme.WARN : WbTheme.ACCENT, true));
        addRenderableWidget(WbButton.create(x, bottom, half, 22, Lang.text("worldbinder.gui.cancel"), null, b -> onClose()));
        var start = WbButton.create(x + half + 8, bottom, half, 22, Lang.text("worldbinder.placement.start"), null, b -> { placement.start(plan, replace); onClose(); });
        start.active = plan.commands() > 0;
        addRenderableWidget(replace || ScenePlacementService.onServer() ? WbButton.danger(start) : WbButton.primary(start));
    }

    @Override protected void renderContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        int x = left() + 20, w = panelWidth() - 40, y = top() + 14;
        WbChrome.drawBackdrop(graphics, width, height);
        WbChrome.drawPanel(graphics, left(), top(), panelWidth(), panelHeight());
        GuiText.drawCenteredTextWithShadow(graphics, font, title, width / 2, y, WbTheme.TEXT);
        y += 18;
        WbText.drawClipped(graphics, font, Lang.text("worldbinder.placement.project", plan.scene().name, plan.scene().blocks.size(), plan.scene().entities.size()), x, y, w, WbTheme.TEXT_SOFT);
        y += 14;
        WbText.drawClipped(graphics, font, Lang.text("worldbinder.placement.area", format(plan.min()), format(plan.max())), x, y, w, WbTheme.TEXT_SOFT);
        y += 14;
        WbText.drawClipped(graphics, font, Lang.text("worldbinder.placement.duration", StorageProgress.formatMillis(ScenePlacementService.estimatedMillis(plan.commands())), ScenePlacementService.commandsPerTick() * 20), x, y, w, WbTheme.TEXT_SOFT);
        y += 18;
        y += WbText.drawWrapped(graphics, font, warning(), x, y, w, WbTheme.WARN, 3) + 4;
        boolean permitted = ScenePlacementService.permitted();
        WbText.drawWrapped(graphics, font, Lang.text(permitted ? "worldbinder.placement.no_undo" : "worldbinder.placement.no_permission"), x, y, w, permitted ? WbTheme.TEXT_MUTED : WbTheme.ERROR, 2);
    }

    private net.minecraft.network.chat.Component warning() {
        if (!ScenePlacementService.onServer()) return Lang.text("worldbinder.placement.warning.local");
        var server = minecraft.getCurrentServer();
        return Lang.text("worldbinder.placement.warning.server", server == null ? "?" : server.name);
    }

    private static String format(BlockPos pos) { return pos.getX() + " " + pos.getY() + " " + pos.getZ(); }

    @Override public void onClose() { ClientCompat.setScreen(minecraft, parent); }
}
