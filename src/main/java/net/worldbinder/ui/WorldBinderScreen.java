package net.worldbinder.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.worldbinder.WorldBinder;
import net.worldbinder.capture.SceneCaptureService;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.placement.ScenePlacementService;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.selection.SelectionManager;
import net.worldbinder.status.OperationStatus;
import net.worldbinder.util.Chat;
import net.worldbinder.util.Lang;
import net.worldbinder.version.TargetMinecraftVersion;
import net.worldbinder.ui.component.WbButton;
import net.worldbinder.ui.component.WbChrome;
import net.worldbinder.ui.component.WbIcon;
import net.worldbinder.ui.component.WbLayout;
import net.worldbinder.ui.component.WbTheme;
import net.worldbinder.ui.component.WbTooltips;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class WorldBinderScreen extends WorldBinderScreenView {
    private static final WbIcon[] ARCHIVE_ICONS = {
            WbIcon.DOWNLOAD, WbIcon.FOLDER, WbIcon.PLAY, WbIcon.CHECK, WbIcon.EYE,
            WbIcon.COPY, WbIcon.SHIELD, WbIcon.RECOVERY, WbIcon.TRASH, WbIcon.LAYERS
    };

    public WorldBinderScreen(SelectionManager selections, SceneCaptureService capture, ScenePlacementService placement, SceneLibrary library) {
        this(selections, capture, placement, library, null);
    }

    public WorldBinderScreen(SelectionManager selections, SceneCaptureService capture, ScenePlacementService placement, SceneLibrary library, Screen parent) {
        super(selections, capture, placement, library, parent);
    }

    public void openAbout() {
        legalNoticeFirst = false;
        section = Section.ABOUT;
        contentScroll = 0;
        scrollTarget = -1;
        presetDropdownOpen = false;
        if (minecraft != null) rebuildWidgets();
    }

    public void openArchives() {openSection(Section.ARCHIVES);}
    public void openProject(Path path){
        library.refresh();int index=library.scenes().indexOf(path);
        if(index>=0){selectedArchiveIndex=index;archiveListOffset=index;}
        openSection(library.isRecovery(path)?Section.RECOVERY:Section.ARCHIVES);
    }
    public void openCapture() {openSection(Section.CAPTURE);}
    private void openSection(Section target) {
        section=target;contentScroll=0;scrollTarget=-1;presetDropdownOpen=false;
        if(minecraft!=null)rebuildWidgets();
    }

    public void openLegalNotice() {
        legalNoticeFirst = true;
        section = Section.ABOUT;
        contentScroll = 0;
        scrollTarget = -1;
        presetDropdownOpen = false;
        if (minecraft != null) rebuildWidgets();
    }

    @Override
    protected void init() {
        rebuildWidgets();
    }

    protected void rebuildWidgets() {
        int realWidth = width;
        int realHeight = height;
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
        if (archiveName != null) {
            pendingArchiveName = archiveName.getValue();
        }
        clearWidgets();
        archiveName = null;
        if (section != Section.CAPTURE) {
            presetDropdownOpen = false;
        }
        int panelWidth = panelWidth();
        int panelHeight = panelHeight();
        int left = WbLayout.left(width, panelWidth);
        int top = WbLayout.top(height, panelHeight);
        int maxScroll = maxContentScroll();
        if (contentScroll > maxScroll) {
            contentScroll = maxScroll;
        }
        int contentX = contentX(left);
        int contentW = contentWidth(panelWidth);
        int contentTop = top - contentScroll;

        addSidebar(left, top);
        if (section == Section.CAPTURE) {
            boolean narrowCapture = contentW < 620;
            int archiveW = Math.max(120, contentW - 36);
            int captureCardY = contentTop + captureCardOffset();
            int archiveY = captureCardY + 54;
            archiveName = new EditBox(font, contentX + 23, archiveY + 5, Math.max(110, archiveW - 10), 12, Lang.text("worldbinder.gui.archive_name"));
            archiveName.setBordered(false);
            archiveName.setMaxLength(64);
            WbTooltips.register(archiveName, Component.translatable("worldbinder.tooltip.archive_name"));
            archiveName.setValue(pendingArchiveName == null ? WorldBinder.config().defaultArchiveName : pendingArchiveName);
            clipContentWidget(archiveName);
            addRenderableWidget(archiveName);

            int targetY = captureCardY + 116;
            int targetX = contentX + 18;
            int targetW = captureTargetDropdownWidth(contentW);
            Button targetToggle = WbButton.dropdown(button(targetX, targetY, targetW, 22,
                    Lang.string("worldbinder.config.target_dropdown_value", WorldBinder.config().targetMinecraftVersion),
                    Component.translatable("worldbinder.tooltip.target_version"), b -> {
                        presetDropdownOpen = false;
                        net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderVersionPickerScreen(this,
                                WorldBinder.config().targetMinecraftVersion, selected -> {
                                    WorldBinder.config().targetMinecraftVersion = selected;
                                    WorldBinder.config().save();
                                }));
                    }), WbTheme.ACCENT_RIGHT, false);
            clipContentWidget(targetToggle);
            addRenderableWidget(targetToggle);
        }

        if (section == Section.OVERVIEW) {
            overviewWidgets(contentX, contentTop, contentW);
        } else if (section == Section.CAPTURE) {
            captureWidgets(contentX, contentTop, contentW);
        } else if (section == Section.MAP) {
            mapWidgets(contentX, contentTop, contentW);
        } else if (section == Section.ARCHIVES) {
            archiveWidgets(contentX, top, false);
        } else if (section == Section.RECOVERY) {
            archiveWidgets(contentX, top, true);
        } else if (section == Section.SETTINGS) {
            settingsWidgets(contentX, contentTop);
        } else if (section == Section.TOOLS) {
            toolsWidgets(contentX, contentTop, contentW);
        } else if (section == Section.ABOUT && !legalNoticeFirst) {
            int linkWidth = Math.min(170, Math.max(108, (contentW - 52) / 2));
            addRenderableWidget(clipContentWidget(WbButton.quiet(WbButton.create(contentX + 20, contentTop + 238,
                    linkWidth, 22,
                    Component.translatable("worldbinder.about.feedback_button"),
                    Component.translatable("worldbinder.about.feedback_tooltip"),
                    b -> net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this,
                            java.net.URI.create("https://github.com/Philiipp06/WorldBinder/issues"))))));
            addRenderableWidget(clipContentWidget(WbButton.primary(WbButton.create(contentX + 26 + linkWidth, contentTop + 238,
                    linkWidth, 22, Component.translatable("worldbinder.legal.details"),
                    Component.translatable("worldbinder.about.legal_tooltip"), b -> {
                        legalNoticeFirst = true;
                        contentScroll = 0;
                        scrollTarget = -1;
                        rebuildWidgets();
                    }))));
        }

        Button close = WbButton.icon(WbButton.quiet(WbButton.create(left + panelWidth - 116, top + panelHeight - 32, 96, 22,
                Lang.string("worldbinder.gui.close"), Component.translatable("worldbinder.tooltip.close"), b -> onClose())), WbIcon.CLOSE);
        WbTooltips.hint(close, Lang.text("worldbinder.key.escape"));
        addRenderableWidget(close);
        Button interfaceSettings = WbButton.iconOnly(WbButton.quiet(WbButton.create(left + panelWidth - 144, top + panelHeight - 32, 22, 22,
                Lang.string("worldbinder.config.tab.display"), Component.translatable("worldbinder.tooltip.open_interface"),
                b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, WorldBinderConfigScreen.display(this)))), WbIcon.PALETTE);
        addRenderableWidget(interfaceSettings);
        Button movementSettings = WbButton.iconOnly(WbButton.quiet(WbButton.create(left + panelWidth - 172, top + panelHeight - 32, 22, 22,
                Lang.string("worldbinder.config.tab.movement"), Component.translatable("worldbinder.tooltip.open_movement"),
                b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, WorldBinderConfigScreen.movement(this)))), WbIcon.MOVEMENT);
        addRenderableWidget(movementSettings);
        addRenderableWidget(WbButton.iconOnly(WbButton.quiet(WbButton.create(left+panelWidth-200,top+panelHeight-32,22,22,
                Lang.text("worldbinder.recording_tools.title"),Lang.text("worldbinder.scanner.help"),b->net.worldbinder.compat.ClientCompat.setScreen(minecraft,new WorldBinderRecordingToolsScreen(this)))),WbIcon.SEARCH));
        addRenderableWidget(WbButton.iconOnly(WbButton.quiet(WbButton.create(left+panelWidth-228,top+panelHeight-32,22,22,
                Lang.text("worldbinder.network.projects"),Lang.text("worldbinder.network.projects_help"),b->net.worldbinder.compat.ClientCompat.setScreen(minecraft,new WorldBinderNetworkProjectsScreen(this)))),WbIcon.GLOBE));
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }
    private void addSidebar(int left, int top) {
        int panelWidth = panelWidth();
        int panelHeight = panelHeight();
        int sidebarWidth = WbLayout.sidebarWidth(panelWidth);
        if (sidebarWidth <= 0) {
            return;
        }
        int buttonX = left + 12;
        int buttonW = Math.max(68, sidebarWidth - 24);
        int buttonH = WbLayout.sidebarButtonHeight(panelHeight);
        int y = top + (panelHeight < 390 ? 58 : 76);
        int step = WbLayout.sidebarStep(panelHeight);
        boolean compact = panelWidth < 430;
        for (Section target : Section.values()) {
            String label = compact || (panelWidth < 520 && target == Section.ARCHIVES)
                    ? compactSectionLabel(target)
                    : target.title();
            Button widget = WbButton.tab(WbButton.create(buttonX, y, buttonW, buttonH, label, target.subtitle(), button -> {
                if (section != target) sectionChangedMillis = System.currentTimeMillis();
                section = target;
                legalNoticeFirst = false;
                contentScroll = 0;
                scrollTarget = -1;
                presetDropdownOpen = false;
                pendingDeletePath = null;
                pendingDeleteMillis = 0L;
                rebuildWidgets();
            }), sectionAccent(target), section == target);
            WbButton.icon(widget, target.icon);
            if (target == Section.RECOVERY && library.recoveryCount() > 0) {
                WbButton.badge(widget, Integer.toString(library.recoveryCount()));
            }
            WbTooltips.hint(widget, Lang.text("worldbinder.shortcut.next_tab"));
            addRenderableWidget(widget);
            y += step;
        }
    }

    private String compactSectionLabel(Section target) {
        return target.shortTitle();
    }

    @Override
    protected int captureTargetDropdownWidth(int contentW) {
        return Math.max(44, Math.min(contentW - 36, 520));
    }

    private void overviewWidgets(int x, int top, int width) {
        boolean tiny = WbLayout.tiny(panelWidth(), panelHeight());
        int bottom = WbLayout.contentBottom(top, panelHeight());
        int gap = tiny ? 5 : 8;
        int rowH = tiny ? 20 : 23;
        int cols = width < 430 ? 2 : 3;
        int buttonW = Math.max(54, (width - 36 - gap * (cols - 1)) / cols);
        int rows = library.recoveryCount() > 0 && cols == 3 ? 2 : 2;
        int y = bottom - rows * rowH - (rows - 1) * 6 - 4;

        addRenderableWidget(WbButton.icon(WbButton.primary(worldButton(x + 18, y, buttonW, rowH,
                capture.isRoamingCapture() ? Lang.string("worldbinder.gui.finish_export") : Lang.string("worldbinder.gui.start_capture"),
                Component.translatable("worldbinder.tooltip.start_download"),
                b -> startRoamingCaptureWithLegalReminder())), capture.isRoamingCapture() ? WbIcon.STOP : WbIcon.PLAY));
        addRenderableWidget(WbButton.icon(worldButton(x + 18 + (buttonW + gap), y, buttonW, rowH,
                capture.isCapturing() && capture.isPaused() ? Lang.string("worldbinder.gui.resume_capture") : Lang.string("worldbinder.gui.pause_capture"),
                Component.translatable("worldbinder.tooltip.pause_capture"),
                b -> { capture.togglePause(); rebuildWidgets(); }), capture.isCapturing() && capture.isPaused() ? WbIcon.PLAY : WbIcon.PAUSE));

        if (cols == 3) {
            addRenderableWidget(WbButton.icon(worldButton(x + 18 + (buttonW + gap) * 2, y, buttonW, rowH,
                    Lang.string("worldbinder.gui.open_f10_map"), Component.translatable("worldbinder.tooltip.open_map"),
                    b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderMapScreen(this))), WbIcon.MAP));
            y += rowH + 6;
            addRenderableWidget(WbButton.icon(worldButton(x + 18, y, buttonW, rowH,
                    Lang.string(placement.active() ? "worldbinder.placement.stop" : "worldbinder.gui.place_latest"), Component.translatable("worldbinder.tooltip.place_latest"),
                    b -> { if (placement.active()) { placement.cancel(); rebuildWidgets(); } else placement.placeLatestAtPlayer(); }), placement.active() ? WbIcon.STOP : WbIcon.DOWNLOAD));
            addRenderableWidget(WbButton.icon(button(x + 18 + (buttonW + gap), y, buttonW, rowH,
                    Lang.string("worldbinder.gui.open_archives"), Component.translatable("worldbinder.archives.tooltip"),
                    b -> { section = Section.ARCHIVES; sectionChangedMillis = System.currentTimeMillis(); rebuildWidgets(); }), WbIcon.ARCHIVE));
            addRenderableWidget(WbButton.icon(button(x + 18 + (buttonW + gap) * 2, y, buttonW, rowH,
                    library.recoveryCount() > 0 ? Lang.string("worldbinder.section.recovery") : Lang.string("worldbinder.section.tools"),
                    library.recoveryCount() > 0 ? Component.translatable("worldbinder.recovery.sessions.tooltip") : Component.translatable("worldbinder.section.tools.tooltip"),
                    b -> { section = library.recoveryCount() > 0 ? Section.RECOVERY : Section.TOOLS; sectionChangedMillis = System.currentTimeMillis(); rebuildWidgets(); }),
                    library.recoveryCount() > 0 ? WbIcon.RECOVERY : WbIcon.TOOLS));
        } else {
            addRenderableWidget(WbButton.icon(worldButton(x + 18, y + rowH + 6, buttonW, rowH,
                    Lang.string("worldbinder.gui.f10_map"), Component.translatable("worldbinder.tooltip.open_map"),
                    b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderMapScreen(this))), WbIcon.MAP));
            addRenderableWidget(WbButton.icon(button(x + 18 + (buttonW + gap), y + rowH + 6, buttonW, rowH,
                    Lang.string("worldbinder.section.archives.short"), Component.translatable("worldbinder.archives.tooltip"),
                    b -> { section = Section.ARCHIVES; sectionChangedMillis = System.currentTimeMillis(); rebuildWidgets(); }), WbIcon.ARCHIVE));
        }
    }
