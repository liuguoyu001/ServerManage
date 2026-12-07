package com.opsassistant.ui.component;

import com.opsassistant.domain.server.HostKeyInfo;
import com.opsassistant.domain.transfer.ConflictDecision;
import com.opsassistant.domain.transfer.UploadTask;
import com.opsassistant.infrastructure.sftp.HostKeyPromptCallback;
import com.opsassistant.ui.ThemeManager;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public final class UiDialogs {
    public enum UnsavedDecision {
        SAVE_AND_CONTINUE,
        DISCARD_AND_CONTINUE,
        CANCEL
    }

    private UiDialogs() {}

    public static void applyTheme(DialogPane pane) {
        ThemeManager.applyToDialogPane(pane);
    }

    public static UnsavedDecision askUnsavedChanges(Window owner, String itemDescription) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        if (owner != null) alert.initOwner(owner);
        applyTheme(alert.getDialogPane());
        alert.setTitle("存在未保存的修改");
        alert.setHeaderText("当前正在编辑的“" + itemDescription + "”有尚未保存的更改");
        alert.setContentText("是否先保存当前修改，再继续切换或关闭？");

        ButtonType saveBtn = new ButtonType("保存并继续", ButtonBar.ButtonData.YES);
        ButtonType discardBtn = new ButtonType("不保存并继续", ButtonBar.ButtonData.NO);
        ButtonType cancelBtn = new ButtonType("取消", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(saveBtn, discardBtn, cancelBtn);

        Optional<ButtonType> result = alert.showAndWait();
        if (result.isPresent() && result.get() == saveBtn) {
            return UnsavedDecision.SAVE_AND_CONTINUE;
        }
        if (result.isPresent() && result.get() == discardBtn) {
            return UnsavedDecision.DISCARD_AND_CONTINUE;
        }
        return UnsavedDecision.CANCEL;
    }

    public static void showError(Window owner, String title, String userMessage, String technicalDetail) {
        Runnable task = () -> {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            if (owner != null) alert.initOwner(owner);
            applyTheme(alert.getDialogPane());
            alert.setTitle(title);
            alert.setHeaderText(userMessage);
            alert.setContentText("请根据提示检查配置或重试。");
            if (technicalDetail != null && !technicalDetail.isBlank()) {
                TextArea area = new TextArea(technicalDetail);
                area.setEditable(false);
                area.setWrapText(true);
                area.setMaxWidth(Double.MAX_VALUE);
                area.setPrefHeight(120);
                alert.getDialogPane().setExpandableContent(area);
            }
            alert.showAndWait();
        };
        if (Platform.isFxApplicationThread()) {
            task.run();
        } else {
            Platform.runLater(task);
        }
    }

    public static void showInfo(Window owner, String title, String header, String content) {
        Runnable task = () -> {
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            if (owner != null) alert.initOwner(owner);
            applyTheme(alert.getDialogPane());
            alert.setTitle(title);
            alert.setHeaderText(header);
            alert.setContentText(content);
            alert.showAndWait();
        };
        if (Platform.isFxApplicationThread()) {
            task.run();
        } else {
            Platform.runLater(task);
        }
    }

    public static boolean showConfirm(Window owner, String title, String header, String content) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        if (owner != null) alert.initOwner(owner);
        applyTheme(alert.getDialogPane());
        alert.setTitle(title);
        alert.setHeaderText(header);
        alert.setContentText(content);
        return alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    /**
     * Thread-safe HostKeyPromptCallback that bridges background SSH handshake thread to JavaFX UI thread.
     */
    public static HostKeyPromptCallback createFxHostKeyCallback(Window owner, Runnable onFingerprintSaved) {
        return new HostKeyPromptCallback() {
            @Override
            public boolean confirmUnknownHostKey(HostKeyInfo info) {
                CompletableFuture<Boolean> future = new CompletableFuture<>();
                Platform.runLater(() -> {
                    Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
                    if (owner != null) alert.initOwner(owner);
                    applyTheme(alert.getDialogPane());
                    alert.setTitle("验证主机密钥指纹");
                    alert.setHeaderText("首次连接未知主机：" + info.host() + ":" + info.port());
                    alert.setContentText(
                            "密钥算法：" + info.algorithm() + "\n"
                                    + "SHA-256 指纹：" + info.sha256Fingerprint() + "\n\n"
                                    + "请核对以上指纹是否与目标服务器一致。\n"
                                    + "点击“信任并连接”后将保存该指纹用于后续校验。");
                    ButtonType trustBtn = new ButtonType("信任并连接", ButtonBar.ButtonData.OK_DONE);
                    ButtonType rejectBtn = new ButtonType("拒绝", ButtonBar.ButtonData.CANCEL_CLOSE);
                    alert.getButtonTypes().setAll(trustBtn, rejectBtn);
                    Optional<ButtonType> res = alert.showAndWait();
                    future.complete(res.isPresent() && res.get() == trustBtn);
                });
                return future.join();
            }

            @Override
            public void onHostKeyMismatch(HostKeyInfo info) {
                CompletableFuture<Void> future = new CompletableFuture<>();
                Platform.runLater(() -> {
                    Alert alert = new Alert(Alert.AlertType.ERROR);
                    if (owner != null) alert.initOwner(owner);
                    applyTheme(alert.getDialogPane());
                    alert.setTitle("安全警告：主机指纹已变更");
                    alert.setHeaderText("已阻止连接到 " + info.host() + ":" + info.port());
                    alert.setContentText(
                            "目标主机的公钥指纹与已保存记录不一致！\n\n"
                                    + "已保存指纹：" + info.expectedFingerprint() + "\n"
                                    + "当前指纹：" + info.sha256Fingerprint() + "（" + info.algorithm() + "）\n\n"
                                    + "如果服务器确实重装了系统，请在确认安全后手动在服务器配置页清除旧指纹再重连。");
                    alert.showAndWait();
                    future.complete(null);
                });
                future.join();
            }

            @Override
            public void onHostKeyAccepted(HostKeyInfo info) {
                if (onFingerprintSaved != null) {
                    Platform.runLater(onFingerprintSaved);
                }
            }
        };
    }

    /**
     * Thread-safe duplicate filename conflict dialog called from background upload worker.
     */
    public static ConflictDecision askUploadConflict(Window owner, UploadTask task, String suggestedRename) {
        CompletableFuture<ConflictDecision> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            Dialog<ConflictDecision> dialog = new Dialog<>();
            if (owner != null) dialog.initOwner(owner);
            applyTheme(dialog.getDialogPane());
            dialog.setTitle("同名文件冲突");
            dialog.setHeaderText("远程目录中已存在同名文件：" + task.getTargetFullPath());

            ButtonType overwriteBtn = new ButtonType("覆盖远程文件", ButtonBar.ButtonData.LEFT);
            ButtonType renameBtn = new ButtonType("重命名上传", ButtonBar.ButtonData.OK_DONE);
            ButtonType skipBtn = new ButtonType("跳过此文件", ButtonBar.ButtonData.NO);
            ButtonType cancelBtn = new ButtonType("取消", ButtonBar.ButtonData.CANCEL_CLOSE);
            dialog.getDialogPane().getButtonTypes().setAll(overwriteBtn, renameBtn, skipBtn, cancelBtn);

            VBox content = new VBox(8);
            content.setPadding(new Insets(10));
            Label hint = new Label("请选择处理方式。若选择“重命名上传”，可在下方修改目标文件名：");
            hint.setWrapText(true);
            TextField renameField = new TextField(suggestedRename);
            content.getChildren().addAll(hint, renameField);
            dialog.getDialogPane().setContent(content);

            dialog.setResultConverter(btn -> {
                if (btn == overwriteBtn) return ConflictDecision.overwrite();
                if (btn == renameBtn) return ConflictDecision.rename(renameField.getText().trim());
                if (btn == skipBtn) return ConflictDecision.skip();
                return ConflictDecision.cancel();
            });

            future.complete(dialog.showAndWait().orElse(ConflictDecision.cancel()));
        });
        return future.join();
    }
}
