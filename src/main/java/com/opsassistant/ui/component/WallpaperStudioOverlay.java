package com.opsassistant.ui.component;

import com.opsassistant.app.AppContext;
import com.opsassistant.domain.wallpaper.WallpaperConfig;
import com.opsassistant.domain.wallpaper.WallpaperItem;
import com.opsassistant.infrastructure.wallpaper.WallpaperEngineScanner;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Resizable, maximizable in-window glassmorphic Wallpaper Engine & Custom Wallpaper Studio.
 * Supports live preview behind the modal, Steam Workshop (431960) grid browsing, 1-click Antigravity sync,
 * local MP4/image import, and instant dimming/panel-opacity/blur/audio/eco-pause controls.
 */
public class WallpaperStudioOverlay extends StackPane {
    private static final double MIN_PANEL_W = 720;
    private static final double MIN_PANEL_H = 520;
    private static final double RESIZE_MARGIN = 9;

    private final AppContext ctx;
    private final Consumer<WallpaperConfig> livePreviewHandler;

    private final VBox studioPanel = new VBox(10);
    private final Label activeBadge = new Label("未启用壁纸");
    private final Button maximizeBtn = new Button("⛶ 放大");
    private final Button syncAgyBtn = new Button("✦ 同步 Antigravity 壁纸");
    private final Button importLocalBtn = new Button("导入本地视频 / 图片");
    private final Button disableBtn = new Button("关闭壁纸");

    private final Slider dimmingSlider = new Slider(5, 88, 34);
    private final Label dimmingValLabel = new Label("34%");
    private final Slider panelOpacitySlider = new Slider(15, 92, 55);
    private final Label panelOpacityValLabel = new Label("55%");
    private final Slider blurSlider = new Slider(0, 16, 0);
    private final Label blurValLabel = new Label("0px");
    private final CheckBox audioCheck = new CheckBox("启用声音");
    private final Slider volumeSlider = new Slider(0, 100, 35);
    private final CheckBox ecoPauseCheck = new CheckBox("失焦暂停 (省电)");

    private final Label workshopDirLabel = new Label("正在扫描 Steam Wallpaper Engine 壁纸库...");
    private final Tooltip workshopDirTooltip = new Tooltip();
    private final TextField searchField = new TextField();
    private final CheckBox hideMatureCheck = new CheckBox("隐藏成人分级");
    private final ToggleGroup categoryGroup = new ToggleGroup();
    private final FlowPane gridPane = new FlowPane(12, 12);
    private final Label statusLabel = new Label("点击下方任意壁纸卡片即可实时应用，拖动滑块可即时预览效果（快捷键 Alt + Shift + T）。");

    private final Map<Path, Image> thumbCache = new ConcurrentHashMap<>();
    private List<WallpaperItem> allItems = List.of();
    private Path detectedWorkshopDir;
    private boolean updatingControls = false;
    private String selectedCategory = "ALL";
    private boolean hasScannedOnce = false;

    // Resizable / Maximize state
    private boolean maximized = false;
    private double savedNormalWidth = 1040;
    private double savedNormalHeight = 690;
    private int resizeMask = 0; // bit 1=L, 2=R, 4=T, 8=B
    private double dragStartSceneX;
    private double dragStartSceneY;
    private double dragStartW;
    private double dragStartH;

    public WallpaperStudioOverlay(AppContext ctx, Consumer<WallpaperConfig> livePreviewHandler) {
        this.ctx = ctx;
        this.livePreviewHandler = livePreviewHandler;

        getStyleClass().add("studio-backdrop");
        setAlignment(Pos.CENTER);
        setPadding(new Insets(16));
        setVisible(false);
        setManaged(false);

        setOnMouseClicked(e -> {
            if (e.getTarget() == this) {
                closeOverlay();
            }
        });

        studioPanel.getStyleClass().add("studio-panel");
        studioPanel.setMinSize(MIN_PANEL_W, MIN_PANEL_H);
        applyPanelDimensions(savedNormalWidth, savedNormalHeight);
        studioPanel.setOnMouseClicked(MouseEvent::consume);

        studioPanel.getChildren().addAll(
                buildHeader(),
                buildActionsBar(),
                buildControlsBar(),
                buildFilterBar(),
                buildWallpaperGrid(),
                buildFooter()
        );

        installEdgeResizeHandlers();
        widthProperty().addListener((obs, o, n) -> clampOrSyncPanelSize());
        heightProperty().addListener((obs, o, n) -> clampOrSyncPanelSize());

        getChildren().add(studioPanel);
        syncControlsFromConfig(ctx.getWallpaperService().getConfig());
    }