private void captureWidgets(int x, int top, int width) {
        boolean narrow = width < 620;
        int captureCardY = top + captureCardOffset();
        int actionY = captureCardY + 154;
        int actionW = Math.max(92, Math.min(210, (width - 48) / 2));
        Button start = worldButton(x + 18, actionY, actionW, 23,
                capture.isRoamingCapture() ? Lang.string("worldbinder.gui.finish") : Lang.string("worldbinder.gui.start"),
                Component.translatable("worldbinder.tooltip.start_download"),
                b -> startRoamingCaptureWithLegalReminder());
        Button pause = worldButton(x + 28 + actionW, actionY, actionW, 23,
                capture.isPaused() ? Lang.string("worldbinder.gui.resume") : Lang.string("worldbinder.gui.pause"),
                Component.translatable("worldbinder.tooltip.pause_capture"),
                b -> { capture.togglePause(); rebuildWidgets(); });
        WbButton.icon(WbButton.primary(start), capture.isRoamingCapture() ? WbIcon.STOP : WbIcon.PLAY);
        WbButton.icon(pause, capture.isPaused() ? WbIcon.PLAY : WbIcon.PAUSE);
        clipContentWidget(start);
        clipContentWidget(pause);
        addRenderableWidget(start);
        addRenderableWidget(pause);

        int presetY = captureCardY + (narrow ? 244 : 228);
        int gap = 8;
        int presetButtonY = presetY + 86;
        String[] labelKeys = {
                "worldbinder.gui.preset_safe",
                "worldbinder.gui.preset_balanced",
                "worldbinder.gui.preset_fast",
                "worldbinder.gui.preset_extreme"
        };
        String[] tooltipKeys = {
                "worldbinder.tooltip.preset_safe",
                "worldbinder.tooltip.preset_balanced",
                "worldbinder.tooltip.preset_fast",
                "worldbinder.tooltip.preset_extreme"
        };
        net.worldbinder.config.WorldBinderConfig.PerformancePreset[] presets = {
                net.worldbinder.config.WorldBinderConfig.PerformancePreset.SAFE,
                net.worldbinder.config.WorldBinderConfig.PerformancePreset.BALANCED,
                net.worldbinder.config.WorldBinderConfig.PerformancePreset.FAST,
                net.worldbinder.config.WorldBinderConfig.PerformancePreset.EXTREME
        };
        int presetMenuW = Math.min(230, Math.max(146, width - 36));
        Button presetToggle = WbButton.dropdown(button(x + 18, presetButtonY, presetMenuW, 22,
                Lang.string("worldbinder.capture.preset_dropdown_value", capturePresetLabel()), Component.translatable("worldbinder.tooltip.presets_card"), b -> {
                    presetDropdownOpen = !presetDropdownOpen;
                    rebuildWidgets();
                    if (presetDropdownOpen) {
                        revealPresetDropdown();
                    }
                }), WbTheme.WARN, presetDropdownOpen);
        clipContentWidget(presetToggle);
        addRenderableWidget(presetToggle);
        if (presetDropdownOpen) {
            for (int i = 0; i < labelKeys.length; i++) {
                final int idx = i;
                boolean selected = WorldBinder.config().performancePreset == presets[i];
                Button preset = WbButton.tab(button(x + 18, presetButtonY + 29 + i * 20, presetMenuW, 20,
                        Lang.string(labelKeys[i]),
                        Component.translatable(tooltipKeys[i]),
                        b -> {
                            WorldBinder.config().setPreset(presets[idx]);
                            presetDropdownOpen = false;
                            rebuildWidgets();
                        }), WbTheme.WARN, selected);
                clipContentWidget(preset);
                addRenderableWidget(preset);
            }
        }
        int actionRowY = presetButtonY + (presetDropdownOpen ? 120 : 38);
        int actionCols = width < 560 ? 1 : 3;
        int capW = actionCols == 1 ? Math.min(width - 36, 240) : Math.max(96, Math.min(210, (width - 62) / 3));
        Button pos = worldButton(x + 18, actionRowY, capW, 22, Lang.string("worldbinder.gui.capture_position"), Component.translatable("worldbinder.tooltip.capture_position"),
                b -> captureWorldArchiveWithLegalReminder());
        Button scene = worldButton(actionCols == 1 ? x + 18 : x + 28 + capW, actionCols == 1 ? actionRowY + 28 : actionRowY, capW, 22, Lang.string("worldbinder.gui.capture_scene"), Component.translatable("worldbinder.tooltip.capture_scene"),
                b -> captureSceneWithLegalReminder());
        Button settings = button(actionCols == 1 ? x + 18 : x + 38 + capW * 2, actionCols == 1 ? actionRowY + 56 : actionRowY, capW, 22,
                Lang.string("worldbinder.gui.custom_settings"), Component.translatable("worldbinder.tooltip.custom_settings"),
                b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, WorldBinderConfigScreen.performance(this)));
        WbButton.icon(pos, WbIcon.TARGET);
        WbButton.icon(scene, WbIcon.CAPTURE);
        WbButton.icon(settings, WbIcon.SETTINGS);
        WbButton.icon(presetToggle, WbIcon.PERFORMANCE);
        clipContentWidget(pos);
        clipContentWidget(scene);
        clipContentWidget(settings);
        addRenderableWidget(pos);
        addRenderableWidget(scene);
        addRenderableWidget(settings);
    }

