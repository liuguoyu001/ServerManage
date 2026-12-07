package com.opsassistant.ui.component;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Reusable master-detail editor sub-panel with:
 * - Clear mode badge (新建 / 编辑), live unsaved indicator, and "✕ 关闭" button
 * - Smooth animated transitions when opening, closing, or switching between items
 * - Clean empty-state glass placeholder when closed
 */
public class EditorSubPanel extends StackPane {
    private final VBox emptyPlaceholder = new VBox(12);
    private final VBox editorWrapper = new VBox(10);

    private final Label modeBadge = new Label("编辑");
    private final Label titleLabel = new Label();
    private final Label dirtyBadge = new Label("● 未保存修改");
    private final Button closeBtn = new Button("✕ 关闭");

    private boolean open = false;
    private ParallelTransition runningTransition;

    public EditorSubPanel(String emptyTitle,
                          String emptyDescription,
                          String createButtonText,
                          Node editorBody,
                          Runnable onCreateClicked,
                          Runnable onCloseRequested) {
        // Empty placeholder card shown when sub-panel is closed
        emptyPlaceholder.getStyleClass().add("subpanel-empty");
        emptyPlaceholder.setAlignment(Pos.CENTER);

        Label icon = new Label("✦");
        icon.getStyleClass().add("subpanel-empty-icon");

        Label title = new Label(emptyTitle);
        title.getStyleClass().add("subpanel-empty-title");

        Label desc = new Label(emptyDescription);
        desc.getStyleClass().add("muted-text");
        desc.setWrapText(true);
        desc.setAlignment(Pos.CENTER);

        Button quickCreateBtn = new Button(createButtonText);
        quickCreateBtn.getStyleClass().add("primary-button");
        quickCreateBtn.setOnAction(e -> {
            if (onCreateClicked != null) onCreateClicked.run();
        });

        emptyPlaceholder.getChildren().addAll(icon, title, desc, quickCreateBtn);

        // Active editor container with sub-page header bar
        editorWrapper.getStyleClass().add("subpanel-card");

        modeBadge.getStyleClass().addAll("badge", "badge-edit");
        titleLabel.getStyleClass().add("section-title");
        dirtyBadge.getStyleClass().addAll("badge", "badge-warning");
        dirtyBadge.setVisible(false);
        dirtyBadge.setManaged(false);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        closeBtn.getStyleClass().add("close-subpanel-button");
        closeBtn.setOnAction(e -> {
            if (onCloseRequested != null) onCloseRequested.run();
        });

        HBox header = new HBox(8, modeBadge, titleLabel, dirtyBadge, spacer, closeBtn);
        header.getStyleClass().add("subpanel-header");
        header.setAlignment(Pos.CENTER_LEFT);

        VBox.setVgrow(editorBody, Priority.ALWAYS);
        editorWrapper.getChildren().addAll(header, editorBody);

        editorWrapper.setVisible(false);
        editorWrapper.setManaged(false);

        getChildren().addAll(emptyPlaceholder, editorWrapper);
    }

    public boolean isOpen() {
        return open;
    }

    public void setDirty(boolean dirty) {
        dirtyBadge.setVisible(dirty);
        dirtyBadge.setManaged(dirty);
    }

    public void updateHeader(boolean isNewMode, String title) {
        modeBadge.getStyleClass().removeAll("badge-edit", "badge-verified");
        if (isNewMode) {
            modeBadge.setText("新建");
            modeBadge.getStyleClass().add("badge-verified");
        } else {
            modeBadge.setText("编辑");
            modeBadge.getStyleClass().add("badge-edit");
        }
        titleLabel.setText(title == null || title.isBlank() ? (isNewMode ? "新建条目" : "编辑详情") : title);
    }

    /**
     * Smoothly transitions the sub-panel to show an item.
     * If already open, visibly closes the previous form before opening the new one.
     */
    public void openWithTransition(boolean isNewMode, String title, Runnable populateForm) {
        stopRunningTransition();

        if (!open) {
            open = true;
            updateHeader(isNewMode, title);
            if (populateForm != null) populateForm.run();

            emptyPlaceholder.setVisible(false);
            emptyPlaceholder.setManaged(false);
            editorWrapper.setVisible(true);
            editorWrapper.setManaged(true);
            playEnterAnimation(editorWrapper);
            return;
        }

        // Already open: play visible close -> swap content -> open animation
        FadeTransition fadeOut = new FadeTransition(Duration.millis(110), editorWrapper);
        fadeOut.setFromValue(editorWrapper.getOpacity());
        fadeOut.setToValue(0.0);

        TranslateTransition slideOut = new TranslateTransition(Duration.millis(110), editorWrapper);
        slideOut.setFromX(0);
        slideOut.setToX(18);

        ParallelTransition outAnim = new ParallelTransition(fadeOut, slideOut);
        runningTransition = outAnim;
        outAnim.setOnFinished(e -> {
            updateHeader(isNewMode, title);
            if (populateForm != null) populateForm.run();
            playEnterAnimation(editorWrapper);
        });
        outAnim.play();
    }

    /**
     * Smoothly closes the editor sub-panel and reveals the clean empty-state card.
     */
    public void closeWithTransition(Runnable afterClose) {
        stopRunningTransition();
        if (!open) {
            if (afterClose != null) afterClose.run();
            return;
        }
        open = false;
        setDirty(false);

        FadeTransition fadeOut = new FadeTransition(Duration.millis(120), editorWrapper);
        fadeOut.setFromValue(editorWrapper.getOpacity());
        fadeOut.setToValue(0.0);

        TranslateTransition slideOut = new TranslateTransition(Duration.millis(120), editorWrapper);
        slideOut.setFromX(0);
        slideOut.setToX(22);

        ParallelTransition outAnim = new ParallelTransition(fadeOut, slideOut);
        runningTransition = outAnim;
        outAnim.setOnFinished(e -> {
            editorWrapper.setVisible(false);
            editorWrapper.setManaged(false);
            editorWrapper.setOpacity(1.0);
            editorWrapper.setTranslateX(0);

            emptyPlaceholder.setVisible(true);
            emptyPlaceholder.setManaged(true);
            playEnterAnimation(emptyPlaceholder);
            if (afterClose != null) afterClose.run();
        });
        outAnim.play();
    }

    private void playEnterAnimation(Node target) {
        target.setOpacity(0.0);
        target.setTranslateX(18);

        FadeTransition fadeIn = new FadeTransition(Duration.millis(160), target);
        fadeIn.setFromValue(0.0);
        fadeIn.setToValue(1.0);

        TranslateTransition slideIn = new TranslateTransition(Duration.millis(160), target);
        slideIn.setFromX(18);
        slideIn.setToX(0);

        ParallelTransition inAnim = new ParallelTransition(fadeIn, slideIn);
        runningTransition = inAnim;
        inAnim.play();
    }

    private void stopRunningTransition() {
        if (runningTransition != null) {
            runningTransition.stop();
            runningTransition = null;
        }
    }
}