    private HBox buildHeader() {
        HBox bar = new HBox(10);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("subpanel-header");
        bar.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                toggleMaximize();
            }
        });

        Label title = new Label("✦ 壁纸工坊 · Wallpaper Engine");
        title.getStyleClass().add("page-title");
        title.setMinWidth(Region.USE_PREF_SIZE);

        activeBadge.getStyleClass().addAll("badge", "badge-disconnected");
        activeBadge.setMaxWidth(260);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        maximizeBtn.getStyleClass().add("secondary-button");
        maximizeBtn.setMinWidth(Region.USE_PREF_SIZE);
        maximizeBtn.setTooltip(new Tooltip("放大或还原壁纸工坊窗口（也可拖动边框/右下角自由缩放）"));
        maximizeBtn.setOnAction(e -> toggleMaximize());

        Button closeBtn = new Button("✕ 关闭");
        closeBtn.getStyleClass().add("close-subpanel-button");
        closeBtn.setMinWidth(Region.USE_PREF_SIZE);
        closeBtn.setOnAction(e -> closeOverlay());

        bar.getChildren().addAll(title, activeBadge, spacer, maximizeBtn, closeBtn);
        return bar;
    }

    private FlowPane buildActionsBar() {
        FlowPane bar = new FlowPane(8, 6);
        bar.setAlignment(Pos.CENTER_LEFT);

        syncAgyBtn.getStyleClass().add("primary-button");
        syncAgyBtn.setMinWidth(Region.USE_PREF_SIZE);
        syncAgyBtn.setVisible(false);
        syncAgyBtn.setManaged(false);
        syncAgyBtn.setOnAction(e -> handleSyncFromAntigravity());

        importLocalBtn.getStyleClass().add("secondary-button");
        importLocalBtn.setMinWidth(Region.USE_PREF_SIZE);
        importLocalBtn.setOnAction(e -> handleImportLocal());

        disableBtn.getStyleClass().add("secondary-button");
        disableBtn.setMinWidth(Region.USE_PREF_SIZE);
        disableBtn.setOnAction(e -> {
            ctx.getWallpaperService().disableWallpaper();
            syncControlsFromConfig(ctx.getWallpaperService().getConfig());
            renderFilteredCards();
            statusLabel.setText("已关闭动态壁纸，恢复默认渐变外观。");
        });

        Button chooseDirBtn = new Button("指定 Workshop 目录");
        chooseDirBtn.getStyleClass().add("secondary-button");
        chooseDirBtn.setMinWidth(Region.USE_PREF_SIZE);
        chooseDirBtn.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("选择 Steam Wallpaper Engine Workshop (431960) 目录");
            if (detectedWorkshopDir != null && detectedWorkshopDir.toFile().isDirectory()) {
                chooser.setInitialDirectory(detectedWorkshopDir.toFile());
            }
            File picked = chooser.showDialog(getWindow());
            if (picked != null && picked.isDirectory()) {
                WallpaperConfig cfg = ctx.getWallpaperService().getConfig();
                cfg.setCustomWorkshopDir(picked.getAbsolutePath());
                ctx.getWallpaperService().updateConfig(cfg);
                loadWorkshopAsync(true);
            }
        });

        Button refreshBtn = new Button("↻ 刷新壁纸库");
        refreshBtn.getStyleClass().add("secondary-button");
        refreshBtn.setMinWidth(Region.USE_PREF_SIZE);
        refreshBtn.setOnAction(e -> loadWorkshopAsync(true));

        bar.getChildren().addAll(syncAgyBtn, importLocalBtn, disableBtn, chooseDirBtn, refreshBtn);
        return bar;
    }

    private FlowPane buildControlsBar() {
        FlowPane bar = new FlowPane(16, 8);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("studio-controls-bar");

        // Dimming
        configureSlider(dimmingSlider, 118, 2);
        dimmingValLabel.setMinWidth(34);
        dimmingValLabel.getStyleClass().add("muted-text");
        dimmingSlider.valueProperty().addListener((obs, o, n) -> {
            dimmingValLabel.setText((int) Math.round(n.doubleValue()) + "%");
            if (!updatingControls) emitLivePreviewOnly();
        });
        dimmingSlider.valueChangingProperty().addListener((obs, was, changing) -> {
            if (!changing && !updatingControls) persistCurrentControls();
        });
        dimmingSlider.setOnMouseReleased(e -> { if (!updatingControls) persistCurrentControls(); });
        Label dimLbl = new Label("遮罩暗度");
        dimLbl.setMinWidth(Region.USE_PREF_SIZE);
        HBox dimBox = new HBox(6, dimLbl, dimmingSlider, dimmingValLabel);
        dimBox.setAlignment(Pos.CENTER_LEFT);

        // Panel Glass Opacity (crucial for Light Mode & Dark Mode clarity!)
        configureSlider(panelOpacitySlider, 118, 2);
        panelOpacitySlider.setTooltip(new Tooltip("调节顶部栏、侧边栏、卡片与列表的不透明度；调低可更清晰透出背景壁纸"));
        panelOpacityValLabel.setMinWidth(34);
        panelOpacityValLabel.getStyleClass().add("muted-text");
        panelOpacitySlider.valueProperty().addListener((obs, o, n) -> {
            panelOpacityValLabel.setText((int) Math.round(n.doubleValue()) + "%");
            if (!updatingControls) emitLivePreviewOnly();
        });
        panelOpacitySlider.valueChangingProperty().addListener((obs, was, changing) -> {
            if (!changing && !updatingControls) persistCurrentControls();
        });
        panelOpacitySlider.setOnMouseReleased(e -> { if (!updatingControls) persistCurrentControls(); });
        Label opLbl = new Label("面板浓度");
        opLbl.setMinWidth(Region.USE_PREF_SIZE);
        HBox opBox = new HBox(6, opLbl, panelOpacitySlider, panelOpacityValLabel);
        opBox.setAlignment(Pos.CENTER_LEFT);

        // Blur
        configureSlider(blurSlider, 96, 1);
        blurValLabel.setMinWidth(32);
        blurValLabel.getStyleClass().add("muted-text");
        blurSlider.valueProperty().addListener((obs, o, n) -> {
            blurValLabel.setText((int) Math.round(n.doubleValue()) + "px");
            if (!updatingControls) emitLivePreviewOnly();
        });
        blurSlider.valueChangingProperty().addListener((obs, was, changing) -> {
            if (!changing && !updatingControls) persistCurrentControls();
        });
        blurSlider.setOnMouseReleased(e -> { if (!updatingControls) persistCurrentControls(); });
        Label blurLbl = new Label("背景模糊");
        blurLbl.setMinWidth(Region.USE_PREF_SIZE);
        HBox blurBox = new HBox(6, blurLbl, blurSlider, blurValLabel);
        blurBox.setAlignment(Pos.CENTER_LEFT);

        // Audio & Volume
        audioCheck.setMinWidth(Region.USE_PREF_SIZE);
        configureSlider(volumeSlider, 80, 5);
        audioCheck.setOnAction(e -> {
            volumeSlider.setDisable(!audioCheck.isSelected());
            if (!updatingControls) persistCurrentControls();
        });
        volumeSlider.valueProperty().addListener((obs, o, n) -> {
            if (!updatingControls) emitLivePreviewOnly();
        });
        volumeSlider.setOnMouseReleased(e -> { if (!updatingControls) persistCurrentControls(); });
        HBox audioBox = new HBox(6, audioCheck, volumeSlider);
        audioBox.setAlignment(Pos.CENTER_LEFT);

        // Eco pause
        ecoPauseCheck.setMinWidth(Region.USE_PREF_SIZE);
        ecoPauseCheck.setOnAction(e -> {
            if (!updatingControls) persistCurrentControls();
        });

        bar.getChildren().addAll(dimBox, opBox, blurBox, audioBox, ecoPauseCheck);
        return bar;
    }

    private static void configureSlider(Slider slider, double width, double blockIncrement) {
        slider.setMinWidth(width);
        slider.setPrefWidth(width);
        slider.setMaxWidth(width);
        slider.setBlockIncrement(blockIncrement);
    }

    private VBox buildFilterBar() {
        VBox box = new VBox(6);

        workshopDirLabel.getStyleClass().add("muted-text");
        workshopDirLabel.setTooltip(workshopDirTooltip);
        workshopDirLabel.setMaxWidth(Double.MAX_VALUE);

        HBox filterRow = new HBox(8);
        filterRow.setAlignment(Pos.CENTER_LEFT);

        searchField.setPromptText("搜索 Wallpaper Engine 壁纸标题或标签...");
        searchField.setPrefWidth(260);
        searchField.setMinWidth(180);
        searchField.textProperty().addListener((obs, o, n) -> renderFilteredCards());

        ToggleButton allBtn = createFilterPill("全部", "ALL", true);
        ToggleButton videoBtn = createFilterPill("视频", "VIDEO", false);
        ToggleButton sceneBtn = createFilterPill("场景", "SCENE", false);
        ToggleButton webBtn = createFilterPill("网页预览", "WEB", false);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        hideMatureCheck.setMinWidth(Region.USE_PREF_SIZE);
        hideMatureCheck.setSelected(true);
        hideMatureCheck.setOnAction(e -> {
            if (!updatingControls) {
                WallpaperConfig cfg = ctx.getWallpaperService().getConfig();
                cfg.setHideMature(hideMatureCheck.isSelected());
                ctx.getWallpaperService().updateConfig(cfg);
            }
            renderFilteredCards();
        });

        filterRow.getChildren().addAll(searchField, allBtn, videoBtn, sceneBtn, webBtn, spacer, hideMatureCheck);
        box.getChildren().addAll(workshopDirLabel, filterRow);
        return box;
    }

    private ToggleButton createFilterPill(String label, String key, boolean selected) {
        ToggleButton btn = new ToggleButton(label);
        btn.setMinWidth(Region.USE_PREF_SIZE);
        btn.setToggleGroup(categoryGroup);
        btn.setSelected(selected);
        btn.setOnAction(e -> {
            if (!btn.isSelected()) {
                btn.setSelected(true);
            }
            this.selectedCategory = key;
            renderFilteredCards();
        });
        return btn;
    }

    private ScrollPane buildWallpaperGrid() {
        gridPane.setPadding(new Insets(4, 2, 8, 2));
        gridPane.setAlignment(Pos.TOP_LEFT);

        ScrollPane scroll = new ScrollPane(gridPane);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return scroll;
    }

    private HBox buildFooter() {
        HBox footer = new HBox(8);
        footer.setAlignment(Pos.CENTER_LEFT);

        statusLabel.getStyleClass().add("muted-text");
        HBox.setHgrow(statusLabel, Priority.ALWAYS);

        Label resizeGrip = new Label("◢");
        resizeGrip.getStyleClass().add("studio-resize-grip");
        resizeGrip.setTooltip(new Tooltip("按住并拖动以自由缩放壁纸工坊窗口大小"));
        resizeGrip.setOnMousePressed(e -> {
            maximized = false;
            maximizeBtn.setText("⛶ 放大");
            resizeMask = 2 | 8; // Right + Bottom
            dragStartSceneX = e.getSceneX();
            dragStartSceneY = e.getSceneY();
            dragStartW = studioPanel.getWidth();
            dragStartH = studioPanel.getHeight();
            e.consume();
        });
        resizeGrip.setOnMouseDragged(e -> {
            handleResizeDrag(e);
            e.consume();
        });
        resizeGrip.setOnMouseReleased(e -> {
            resizeMask = 0;
            e.consume();
        });

        footer.getChildren().addAll(statusLabel, resizeGrip);
        return footer;
    }

    private void installEdgeResizeHandlers() {
        studioPanel.addEventFilter(MouseEvent.MOUSE_MOVED, e -> {
            if (maximized) {
                studioPanel.setCursor(Cursor.DEFAULT);
                return;
            }
            int mask = computeEdgeMask(e.getX(), e.getY());
            studioPanel.setCursor(cursorForMask(mask));
        });

        studioPanel.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (maximized) return;
            int mask = computeEdgeMask(e.getX(), e.getY());
            if (mask != 0) {
                resizeMask = mask;
                dragStartSceneX = e.getSceneX();
                dragStartSceneY = e.getSceneY();
                dragStartW = studioPanel.getWidth();
                dragStartH = studioPanel.getHeight();
                e.consume();
            }
        });

        studioPanel.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (resizeMask != 0) {
                handleResizeDrag(e);
                e.consume();
            }
        });

        studioPanel.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            if (resizeMask != 0) {
                resizeMask = 0;
                studioPanel.setCursor(Cursor.DEFAULT);
                e.consume();
            }
        });
    }

    private int computeEdgeMask(double x, double y) {
        double w = studioPanel.getWidth();
        double h = studioPanel.getHeight();
        int mask = 0;
        if (x <= RESIZE_MARGIN) mask |= 1;
        else if (x >= w - RESIZE_MARGIN) mask |= 2;
        if (y <= RESIZE_MARGIN) mask |= 4;
        else if (y >= h - RESIZE_MARGIN) mask |= 8;
        return mask;
    }

    private Cursor cursorForMask(int mask) {
        return switch (mask) {
            case 1 | 4 -> Cursor.NW_RESIZE;
            case 2 | 4 -> Cursor.NE_RESIZE;
            case 1 | 8 -> Cursor.SW_RESIZE;
            case 2 | 8 -> Cursor.SE_RESIZE;
            case 1 -> Cursor.W_RESIZE;
            case 2 -> Cursor.E_RESIZE;
            case 4 -> Cursor.N_RESIZE;
            case 8 -> Cursor.S_RESIZE;
            default -> Cursor.DEFAULT;
        };
    }

    private void handleResizeDrag(MouseEvent e) {
        double dx = e.getSceneX() - dragStartSceneX;
        double dy = e.getSceneY() - dragStartSceneY;
        double targetW = dragStartW;
        double targetH = dragStartH;

        // Centered in StackPane -> 2x delta keeps the grabbed edge tracking directly under the mouse
        if ((resizeMask & 2) != 0) targetW = dragStartW + dx * 2.0;
        if ((resizeMask & 1) != 0) targetW = dragStartW - dx * 2.0;
        if ((resizeMask & 8) != 0) targetH = dragStartH + dy * 2.0;
        if ((resizeMask & 4) != 0) targetH = dragStartH - dy * 2.0;

        double maxW = Math.max(MIN_PANEL_W, getWidth() - 32);
        double maxH = Math.max(MIN_PANEL_H, getHeight() - 32);
        savedNormalWidth = clamp(targetW, MIN_PANEL_W, maxW);
        savedNormalHeight = clamp(targetH, MIN_PANEL_H, maxH);
        applyPanelDimensions(savedNormalWidth, savedNormalHeight);
    }

    private void toggleMaximize() {
        maximized = !maximized;
        maximizeBtn.setText(maximized ? "❐ 还原" : "⛶ 放大");
        clampOrSyncPanelSize();
    }

    private void clampOrSyncPanelSize() {
        double availW = getWidth() > 100 ? getWidth() - 32 : savedNormalWidth;
        double availH = getHeight() > 100 ? getHeight() - 32 : savedNormalHeight;
        if (maximized) {
            applyPanelDimensions(Math.max(MIN_PANEL_W, availW), Math.max(MIN_PANEL_H, availH));
        } else {
            double w = clamp(savedNormalWidth, Math.min(MIN_PANEL_W, availW), Math.max(MIN_PANEL_W, availW));
            double h = clamp(savedNormalHeight, Math.min(MIN_PANEL_H, availH), Math.max(MIN_PANEL_H, availH));
            applyPanelDimensions(w, h);
        }
    }

    private void applyPanelDimensions(double w, double h) {
        studioPanel.setPrefSize(w, h);
        studioPanel.setMaxSize(w, h);
    }

    private static double clamp(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    public void openOverlay() {
        syncControlsFromConfig(ctx.getWallpaperService().getConfig());
        refreshAntigravitySyncButton();
        setVisible(true);
        setManaged(true);
        toFront();
        Platform.runLater(this::clampOrSyncPanelSize);

        setOpacity(0.0);
        studioPanel.setTranslateY(14);
        FadeTransition ft = new FadeTransition(Duration.millis(170), this);
        ft.setFromValue(0.0);
        ft.setToValue(1.0);
        TranslateTransition tt = new TranslateTransition(Duration.millis(180), studioPanel);
        tt.setFromY(14);
        tt.setToY(0);
        new ParallelTransition(ft, tt).play();

        if (!hasScannedOnce) {
            loadWorkshopAsync(false);
        } else {
            renderFilteredCards();
        }
    }

    public void closeOverlay() {
        if (!isVisible()) return;
        FadeTransition ft = new FadeTransition(Duration.millis(130), this);
        ft.setFromValue(getOpacity());
        ft.setToValue(0.0);
        ft.setOnFinished(e -> {
            setVisible(false);
            setManaged(false);
            setOpacity(1.0);
        });
        ft.play();
    }

    public boolean isOverlayOpen() {
        return isVisible();
    }

    public void showExternalStatus(String message) {
        if (message != null && !message.isBlank()) {
            statusLabel.setText(message);
        }
    }

    private void refreshAntigravitySyncButton() {
        ctx.getBackgroundExecutor().submit(() -> {
            Optional<WallpaperEngineScanner.AntigravityActiveWallpaper> agy =
                    ctx.getWallpaperService().detectAntigravityWallpaper();
            Platform.runLater(() -> {
                if (agy.isPresent()) {
                    String shortTitle = agy.get().title();
                    if (shortTitle.length() > 14) {
                        shortTitle = shortTitle.substring(0, 14) + "…";
                    }
                    syncAgyBtn.setText("✦ 同步 Antigravity (" + shortTitle + ")");
                    syncAgyBtn.setTooltip(new Tooltip("一键同步当前 Antigravity 正在使用的壁纸：" + agy.get().title()));
                    syncAgyBtn.setVisible(true);
                    syncAgyBtn.setManaged(true);
                } else {
                    syncAgyBtn.setVisible(false);
                    syncAgyBtn.setManaged(false);
                }
            });
        });
    }

    private void handleSyncFromAntigravity() {
        syncAgyBtn.setDisable(true);
        statusLabel.setText("正在读取并同步 Antigravity 当前 Wallpaper Engine 壁纸...");
        ctx.getBackgroundExecutor().submit(() -> {
            Optional<WallpaperItem> synced = ctx.getWallpaperService().syncFromAntigravity();
            Platform.runLater(() -> {
                syncAgyBtn.setDisable(false);
                if (synced.isPresent()) {
                    syncControlsFromConfig(ctx.getWallpaperService().getConfig());
                    renderFilteredCards();
                    statusLabel.setText("已一键同步 Antigravity 当前壁纸：" + synced.get().title());
                } else {
                    statusLabel.setText("未在本地 Steam Workshop 目录中找到 Antigravity 当前壁纸。");
                }
            });
        });
    }

    private void handleImportLocal() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择本地壁纸（支持 MP4 视频或 PNG / JPG / GIF 图片）");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("支持的壁纸文件", "*.mp4", "*.m4v", "*.mov", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp"),
                new FileChooser.ExtensionFilter("MP4 视频壁纸", "*.mp4", "*.m4v", "*.mov"),
                new FileChooser.ExtensionFilter("静态 / 动态图片", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp")
        );
        File picked = chooser.showOpenDialog(getWindow());
        if (picked != null && picked.isFile()) {
            ctx.getWallpaperService().selectLocalFile(picked.toPath());
            syncControlsFromConfig(ctx.getWallpaperService().getConfig());
            renderFilteredCards();
            statusLabel.setText("已应用本地壁纸：" + picked.getName());
        }
    }

    private void loadWorkshopAsync(boolean forceRefresh) {
        workshopDirLabel.setText("正在扫描 Steam Wallpaper Engine 壁纸库...");
        ctx.getBackgroundExecutor().submit(() -> {
            WallpaperEngineScanner.ScanResult res = ctx.getWallpaperService().scanWorkshop(forceRefresh);
            Platform.runLater(() -> {
                hasScannedOnce = true;
                this.detectedWorkshopDir = res.workshopDir();
                this.allItems = res.items();
                if (res.workshopDir() == null) {
                    String msg = "未自动检测到 Steam Wallpaper Engine (431960) 目录，可点击上方“指定 Workshop 目录”或导入本地视频/图片。";
                    workshopDirLabel.setText(msg);
                    workshopDirTooltip.setText(msg);
                } else {
                    String msg = "Wallpaper Engine 目录：" + res.workshopDir()
                            + "  ·  共发现 " + res.items().size() + " 个壁纸";
                    workshopDirLabel.setText(msg);
                    workshopDirTooltip.setText(msg);
                }
                renderFilteredCards();
            });
        });
    }

    private void renderFilteredCards() {
        gridPane.getChildren().clear();
        WallpaperConfig cfg = ctx.getWallpaperService().getConfig();
        String activeId = (cfg.isEnabled() && WallpaperConfig.SOURCE_WORKSHOP.equals(cfg.getSourceType()))
                ? cfg.getWorkshopId() : "";
        String kw = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        boolean hideMature = hideMatureCheck.isSelected();

        List<WallpaperItem> filtered = new ArrayList<>();
        for (WallpaperItem item : allItems) {
            if (hideMature && item.isMature()) continue;
            if (!matchesCategory(item)) continue;
            if (!kw.isEmpty()) {
                boolean matchTitle = item.title().toLowerCase(Locale.ROOT).contains(kw);
                boolean matchId = item.id().toLowerCase(Locale.ROOT).contains(kw);
                boolean matchTag = item.tags().stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(kw));
                if (!matchTitle && !matchId && !matchTag) continue;
            }
            filtered.add(item);
        }

        if (filtered.isEmpty()) {
            Label empty = new Label(allItems.isEmpty()
                    ? "未扫描到 Wallpaper Engine 壁纸，可点击上方“指定 Workshop 目录”或“导入本地视频 / 图片”。"
                    : "没有符合当前搜索或筛选条件的壁纸。");
            empty.getStyleClass().add("muted-text");
            empty.setPadding(new Insets(24));
            gridPane.getChildren().add(empty);
            return;
        }

        for (WallpaperItem item : filtered) {
            gridPane.getChildren().add(createWallpaperCard(item, item.id().equals(activeId)));
        }
    }

    private boolean matchesCategory(WallpaperItem item) {
        return switch (selectedCategory) {
            case "VIDEO" -> item.category() == WallpaperItem.Category.VIDEO
                    || item.category() == WallpaperItem.Category.SCENE_VIDEO;
            case "SCENE" -> item.category() == WallpaperItem.Category.SCENE_VIDEO
                    || item.category() == WallpaperItem.Category.SCENE_IMAGE;
            case "WEB" -> item.category() == WallpaperItem.Category.WEB;
            default -> true;
        };
    }

    private VBox createWallpaperCard(WallpaperItem item, boolean active) {
        VBox card = new VBox(6);
        card.setPrefWidth(214);
        card.setMaxWidth(214);
        card.getStyleClass().add("studio-wp-card");
        if (active) {
            card.getStyleClass().add("studio-wp-card-active");
        }

        StackPane thumbBox = new StackPane();
        thumbBox.setPrefSize(198, 110);
        thumbBox.setMaxSize(198, 110);
        thumbBox.getStyleClass().add("studio-wp-thumb");

        Rectangle clip = new Rectangle(198, 110);
        clip.setArcWidth(10);
        clip.setArcHeight(10);
        thumbBox.setClip(clip);

        if (item.previewFile() != null) {
            Image img = thumbCache.computeIfAbsent(item.previewFile(),
                    p -> new Image(p.toUri().toString(), 240, 136, true, true, true));
            ImageView iv = new ImageView(img);
            iv.setPreserveRatio(false);
            iv.setFitWidth(198);
            iv.setFitHeight(110);
            iv.setSmooth(true);
            thumbBox.getChildren().add(iv);
        } else {
            Label noPrev = new Label("无预览图");
            noPrev.getStyleClass().add("muted-text");
            thumbBox.getChildren().add(noPrev);
        }

        Label typeBadge = new Label(item.category().getDisplayLabel());
        typeBadge.getStyleClass().add("studio-wp-type-pill");
        StackPane.setAlignment(typeBadge, Pos.TOP_LEFT);
        StackPane.setMargin(typeBadge, new Insets(5));
        thumbBox.getChildren().add(typeBadge);

        if (active) {
            Label activePill = new Label("✓ 使用中");
            activePill.getStyleClass().add("studio-wp-active-pill");
            StackPane.setAlignment(activePill, Pos.BOTTOM_RIGHT);
            StackPane.setMargin(activePill, new Insets(5));
            thumbBox.getChildren().add(activePill);
        } else {
            Label sizePill = new Label(item.sizeLabel());
            sizePill.getStyleClass().add("studio-wp-size-pill");
            StackPane.setAlignment(sizePill, Pos.TOP_RIGHT);
            StackPane.setMargin(sizePill, new Insets(5));
            thumbBox.getChildren().add(sizePill);
        }

        Label titleLbl = new Label(item.title());
        titleLbl.getStyleClass().add("studio-wp-title");
        titleLbl.setMaxWidth(198);
        titleLbl.setTooltip(new Tooltip(item.title() + " (" + item.resolution() + ", " + item.sizeLabel() + ")"));

        Label metaLbl = new Label(item.resolution());
        metaLbl.getStyleClass().add("muted-text");
        metaLbl.setMaxWidth(198);

        card.getChildren().addAll(thumbBox, titleLbl, metaLbl);
        card.setOnMouseClicked(e -> {
            statusLabel.setText("正在加载壁纸：" + item.title() + " ...");
            ctx.getWallpaperService().selectWorkshopItem(item);
            syncControlsFromConfig(ctx.getWallpaperService().getConfig());
            renderFilteredCards();
            statusLabel.setText("已应用壁纸：" + item.title()
                    + (item.category() == WallpaperItem.Category.WEB ? "（网页壁纸以动态预览方式呈现）" : ""));
        });
        return card;
    }

    private void syncControlsFromConfig(WallpaperConfig cfg) {
        updatingControls = true;
        try {
            dimmingSlider.setValue(cfg.getDimmingPercent());
            dimmingValLabel.setText(cfg.getDimmingPercent() + "%");
            panelOpacitySlider.setValue(cfg.getPanelOpacityPercent());
            panelOpacityValLabel.setText(cfg.getPanelOpacityPercent() + "%");
            blurSlider.setValue(cfg.getBlurRadius());
            blurValLabel.setText(cfg.getBlurRadius() + "px");
            audioCheck.setSelected(cfg.isAudioEnabled());
            volumeSlider.setValue(cfg.getVolume() * 100.0);
            volumeSlider.setDisable(!cfg.isAudioEnabled());
            ecoPauseCheck.setSelected(cfg.isEcoPauseOnBlur());
            hideMatureCheck.setSelected(cfg.isHideMature());

            activeBadge.getStyleClass().removeAll("badge-connected", "badge-disconnected");
            if (cfg.hasActiveSource()) {
                String fullTitle = cfg.getTitle().isBlank() ? "动态壁纸" : cfg.getTitle();
                activeBadge.setText("当前：" + fullTitle);
                activeBadge.setTooltip(new Tooltip("当前壁纸：" + fullTitle));
                activeBadge.getStyleClass().add("badge-connected");
                disableBtn.setDisable(false);
            } else {
                activeBadge.setText("未启用壁纸");
                activeBadge.setTooltip(null);
                activeBadge.getStyleClass().add("badge-disconnected");
                disableBtn.setDisable(true);
            }
        } finally {
            updatingControls = false;
        }
    }

    private WallpaperConfig buildConfigFromControls() {
        WallpaperConfig cfg = ctx.getWallpaperService().getConfig();
        cfg.setDimmingPercent((int) Math.round(dimmingSlider.getValue()));
        cfg.setPanelOpacityPercent((int) Math.round(panelOpacitySlider.getValue()));
        cfg.setBlurRadius((int) Math.round(blurSlider.getValue()));
        cfg.setAudioEnabled(audioCheck.isSelected());
        cfg.setVolume(volumeSlider.getValue() / 100.0);
        cfg.setEcoPauseOnBlur(ecoPauseCheck.isSelected());
        cfg.setHideMature(hideMatureCheck.isSelected());
        return cfg;
    }

    private void emitLivePreviewOnly() {
        if (livePreviewHandler != null) {
            livePreviewHandler.accept(buildConfigFromControls());
        }
    }

    private void persistCurrentControls() {
        ctx.getWallpaperService().updateConfig(buildConfigFromControls());
    }

    private Window getWindow() {
        return getScene() == null ? null : getScene().getWindow();
    }
}