private void mapWidgets(int x, int top, int width) {
        int bottom = WbLayout.contentBottom(top, panelHeight());
        int y = bottom - 54;
        int buttonW = Math.max(104, Math.min(150, (width - 44) / 2));
        addRenderableWidget(WbButton.icon(WbButton.primary(worldButton(x + 18, y, buttonW, 25, Lang.string("worldbinder.gui.open_f10_map"), Component.translatable("worldbinder.tooltip.open_map"),
                b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderMapScreen(this)))), WbIcon.MAP));
        addRenderableWidget(WbButton.icon(worldButton(x + 30 + buttonW, y, buttonW, 25, Lang.string("worldbinder.gui.profiler"), Component.translatable("worldbinder.tooltip.profiler"),
                b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderProfilerScreen(this))), WbIcon.PERFORMANCE));
    }
private void archiveWidgets(int x, int top, boolean recoveryOnly) {
        normalizeArchiveSelection(recoveryOnly);
        int width = contentWidth(panelWidth());
        int bottom = WbLayout.contentBottom(top, panelHeight());
        int gap = 6;
        int rows = archiveActionRows(width);
        int cols = (ARCHIVE_ICONS.length + rows - 1) / rows;
        int rowH = 21;
        int y = bottom - rows * rowH - (rows - 1) * 6 - 4;
        int buttonW = Math.max(58, (width - 36 - gap * (cols - 1)) / cols);

        Button[] buttons = new Button[10];
        String[] labelKeys = {
                "worldbinder.gui.place",
                "worldbinder.gui.folder",
                "worldbinder.gui.continue",
                "worldbinder.gui.finalize",
                "worldbinder.gui.preview",
                "worldbinder.gui.duplicate",
                "worldbinder.gui.validate",
                "worldbinder.gui.refresh",
                "worldbinder.gui.delete",
                "worldbinder.gui.revisions"
        };
        Button.OnPress[] actions = new Button.OnPress[] {
                b -> placeSelectedArchive(),
                b -> openSelectedArchive(),
                b -> continueSelectedRecovery(),
                b -> finalizeSelectedRecovery(),
                b -> exportSelectedPreview(),
                b -> saveSelectedAsArchive(),
                b -> validateSelectedArchive(),
                b -> { library.refresh(); selectedArchiveIndex = Math.min(selectedArchiveIndex, Math.max(0, library.scenes().size() - 1)); rebuildWidgets(); },
                b -> deleteSelectedArchive(),
                b -> { if (selectedArchive() != null) net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderRevisionsScreen(this, library, selectedArchive())); }
        };
        Component[] tooltips = new Component[] {
                Component.translatable("worldbinder.tooltip.place_latest"),
                Component.translatable("worldbinder.tooltip.open_saves_folder"),
                Component.translatable("worldbinder.tooltip.continue_recovery"),
                Component.translatable("worldbinder.tooltip.finalize_recovery"),
                Component.translatable("worldbinder.tooltip.export_preview"),
                Component.translatable("worldbinder.tooltip.save_as_archive"),
                Component.translatable("worldbinder.tooltip.validate_selected"),
                Component.translatable("worldbinder.tooltip.refresh"),
                Component.translatable("worldbinder.tooltip.delete_archive"),
                Component.translatable("worldbinder.tooltip.revisions")
        };
        for (int i = 0; i < labelKeys.length; i++) {
            int row = i / cols;
            int col = i % cols;
            boolean requiresWorld = i == 0 || i == 2;
            Component tooltip = requiresWorld && !worldAvailable()
                    ? Component.translatable("worldbinder.tooltip.world_required")
                    : tooltips[i];
            Button created = addRenderableWidget(button(x + 18 + col * (buttonW + gap), y + row * (rowH + 6), buttonW, rowH, Lang.string(labelKeys[i]), tooltip, actions[i]));
            WbButton.icon(created, ARCHIVE_ICONS[i]);
            if (i == 8) WbButton.danger(created);
            buttons[i] = created;
        }
        placeSelectedButton = buttons[0];
        openSelectedButton = buttons[1];
        continueRecoveryButton = buttons[2];
        finalizeRecoveryButton = buttons[3];
        exportPreviewButton = buttons[4];
        saveAsArchiveButton = buttons[5];
        validateSelectedButton = buttons[6];
        deleteSelectedButton = buttons[8];
        revisionsButton = buttons[9];
        updateArchiveButtonState();
        measureArchives();
    }

    /** Sizes come from the disk, so they are read once in the background when the page opens. */
    private void measureArchives() {
        List<Path> archives = library.scenes();
        if (archives.equals(measuredArchives)) return;
        measuredArchives = archives;
        CompletableFuture.runAsync(() -> {
            for (Path path : archives) {
                var revision = net.worldbinder.storage.ProjectRevisions.read(library, path);
                if (revision != null) archiveSizes.put(path, revision.bytes());
            }
        });
    }

    private void validationWidgets(int x, int top) {
        exportPreviewButton = addRenderableWidget(button(x + 18, top + 316, 130, 23, Lang.string("worldbinder.gui.export_preview"), Component.translatable("worldbinder.tooltip.export_preview"), b -> exportSelectedPreview()));
        validateSelectedButton = addRenderableWidget(button(x + 160, top + 316, 130, 23, Lang.string("worldbinder.gui.validate_selected"), Component.translatable("worldbinder.tooltip.validate_selected"), b -> validateSelectedArchive()));
        openSelectedButton = addRenderableWidget(button(x + 302, top + 316, 130, 23, Lang.string("worldbinder.gui.open_folder"), Component.translatable("worldbinder.tooltip.open_saves_folder"), b -> openSelectedArchive()));
        addRenderableWidget(button(x + 444, top + 316, 90, 23, Lang.string("worldbinder.gui.refresh"), Component.translatable("worldbinder.tooltip.refresh"), b -> { library.refresh(); rebuildWidgets(); }));
        updateArchiveButtonState();
    }
