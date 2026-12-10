package net.worldbinder.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.worldbinder.WorldBinder;
import net.worldbinder.capture.SceneCaptureService;
import net.worldbinder.ui.component.WbButton;
import net.worldbinder.ui.component.WbChrome;
import net.worldbinder.ui.component.WbLayout;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.ui.component.WbText;
import net.worldbinder.ui.component.WbTooltips;
import net.worldbinder.util.Lang;

public final class WorldBinderExistingWorldScreen extends net.worldbinder.ui.component.WbScreen {
    private final Screen parent;
    private final SceneCaptureService capture;

    public WorldBinderExistingWorldScreen(Screen parent, SceneCaptureService capture) {
        super(Lang.text("worldbinder.existing.title"));
        this.parent = parent;
        this.capture = capture;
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

    private void initScaled() {
        int panelW = Math.max(260, Math.min(500, width - 24));
        int left = (width - panelW) / 2;
        int y = height / 2 + 44;
        int gap = 10;
        int buttonW = Math.max(90, (panelW - 60 - gap) / 2);
        int buttonX = left + 30;
        addRenderableWidget(WbButton.create(buttonX, y, buttonW, 22, Lang.text("worldbinder.existing.overwrite"),
                Lang.text("worldbinder.existing.overwrite.tooltip"), b -> {
            if (capture.saveNowConfirmed()) {
                net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderStorageProgressScreen(parent));
            }
        }));
        addRenderableWidget(WbButton.create(buttonX + buttonW + gap, y, buttonW, 22, Lang.text("worldbinder.gui.cancel"),
                Lang.text("worldbinder.existing.cancel.tooltip"), b -> {
            net.worldbinder.compat.ClientCompat.setScreen(minecraft, parent);
        }));
    }

    @Override protected void extractFrame(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        int realWidth = width;
        int realHeight = height;
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        int virtualMouseX = uiScale.toVirtualX(mouseX);
        int virtualMouseY = uiScale.toVirtualY(mouseY);
        context.fill(0, 0, realWidth, realHeight, WbTheme.BACKDROP);
        context.pose().pushMatrix();
        context.pose().translate(uiScale.offsetX(), uiScale.offsetY());
        context.pose().scale(uiScale.scale(), uiScale.scale());
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
        WbChrome.drawBackdrop(context, width, height);
        int w = Math.max(260, Math.min(500, width - 24));
        int h = Math.max(156, Math.min(180, height - 24));
        int left = (width - w) / 2;
        int top = (height - h) / 2;
        WbChrome.drawPanel(context, left, top, w, h);
        net.worldbinder.util.GuiText.drawCenteredTextWithShadow(context, font, Lang.text("worldbinder.existing.header"), width / 2, top + 18, WbTheme.TEXT);
        WbChrome.drawDivider(context, left + 30, top + 38, w - 60);
        WbText.drawClipped(context, font, Lang.text("worldbinder.existing.message"), left + 30, top + 52, w - 60, WbTheme.TEXT_SOFT);
        WbText.drawClipped(context, font, Lang.text("worldbinder.existing.target", capture.targetFolderName()), left + 30, top + 74, w - 60, WbTheme.TEXT_MUTED);
        WbText.drawClipped(context, font, Lang.text("worldbinder.existing.help"), left + 30, top + 96, w - 60, WbTheme.TEXT_DIM);
        if (WorldBinder.config().confirmExistingWorld) {
            super.extractFrame(context, virtualMouseX, virtualMouseY, delta);
        }
        } finally {
            width = realWidth;
            height = realHeight;
            context.pose().popMatrix();
        }
        WbTooltips.showHovered(this, context, font, virtualMouseX, virtualMouseY, mouseX, mouseY);
    }
    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        return super.mouseClicked(WbLayout.virtualMouseEvent(event, width, height), doubleClick);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return super.mouseReleased(WbLayout.virtualMouseEvent(event, width, height));
    }

}