private void settingsWidgets(int x, int top) {
        int bottom = WbLayout.contentBottom(top, panelHeight());
        int w = Math.min(170, Math.max(110, contentWidth(panelWidth()) - 36));
        addRenderableWidget(WbButton.icon(WbButton.primary(button(x + 18, bottom - 28, w, 23, Lang.string("worldbinder.gui.open_full_settings"), Component.translatable("worldbinder.tooltip.settings"),
                b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderConfigScreen(this)))), WbIcon.SETTINGS));
    }
private void toolsWidgets(int x, int top, int width) {
        int bottom = WbLayout.contentBottom(top, panelHeight());
        int gap = 6;
        int cols = width < 460 ? 2 : 4;
        int buttonW = Math.max(70, (width - 36 - gap * (cols - 1)) / cols);
        int y = bottom - (cols == 2 ? 52 : 26);
        addRenderableWidget(worldButton(x + 18, y, buttonW, 23, Lang.string("worldbinder.section.map"), Component.translatable("worldbinder.tooltip.open_map"), b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderMapScreen(this))));
        addRenderableWidget(worldButton(x + 18 + (buttonW + gap), y, buttonW, 23, Lang.string("worldbinder.gui.profiler"), Component.translatable("worldbinder.tooltip.profiler"), b -> net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderProfilerScreen(this))));
        if (cols == 4) {
            addRenderableWidget(button(x + 18 + (buttonW + gap) * 2, y, buttonW, 23, Lang.string("worldbinder.gui.open_saves"), Component.translatable("worldbinder.tooltip.open_saves_folder"),
                    b -> net.worldbinder.util.PathOpener.open(net.worldbinder.io.WorldBinderPaths.WORLDS)));
            addRenderableWidget(captureCancelButton(x + 18 + (buttonW + gap) * 3,y,buttonW));
        } else {
            addRenderableWidget(button(x + 18, y + 29, buttonW, 23, Lang.string("worldbinder.gui.open_saves"), Component.translatable("worldbinder.tooltip.open_saves_folder"),
                    b -> net.worldbinder.util.PathOpener.open(net.worldbinder.io.WorldBinderPaths.WORLDS)));
            addRenderableWidget(captureCancelButton(x + 18 + (buttonW + gap),y+29,buttonW));
        }
    }

    private Button captureCancelButton(int x,int y,int width) {
        var result=button(x,y,width,23,Lang.string("worldbinder.gui.cancel"),Component.translatable("worldbinder.tooltip.cancel_capture"),
                b->{capture.cancelActiveCapture();rebuildWidgets();});
        result.active=result.active&&capture.isCapturing()&&!capture.isSaving();return result;
    }

    private String capturePresetLabel() {
        return switch (WorldBinder.config().performancePreset == null ? net.worldbinder.config.WorldBinderConfig.PerformancePreset.CUSTOM : WorldBinder.config().performancePreset) {
            case SAFE -> Lang.string("worldbinder.gui.preset_safe");
            case BALANCED -> Lang.string("worldbinder.gui.preset_balanced");
            case FAST -> Lang.string("worldbinder.gui.preset_fast");
            case EXTREME -> Lang.string("worldbinder.gui.preset_extreme");
            case CUSTOM -> Lang.string("worldbinder.gui.custom_mode");
        };
    }

    private void startRoamingCaptureWithLegalReminder() {
        if (capture.isRoamingCapture()) {
            capture.finishActiveCapture();
            return;
        }
        applyCaptureInputs();
        runWithCapturePrompt(name -> {
            capture.toggleRoamingCapture(name);
            if (archiveName != null) archiveName.setValue(name);
            rebuildWidgets();
        }, Lang.string("worldbinder.gui.start_saving"));
    }

    private void captureWorldArchiveWithLegalReminder() {
        applyCaptureInputs();
        runWithCapturePrompt(name -> {
            capture.captureWorldArchive(name);
            if (archiveName != null) archiveName.setValue(name);
            rebuildWidgets();
        }, Lang.string("worldbinder.gui.start_saving"));
    }

    private void captureSceneWithLegalReminder() {
        applyCaptureInputs();
        runWithCapturePrompt(name -> {
            capture.captureScene(name);
            if (archiveName != null) archiveName.setValue(name);
            rebuildWidgets();
        }, Lang.string("worldbinder.gui.start_saving"));
    }

    private void runWithCapturePrompt(java.util.function.Consumer<String> action, String label) {
        net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderLegalStartScreen(this, action, label, currentArchiveName()));
    }

    private Button button(int x, int y, int width, int height, String label, Component tooltip, Button.OnPress action) {
        return clipContentWidget(WbButton.create(x, y, width, height, label, tooltip, action));
    }

    private Button worldButton(int x, int y, int width, int height, String label, Component tooltip, Button.OnPress action) {
        boolean available = worldAvailable();
        Button button = button(
                x,
                y,
                width,
                height,
                label,
                available ? tooltip : Component.translatable("worldbinder.tooltip.world_required"),
                action
        );
        button.active = button.active && available;
        return button;
    }

    @Override
    protected boolean worldAvailable() {
        return minecraft != null && minecraft.player != null && minecraft.level != null;
    }

    @Override
    public void onClose() {
        if (parent != null) {
            net.worldbinder.compat.ClientCompat.setScreen(minecraft, parent);
        } else {
            super.onClose();
        }
    }

    private void updateArchiveButtonState() {
        Path selected = selectedArchive();
        boolean hasSelection = selected != null;
        boolean recovery = library.isRecovery(selected);
        if (placeSelectedButton != null) placeSelectedButton.active = hasSelection && !recovery && worldAvailable();
        if (openSelectedButton != null) openSelectedButton.active = hasSelection;
        if (continueRecoveryButton != null) continueRecoveryButton.active = hasSelection && !capture.isCapturing() && worldAvailable();
        if (finalizeRecoveryButton != null) {
            boolean reexport = hasSelection && !recovery && library.canReexport(selected);
            finalizeRecoveryButton.active = hasSelection && (library.canFinalizeRecovery(selected) || reexport);
            finalizeRecoveryButton.setMessage(Component.literal(Lang.string(reexport ? "worldbinder.gui.reexport" : "worldbinder.gui.finalize_recovery")));
            WbTooltips.register(finalizeRecoveryButton, Component.translatable(reexport ? "worldbinder.tooltip.reexport" : "worldbinder.tooltip.finalize_recovery"));
        }
        if (saveAsArchiveButton != null) saveAsArchiveButton.active = hasSelection;
        if (revisionsButton != null) revisionsButton.active = hasSelection;
        if (exportPreviewButton != null) exportPreviewButton.active = hasSelection;
        if (validateSelectedButton != null) validateSelectedButton.active = hasSelection;
        if (deleteSelectedButton != null) {
            deleteSelectedButton.active = hasSelection;
            boolean armed = hasSelection && selected.equals(pendingDeletePath) && System.currentTimeMillis() - pendingDeleteMillis < 5000L;
            deleteSelectedButton.setMessage(Component.literal(armed ? Lang.string("worldbinder.gui.confirm_delete") : Lang.string("worldbinder.gui.delete")));
        }
    }
    @Override
    protected Path selectedArchive() {
        List<Path> scenes = library.scenes();
        if (scenes.isEmpty()) {
            return null;
        }
        selectedArchiveIndex = Math.max(0, Math.min(selectedArchiveIndex, scenes.size() - 1));
        return scenes.get(selectedArchiveIndex);
    }

    @Override
    protected Path selectedArchiveForRows(List<Path> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        Path selected = selectedArchive();
        if (selected != null && rows.contains(selected)) {
            return selected;
        }
        Path fallback = rows.get(Math.min(Math.max(0, selectedArchiveIndex), rows.size() - 1));
        int index = library.scenes().indexOf(fallback);
        if (index >= 0) {
            selectedArchiveIndex = index;
        }
        return fallback;
    }

    private void normalizeArchiveSelection(boolean recoveryOnly) {
        selectedArchiveForRows(archiveRows(recoveryOnly));
    }

    private void placeSelectedArchive() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_saved_archive"));
            return;
        }
        placement.placeAtPlayer(selected);
    }

    private void openSelectedArchive() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_archive_selected"));
            return;
        }
        net.worldbinder.util.PathOpener.open(java.nio.file.Files.isDirectory(selected) ? selected : selected.getParent());
    }

    private void finalizeSelectedRecovery() {
        Path selected = selectedArchive();
        if (selected != null && !library.isRecovery(selected) && library.canReexport(selected)) {
            reexportSelected(selected);
            return;
        }
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_recovery_selected"));
            return;
        }
        if (!library.canFinalizeRecovery(selected)) {
            Chat.warn(Lang.string("worldbinder.chat.recovery_not_completed"));
            return;
        }
        setArchiveActionsActive(false);
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_title"), net.worldbinder.util.Lang.stored("worldbinder.operation.finalizing_recovery"));
        CompletableFuture.supplyAsync(() -> {
            try {
                return library.finalizeRecovery(selected);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }).whenComplete((finalized, throwable) -> runOnClient(() -> {
            if (throwable == null) {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_finalized"));
                Chat.info(Lang.string("worldbinder.chat.recovery_finalized", finalized.getFileName()));
                selectedArchiveIndex = 0;
                rebuildWidgets();
            } else {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.recovery_finalize_failed"));
                Chat.error(Lang.string("worldbinder.chat.recovery_finalize_failed"));
                WorldBinder.LOGGER.warn("Failed to finalize recovery", throwable);
                setArchiveActionsActive(true);
            }
        }));
    }

    private void reexportSelected(Path selected) {
        setArchiveActionsActive(false);
        CompletableFuture.supplyAsync(() -> {
            try { return library.read(selected); } catch (Exception exception) { throw new RuntimeException(exception); }
        }).whenComplete((scene, failure) -> runOnClient(() -> {
            setArchiveActionsActive(true);
            if (failure != null) { Chat.error(Lang.string("worldbinder.chat.reexport_failed")); return; }
            net.worldbinder.compat.ClientCompat.setScreen(minecraft, new WorldBinderExportScreen(this, scene,
                    Lang.string("worldbinder.export.review.archive", scene.chunkSnapshotCount()), () -> reexportReviewed(selected,scene)));
        }));
    }

    private void reexportReviewed(Path selected, net.worldbinder.scene.WorldScene scene) {
        setArchiveActionsActive(false);
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.reexport_title"), net.worldbinder.util.Lang.stored("worldbinder.operation.reexporting"));
        CompletableFuture.supplyAsync(() -> {
            try {
                return library.reexport(selected, scene);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }).whenComplete((exported, throwable) -> runOnClient(() -> {
            if (throwable == null) {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.reexport_done"));
                Chat.info(Lang.string("worldbinder.chat.reexport_done", exported.getFileName()));
                selectedArchiveIndex = 0;
                rebuildWidgets();
            } else {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.reexport_failed"));
                Chat.error(Lang.string("worldbinder.chat.reexport_failed"));
                WorldBinder.LOGGER.warn("Failed to export archive again", throwable);
                setArchiveActionsActive(true);
            }
        }));
    }

    private void continueSelectedRecovery() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_recovery_selected"));
            return;
        }
        capture.continueRecovery(selected);
        rebuildWidgets();
    }

    private void saveSelectedAsArchive() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_archive_selected"));
            return;
        }
        setArchiveActionsActive(false);
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.storage_title"), net.worldbinder.util.Lang.stored("worldbinder.operation.saving_archive_copy"));
        CompletableFuture.supplyAsync(() -> {
            try {
                return library.saveAsArchive(selected);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }).whenComplete((saved, throwable) -> runOnClient(() -> {
            if (throwable == null) {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.archive_copy_saved"));
                Chat.info(Lang.string("worldbinder.chat.archive_copy_saved", saved.getFileName()));
                selectedArchiveIndex = 0;
                rebuildWidgets();
            } else {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.archive_copy_failed"));
                Chat.error(Lang.string("worldbinder.chat.archive_copy_failed"));
                WorldBinder.LOGGER.warn("Failed to save archive copy", throwable);
                setArchiveActionsActive(true);
            }
        }));
    }

    private void validateSelectedArchive() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_archive_selected"));
            return;
        }
        setArchiveActionsActive(false);
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.title"), net.worldbinder.util.Lang.stored("worldbinder.operation.validating_archive"));
        CompletableFuture.supplyAsync(() -> {
            try {
                return library.validateArchive(selected);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }).whenComplete((report, throwable) -> runOnClient(() -> {
            if (throwable == null) {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.validation_complete"));
                Chat.info(Lang.string("worldbinder.chat.validation_complete", net.worldbinder.validation.ExportValidator.shortLine(report)));
                rebuildWidgets();
                net.worldbinder.compat.ClientCompat.setScreen(minecraft,new WorldBinderReportScreen(this,report));
            } else {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.validation_failed"));
                Chat.error(Lang.string("worldbinder.chat.validation_failed"));
                WorldBinder.LOGGER.warn("Failed to validate archive", throwable);
                setArchiveActionsActive(true);
            }
        }));
    }

    private void deleteSelectedArchive() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_archive_selected"));
            return;
        }
        try {
            long now = System.currentTimeMillis();
            if (!selected.equals(pendingDeletePath) || now - pendingDeleteMillis >= 5000L) {
                pendingDeletePath = selected;
                pendingDeleteMillis = now;
                Chat.warn(Lang.string("worldbinder.chat.delete_confirm", selected.getFileName()));
                updateArchiveButtonState();
                return;
            }
            setArchiveActionsActive(false);
            OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.storage_title"), net.worldbinder.util.Lang.stored("worldbinder.operation.deleting_archive"));
            CompletableFuture.runAsync(() -> {
                try {
                    library.deleteArchive(selected);
                } catch (Exception exception) {
                    throw new RuntimeException(exception);
                }
            }).whenComplete((ignored, throwable) -> runOnClient(() -> {
                pendingDeletePath = null;
                pendingDeleteMillis = 0L;
                if (throwable == null) {
                    OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.archive_deleted"));
                    Chat.info(Lang.string("worldbinder.chat.archive_deleted", selected.getFileName()));
                    selectedArchiveIndex = 0;
                    archiveListOffset = 0;
                    rebuildWidgets();
                } else {
                    OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.archive_delete_failed"));
                    Chat.error(Lang.string("worldbinder.chat.delete_failed"));
                    WorldBinder.LOGGER.warn("Failed to delete archive", throwable);
                    setArchiveActionsActive(true);
                }
            }));
        } catch (Exception exception) {
            Chat.error(Lang.string("worldbinder.chat.delete_schedule_failed"));
            WorldBinder.LOGGER.warn("Failed to schedule archive delete", exception);
        }
    }

    private void exportSelectedPreview() {
        Path selected = selectedArchive();
        if (selected == null) {
            Chat.warn(Lang.string("worldbinder.chat.no_archive_preview"));
            return;
        }
        setArchiveActionsActive(false);
        OperationStatus.begin(net.worldbinder.util.Lang.stored("worldbinder.status.title"), net.worldbinder.util.Lang.stored("worldbinder.operation.generating_preview"));
        CompletableFuture.supplyAsync(() -> {
            try {
                return library.exportPreviewThumbnail(selected);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }).whenComplete((preview, throwable) -> runOnClient(() -> {
            if (throwable == null) {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.preview_exported"));
                Chat.info(Lang.string("worldbinder.chat.preview_exported", preview.toAbsolutePath()));
                net.worldbinder.util.PathOpener.open(preview.getParent());
                rebuildWidgets();
            } else {
                OperationStatus.finish(net.worldbinder.util.Lang.stored("worldbinder.status.preview_failed"));
                Chat.error(Lang.string("worldbinder.chat.preview_failed"));
                WorldBinder.LOGGER.warn("Failed to export archive preview", throwable);
                setArchiveActionsActive(true);
            }
        }));
    }

    private void setArchiveActionsActive(boolean active) {
        if (placeSelectedButton != null) placeSelectedButton.active = active;
        if (openSelectedButton != null) openSelectedButton.active = active;
        if (continueRecoveryButton != null) continueRecoveryButton.active = active;
        if (finalizeRecoveryButton != null) finalizeRecoveryButton.active = active;
        if (saveAsArchiveButton != null) saveAsArchiveButton.active = active;
        if (revisionsButton != null) revisionsButton.active = active;
        if (exportPreviewButton != null) exportPreviewButton.active = active;
        if (validateSelectedButton != null) validateSelectedButton.active = active;
        if (deleteSelectedButton != null) deleteSelectedButton.active = active;
        if (active) {
            updateArchiveButtonState();
        }
    }

    private void runOnClient(Runnable runnable) {
        minecraft.execute(runnable);
    }

    private void applyCaptureInputs() {
        String value = archiveName == null ? pendingArchiveName : archiveName.getValue();
        if (value != null && !value.isBlank()) {
            pendingArchiveName = value.replaceAll("[^a-zA-Z0-9_.-]", "_");
            WorldBinder.config().defaultArchiveName = pendingArchiveName;
        }
        WorldBinder.config().save();
    }

    @Override
    protected String currentArchiveName() {
        String value = archiveName == null ? pendingArchiveName : archiveName.getValue();
        if (value != null && !value.isBlank()) {
            return value;
        }
        return WorldBinder.config().defaultArchiveName;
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
        if (section == Section.SETTINGS) {
            int panelWidth = panelWidth();
            int left = WbLayout.left(width, panelWidth);
            int top = WbLayout.top(height, panelHeight()) - contentScroll;
            int x = (int) virtualEvent.x();
            int y = (int) virtualEvent.y();
            int cardIndex = settingsCardIndex(x, y, contentX(left), top, contentWidth(panelWidth));
            if (cardIndex >= 0) {
                net.worldbinder.compat.ClientCompat.setScreen(minecraft, settingsScreenForCard(cardIndex));
                return true;
            }
        }
        if (section == Section.ARCHIVES || section == Section.RECOVERY) {
            int panelWidth = panelWidth();
            int panelHeight = panelHeight();
            int left = WbLayout.left(width, panelWidth);
            int top = WbLayout.top(height, panelHeight);
            int contentX = contentX(left);
            int x = (int) virtualEvent.x();
            int y = (int) virtualEvent.y();
            List<Path> scenes = archiveRows();
            int count = Math.min(visibleArchiveRows(), scenes.size() - archiveListOffset);
            for (int i = 0; i < count; i++) {
                int rowY = top + 146 + i * 20;
                if (x >= contentX + 18 && x <= contentX + contentWidth(panelWidth) - 18 && y >= rowY - 4 && y <= rowY + 13) {
                    Path selectedPath = scenes.get(archiveListOffset + i);
                    selectedArchiveIndex = Math.max(0, library.scenes().indexOf(selectedPath));
                    pendingDeletePath = null;
                    pendingDeleteMillis = 0L;
                    updateArchiveButtonState();
                    return true;
                }
            }
        }
        return super.mouseClicked(virtualEvent, doubleClick);
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return super.mouseReleased(WbLayout.virtualMouseEvent(event, width, height));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == net.worldbinder.compat.ClientCompat.key("KEY_TAB") && event.hasControlDown()) {
            Section[] sections = Section.values();
            int direction = event.hasShiftDown() ? -1 : 1;
            section = sections[Math.floorMod(section.ordinal() + direction, sections.length)];
            sectionChangedMillis = System.currentTimeMillis();
            legalNoticeFirst = false;
            contentScroll = 0;
            scrollTarget = -1;
            presetDropdownOpen = false;
            rebuildWidgets();
            return true;
        }
        if (event.key() == net.worldbinder.compat.ClientCompat.key("KEY_TAB") || event.key() == net.worldbinder.compat.ClientCompat.key("KEY_UP") || event.key() == net.worldbinder.compat.ClientCompat.key("KEY_DOWN")) {
            WbTooltips.noteKeyboardNavigation();
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double offsetX, double offsetY) {
        WbLayout.UiScale uiScale = WbLayout.uiScale(width, height);
        return super.mouseDragged(WbLayout.virtualMouseEvent(event, width, height), uiScale.toVirtualDelta(offsetX), uiScale.toVirtualDelta(offsetY));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        WbLayout.UiScale uiScale = WbLayout.uiScale(width, height);
        double virtualMouseX = uiScale.toVirtualX(mouseX);
        double virtualMouseY = uiScale.toVirtualY(mouseY);
        int realWidth = width;
        int realHeight = height;
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
        if (section == Section.ARCHIVES || section == Section.RECOVERY) {
            List<Path> scenes = archiveRows();
            int maxOffset = Math.max(0, scenes.size() - visibleArchiveRows());
            if (maxOffset > 0) {
                archiveListOffset = Math.max(0, Math.min(maxOffset, archiveListOffset + (verticalAmount < 0 ? 1 : -1)));
                updateArchiveButtonState();
                return true;
            }
        }
        int maxScroll = maxContentScroll();
        if (maxScroll > 0) {
            int base = scrollTarget >= 0 ? scrollTarget : contentScroll;
            int next = Math.max(0, Math.min(maxScroll, base + (verticalAmount < 0 ? 32 : -32)));
            if (next != base) {
                scrollTo(next);
                return true;
            }
        }
        return super.mouseScrolled(virtualMouseX, virtualMouseY, horizontalAmount, verticalAmount);
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }

    /** Starts a smooth scroll; reduced motion jumps directly. */
    private void scrollTo(int target) {
        scrollTarget = target;
        if (net.worldbinder.ui.component.WbMotion.reduced()) {
            contentScroll = target;
            scrollTarget = -1;
            rebuildWidgets();
        }
    }

    /** Advances the smooth content scroll; called with real (unscaled) screen dimensions. */
    private void stepSmoothScroll() {
        if (scrollTarget < 0) {
            return;
        }
        long now = System.nanoTime();
        float seconds = lastScrollNanos == 0L ? 0.016F : Math.min(0.05F, (now - lastScrollNanos) / 1_000_000_000.0F);
        lastScrollNanos = now;
        float blend = 1.0F - (float) Math.exp(-16.0F * net.worldbinder.ui.component.WbMotion.speedFactor() * seconds);
        int diff = scrollTarget - contentScroll;
        int step = Math.round(diff * blend);
        if (step == 0) step = Integer.signum(diff);
        contentScroll += step;
        if (contentScroll == scrollTarget) {
            scrollTarget = -1;
            lastScrollNanos = 0L;
        }
        rebuildWidgets();
    }

    /** Scrolls so that the open preset dropdown in the Capture section is completely visible. */
    private void revealPresetDropdown() {
        int realWidth = width;
        int realHeight = height;
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
            int panelTop = WbLayout.top(height, panelHeight());
            boolean narrow = contentWidth(panelWidth()) < 620;
            int presetY = panelTop + captureCardOffset() + (narrow ? 244 : 228);
            int dropdownBottom = presetY + 86 + 29 + 4 * 20 + 10;
            int needed = dropdownBottom - contentViewportBottom();
            int max = maxContentScroll();
            int target = Math.max(0, Math.min(max, Math.max(scrollTarget >= 0 ? scrollTarget : contentScroll, needed)));
            if (target != contentScroll) {
                scrollTo(target);
            }
        } finally {
            width = realWidth;
            height = realHeight;
        }
    }

    private int maxContentScroll() {
        int panelTop = WbLayout.top(height, panelHeight());
        int width = contentWidth(panelWidth());
        int pageBottom = switch (section) {
            case CAPTURE -> capturePageContentBottom(panelTop, width);
            case SETTINGS -> settingsPageContentBottom(panelTop, width);
            case ABOUT -> panelTop + 422;
            default -> contentViewportBottom();
        };
        return Math.max(0, pageBottom - contentViewportBottom());
    }

    private int capturePageContentBottom(int top, int width) {
        boolean narrow = width < 620;
        int cardY = top + captureCardOffset();
        int presetY = cardY + (narrow ? 244 : 228);
        int presetHeight = width < 560 ? 222 : 164;
        int pageBottom = presetY + presetHeight + 12;
        int presetButtonY = presetY + 86;
        if (presetDropdownOpen) {
            pageBottom = Math.max(pageBottom, presetButtonY + 29 + 3 * 20 + 20);
        }

        int actionRowY = presetButtonY + (presetDropdownOpen ? 120 : 38);
        int actionBottom = actionRowY + (width < 560 ? 56 : 0) + 22;
        return Math.max(pageBottom, actionBottom);
    }

    private int settingsPageContentBottom(int top, int width) {
        int columns = width < 560 ? 1 : 2;
        int cardHeight = WbLayout.compact(panelWidth(), panelHeight()) ? 56 : 68;
        int rows = (8 + columns - 1) / columns;
        int startY = top + 66;
        int cardsBottom = startY + Math.max(0, rows - 1) * (cardHeight + 12) + cardHeight;
        int infoY = startY + rows * (cardHeight + 12) + 8;
        return infoY < contentViewportBottom() - 44
                ? Math.max(cardsBottom, infoY + font.lineHeight)
                : cardsBottom;
    }

    private <T extends net.minecraft.client.gui.components.AbstractWidget> T clipContentWidget(T widget) {
        int left = WbLayout.left(width, panelWidth());
        int contentLeft = contentX(left);
        int contentRight = contentLeft + contentWidth(panelWidth());
        boolean contentWidget = widget.getX() >= contentLeft - 2 && widget.getX() <= contentRight + 2;
        if (contentWidget) {
            boolean visible = widget.getY() >= contentViewportTop() && widget.getY() + widget.getHeight() <= contentViewportBottom();
            net.worldbinder.compat.UiCompat.setVisible(widget, visible);
            widget.active = widget.active && visible;
        }
        return widget;
    }

    @Override protected void extractFrame(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        stepSmoothScroll();
        int realWidth = width;
        int realHeight = height;
        boolean transition = net.worldbinder.ui.component.WbTransition.begin(context, this, realWidth, realHeight);
        WbLayout.UiScale uiScale = WbLayout.uiScale(realWidth, realHeight);
        int virtualMouseX = uiScale.toVirtualX(mouseX);
        int virtualMouseY = uiScale.toVirtualY(mouseY);
        customTooltip = null;
        context.fill(0, 0, realWidth, realHeight, WbTheme.BACKDROP);
        context.pose().pushMatrix();
        context.pose().translate(uiScale.offsetX(), uiScale.offsetY());
        context.pose().scale(uiScale.scale(), uiScale.scale());
        width = uiScale.virtualWidth();
        height = uiScale.virtualHeight();
        try {
        WbChrome.drawBackdrop(context, width, height);
        int panelWidth = panelWidth();
        int panelHeight = panelHeight();
        int left = WbLayout.left(width, panelWidth);
        int top = WbLayout.top(height, panelHeight);

        drawShell(context, left, top, panelWidth, panelHeight);
        drawSidebar(context, left, top);
        drawSectionHeader(context, contentX(left), top + 26, contentWidth(panelWidth));
        context.enableScissor(contentX(left), contentViewportTop(), contentX(left) + contentWidth(panelWidth), contentViewportBottom());
        drawSectionContent(context, left, top - contentScroll, panelWidth, virtualMouseX, virtualMouseY);
        context.disableScissor();
        int maxScroll = maxContentScroll();
        if (maxScroll > 0) {
            WbChrome.drawScrollBar(context, contentX(left) + contentWidth(panelWidth) - 5,
                    contentViewportTop(), contentViewportBottom() - contentViewportTop(),
                    contentScroll, maxScroll, contentViewportBottom() - contentViewportTop());
        }
        super.extractFrame(context, virtualMouseX, virtualMouseY, delta);
        net.worldbinder.ui.component.WbTransition.contentFade(context, contentX(left) - 8, contentViewportTop() - 40,
                contentWidth(panelWidth) + 16, contentViewportBottom() - contentViewportTop() + 40, sectionChangedMillis);
        } finally {
            width = realWidth;
            height = realHeight;
            context.pose().popMatrix();
        }
        if (customTooltip != null) {
            WbTooltips.draw(context, font, customTooltip, mouseX, mouseY, realWidth, realHeight);
        } else {
            WbTooltips.showHovered(this, context, font, virtualMouseX, virtualMouseY, mouseX, mouseY);
        }
        net.worldbinder.ui.component.WbTransition.end(context, transition);
        net.worldbinder.ui.component.WbTransition.veil(context, this, realWidth, realHeight);
    }

    private List<Path> archiveRows() {
        return archiveRows(section == Section.RECOVERY);
    }

    @Override
    protected List<Path> archiveRows(boolean recoveryOnly) {
        if (!recoveryOnly) {
            return library.scenes();
        }
        List<Path> result = new ArrayList<>();
        for (Path path : library.scenes()) {
            if (library.isRecovery(path)) {
                result.add(path);
            }
        }
        return result;
    }
    @Override
    protected int visibleArchiveRows() {
        int bottom = WbLayout.contentBottom(WbLayout.top(height, panelHeight()), panelHeight());
        int top = WbLayout.top(height, panelHeight());
        int listTop = top + 146;
        int listBottom = archiveListBottom(bottom, contentWidth(panelWidth()));
        return Math.max(1, (listBottom - listTop) / 20);
    }

    @Override
    protected void clampArchiveWindow(int size) {
        if (size <= 0) {
            archiveListOffset = 0;
            selectedArchiveIndex = 0;
            return;
        }
        int rows = visibleArchiveRows();
        int maxOffset = Math.max(0, size - rows);
        archiveListOffset = Math.max(0, Math.min(archiveListOffset, maxOffset));
    }
    private int settingsCardIndex(int mouseX, int mouseY, int x, int top, int width) {
        if (!isPointInsideContentViewport(mouseX, mouseY)) {
            return -1;
        }
        int cols = width < 560 ? 1 : 2;
        int gap = 14;
        int cardW = cols == 1 ? width : (width - gap) / 2;
        int cardH = WbLayout.compact(panelWidth(), panelHeight()) ? 56 : 68;
        int startY = top + 66;
        for (int i = 0; i < 8; i++) {
            int col = i % cols;
            int row = i / cols;
            int cx = x + col * (cardW + gap);
            int cy = startY + row * (cardH + 12);
            if (WbChrome.contains(cx, cy, cardW, cardH, mouseX, mouseY)) {
                return i;
            }
        }
        return -1;
    }

    private Screen settingsScreenForCard(int index) {
        return switch (index) {
            case 2, 7 -> WorldBinderConfigScreen.performance(this);
            case 3 -> WorldBinderConfigScreen.hud(this);
            case 5 -> WorldBinderConfigScreen.safetyExport(this);
            case 4, 6 -> WorldBinderConfigScreen.safety(this);
            default -> WorldBinderConfigScreen.general(this);
        };
    }

}
