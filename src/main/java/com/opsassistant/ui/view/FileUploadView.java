package com.opsassistant.ui.view;

import com.opsassistant.app.AppContext;
import com.opsassistant.domain.server.ConnectionState;
import com.opsassistant.domain.server.RemoteFileEntry;
import com.opsassistant.domain.transfer.UploadStatus;
import com.opsassistant.domain.transfer.UploadTask;
import com.opsassistant.infrastructure.sftp.SftpException;
import com.opsassistant.ui.component.UiDialogs;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class FileUploadView extends VBox {
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    /**
     * Pre-formatted view row so TableView scrolling & sorting never re-allocate formatted strings.
     */
    private static final class RemoteFileRow {
        final RemoteFileEntry entry;
        final ReadOnlyStringWrapper displayName;
        final ReadOnlyStringWrapper sizeText;
        final ReadOnlyStringWrapper permissionsText;
        final ReadOnlyStringWrapper modifiedText;

        RemoteFileRow(RemoteFileEntry entry) {
            this.entry = entry;
            this.displayName = new ReadOnlyStringWrapper((entry.directory() ? "📁 " : "📄 ") + entry.name());
            this.sizeText = new ReadOnlyStringWrapper(entry.directory() ? "-" : formatSize(entry.size()));
            this.permissionsText = new ReadOnlyStringWrapper(entry.permissions());
            this.modifiedText = new ReadOnlyStringWrapper(TIME_FMT.format(entry.modifiedAt()));
        }
    }

    private final AppContext ctx;
    private final Consumer<String> onRemoteDirChanged;

    private final HBox breadcrumbBar = new HBox(4);
    private final TextField pathField = new TextField("/");
    private final CheckBox showHiddenCheck = new CheckBox("显示隐藏文件");
    private final Label statusLabel = new Label("请先连接服务器以浏览远程目录");

    private final ObservableList<RemoteFileRow> remoteRows = FXCollections.observableArrayList();
    private final TableView<RemoteFileRow> fileTable = new TableView<>(remoteRows);

    private final ObservableList<UploadTask> uploadItems = FXCollections.observableArrayList();
    private final ListView<UploadTask> uploadQueueList = new ListView<>(uploadItems);
    private final VBox dropZone = new VBox(8);

    private final Button downloadBtn = new Button("下载选中文件");
    private final Button deleteBtn = new Button("删除选中文件");
    private final Button cancelDownloadBtn = new Button("取消下载");
    private volatile AtomicBoolean activeDownloadCancel;

    private final Map<String, List<RemoteFileRow>> dirCache = new ConcurrentHashMap<>();
    private final AtomicLong navigationSeq = new AtomicLong(0);
    private final AtomicBoolean queueRefreshScheduled = new AtomicBoolean(false);

    private String currentDir = "/";
    private String lastBreadcrumbPath = "";
    private List<RemoteFileRow> lastFetchedRows = List.of();
    private boolean hasLoadedOnce = false;

    public FileUploadView(AppContext ctx, Consumer<String> onRemoteDirChanged) {
        this.ctx = ctx;
        this.onRemoteDirChanged = onRemoteDirChanged;

        setSpacing(10);
        setPadding(new Insets(16));

        ctx.getFileUploadService().setConflictResolver((task, suggested) ->
                UiDialogs.askUploadConflict(getWindow(), task, suggested));

        ctx.getFileUploadService().addTaskListener(task -> Platform.runLater(() -> {
            if (!uploadItems.contains(task)) {
                uploadItems.add(task);
            }
            scheduleQueueRefresh();
            if (task.getStatus() == UploadStatus.COMPLETED) {
                dirCache.remove(task.getRemoteDirectory());
                if (task.getRemoteDirectory().equals(currentDir)) {
                    navigateTo(currentDir, true);
                }
            }
        }));

        ctx.getServerConnectionService().addStateListener((srv, state) -> {
            if (state != ConnectionState.CONNECTED) {
                dirCache.clear();
                hasLoadedOnce = false;
            }
        });

        HBox toolbar = buildToolbar();
        HBox pathBar = buildPathBar();

        SplitPane split = new SplitPane();
        VBox.setVgrow(split, Priority.ALWAYS);

        VBox leftPane = buildRemoteBrowserPane();
        VBox rightPane = buildUploadQueuePane();
        split.getItems().addAll(leftPane, rightPane);
        split.setDividerPositions(0.58);

        statusLabel.getStyleClass().add("muted-text");
        cancelDownloadBtn.getStyleClass().add("secondary-button");
        cancelDownloadBtn.setVisible(false);
        cancelDownloadBtn.setManaged(false);
        cancelDownloadBtn.setOnAction(e -> {
            AtomicBoolean flag = activeDownloadCancel;
            if (flag != null) flag.set(true);
        });
        HBox statusBar = new HBox(10, statusLabel, cancelDownloadBtn);
        statusBar.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(toolbar, pathBar, split, statusBar);
    }

    private void scheduleQueueRefresh() {
        if (queueRefreshScheduled.compareAndSet(false, true)) {
            Platform.runLater(() -> {
                queueRefreshScheduled.set(false);
                uploadQueueList.refresh();
            });
        }
    }

    private HBox buildToolbar() {
        HBox bar = new HBox(8);
        bar.setAlignment(Pos.CENTER_LEFT);

        Button upBtn = new Button("↑ 上级目录");
        upBtn.getStyleClass().add("secondary-button");
        upBtn.setOnAction(e -> goParentDir());

        Button refreshBtn = new Button("刷新");
        refreshBtn.getStyleClass().add("secondary-button");
        refreshBtn.setOnAction(e -> refreshRemoteDirectory());

        Button mkdirBtn = new Button("新建文件夹");
        mkdirBtn.getStyleClass().add("secondary-button");
        mkdirBtn.setOnAction(e -> createRemoteFolder());

        Button chooseUploadBtn = new Button("选择文件上传");
        chooseUploadBtn.getStyleClass().add("primary-button");
        chooseUploadBtn.setOnAction(e -> chooseAndUploadFiles());

        downloadBtn.getStyleClass().add("secondary-button");
        downloadBtn.setDisable(true);
        downloadBtn.setOnAction(e -> downloadSelectedFile());

        deleteBtn.getStyleClass().add("danger-button");
        deleteBtn.setDisable(true);
        deleteBtn.setOnAction(e -> deleteSelectedFile());

        showHiddenCheck.selectedProperty().addListener((obs, o, n) -> applyHiddenFilter());

        bar.getChildren().addAll(upBtn, refreshBtn, mkdirBtn, chooseUploadBtn, downloadBtn, deleteBtn, showHiddenCheck);
        return bar;
    }

    private HBox buildPathBar() {
        HBox bar = new HBox(8);
        bar.setAlignment(Pos.CENTER_LEFT);
        breadcrumbBar.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(pathField, Priority.ALWAYS);
        pathField.setOnAction(e -> navigateTo(pathField.getText().trim(), false));
        Button goBtn = new Button("前往");
        goBtn.getStyleClass().add("secondary-button");
        goBtn.setOnAction(e -> navigateTo(pathField.getText().trim(), false));
        bar.getChildren().addAll(new Label("远程路径："), breadcrumbBar, pathField, goBtn);
        return bar;
    }

    @SuppressWarnings("unchecked")
    private VBox buildRemoteBrowserPane() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        box.getStyleClass().add("card");

        Label lbl = new Label("远程文件列表（双击进入目录，支持直接拖入本地文件上传）");
        lbl.getStyleClass().add("section-title");

        TableColumn<RemoteFileRow, String> nameCol = new TableColumn<>("名称");
        nameCol.setCellValueFactory(c -> c.getValue().displayName);
        nameCol.setPrefWidth(260);

        TableColumn<RemoteFileRow, String> sizeCol = new TableColumn<>("大小");
        sizeCol.setCellValueFactory(c -> c.getValue().sizeText);
        sizeCol.setPrefWidth(95);

        TableColumn<RemoteFileRow, String> permCol = new TableColumn<>("权限");
        permCol.setCellValueFactory(c -> c.getValue().permissionsText);
        permCol.setPrefWidth(95);

        TableColumn<RemoteFileRow, String> timeCol = new TableColumn<>("修改时间");
        timeCol.setCellValueFactory(c -> c.getValue().modifiedText);
        timeCol.setPrefWidth(135);

        fileTable.getColumns().setAll(nameCol, sizeCol, permCol, timeCol);
        fileTable.setPlaceholder(new Label("未连接服务器或目录为空"));
        fileTable.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> {
            boolean isRegularFile = sel != null && !sel.entry.directory();
            downloadBtn.setDisable(!isRegularFile);
            deleteBtn.setDisable(!isRegularFile);
        });

        MenuItem downloadItem = new MenuItem("下载此文件...");
        downloadItem.setOnAction(e -> downloadSelectedFile());
        MenuItem deleteItem = new MenuItem("删除此文件...");
        deleteItem.setOnAction(e -> deleteSelectedFile());
        MenuItem refreshItem = new MenuItem("刷新目录");
        refreshItem.setOnAction(e -> refreshRemoteDirectory());
        ContextMenu contextMenu = new ContextMenu(downloadItem, deleteItem, refreshItem);
        contextMenu.setOnShowing(e -> {
            RemoteFileRow sel = fileTable.getSelectionModel().getSelectedItem();
            boolean isFile = sel != null && !sel.entry.directory();
            downloadItem.setDisable(!isFile);
            deleteItem.setDisable(!isFile);
        });
        fileTable.setContextMenu(contextMenu);

        fileTable.setRowFactory(tv -> {
            TableRow<RemoteFileRow> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) {
                    RemoteFileEntry entry = row.getItem().entry;
                    if (entry.directory()) {
                        navigateTo(entry.fullPath(), false);
                    }
                }
            });
            return row;
        });
        installDropHandler(fileTable);
        VBox.setVgrow(fileTable, Priority.ALWAYS);

        box.getChildren().addAll(lbl, fileTable);
        return box;
    }

    private VBox buildUploadQueuePane() {
        VBox box = new VBox(10);
        box.setPadding(new Insets(10));
        box.getStyleClass().add("card");

        Label lbl = new Label("上传队列");
        lbl.getStyleClass().add("section-title");

        dropZone.getStyleClass().add("drop-zone");
        dropZone.setAlignment(Pos.CENTER);
        Label dropHint = new Label("拖拽一个或多个本地文件到此处，立即流式上传到当前远程目录");
        dropHint.getStyleClass().add("muted-text");
        dropHint.setWrapText(true);
        dropZone.getChildren().add(dropHint);
        installDropHandler(dropZone);

        uploadQueueList.setPlaceholder(new Label("暂无上传任务"));
        // Reuse child controls inside ListCell instead of recreating subtrees on every progress update
        uploadQueueList.setCellFactory(lv -> new ListCell<>() {
            private final VBox cellBox = new VBox(4);
            private final Label nameLbl = new Label();
            private final Label statusLbl = new Label();
            private final Label pathLbl = new Label();
            private final ProgressBar bar = new ProgressBar(0);
            private final Label errLbl = new Label();

            {
                cellBox.setPadding(new Insets(4));
                nameLbl.setStyle("-fx-font-weight: bold;");
                statusLbl.getStyleClass().add("badge");
                HBox top = new HBox(8, nameLbl, statusLbl);
                top.setAlignment(Pos.CENTER_LEFT);
                pathLbl.getStyleClass().add("muted-text");
                bar.setMaxWidth(Double.MAX_VALUE);
                bar.setPrefHeight(10);
                errLbl.setWrapText(true);
                cellBox.getChildren().addAll(top, pathLbl, bar, errLbl);
            }

            @Override
            protected void updateItem(UploadTask task, boolean empty) {
                super.updateItem(task, empty);
                if (empty || task == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                nameLbl.setText(task.getTargetFileName() + " (" + formatSize(task.getTotalBytes()) + ")");
                statusLbl.setText(task.getStatus().getDisplayName());
                statusLbl.getStyleClass().removeAll("badge-connected", "badge-error", "badge-warning", "badge-disconnected");
                if (task.getStatus() == UploadStatus.COMPLETED) {
                    statusLbl.getStyleClass().add("badge-connected");
                } else if (task.getStatus() == UploadStatus.FAILED) {
                    statusLbl.getStyleClass().add("badge-error");
                } else if (task.getStatus() == UploadStatus.UPLOADING || task.getStatus() == UploadStatus.CONFLICT_WAIT) {
                    statusLbl.getStyleClass().add("badge-warning");
                } else {
                    statusLbl.getStyleClass().add("badge-disconnected");
                }
                pathLbl.setText("目标：" + task.getTargetFullPath());
                bar.setProgress(task.getProgress());

                String err = task.getErrorSummary();
                boolean hasErr = err != null && !err.isBlank();
                errLbl.setVisible(hasErr);
                errLbl.setManaged(hasErr);
                if (hasErr) {
                    errLbl.setText(err);
                    errLbl.getStyleClass().removeAll("upload-error-text", "upload-muted-text");
                    errLbl.getStyleClass().add(task.getStatus() == UploadStatus.FAILED
                            ? "upload-error-text" : "upload-muted-text");
                }
                setGraphic(cellBox);
            }
        });
        VBox.setVgrow(uploadQueueList, Priority.ALWAYS);

        Button cancelCurrentBtn = new Button("取消当前");
        cancelCurrentBtn.getStyleClass().add("secondary-button");
        cancelCurrentBtn.setOnAction(e -> ctx.getFileUploadService().cancelCurrent());

        Button retryFailedBtn = new Button("重试失败项");
        retryFailedBtn.getStyleClass().add("secondary-button");
        retryFailedBtn.setOnAction(e -> {
            int retried = ctx.getFileUploadService().retryFailed();
            statusLabel.setText(retried > 0 ? "已重新加入 " + retried + " 个失败任务。" : "当前没有需要重试的失败项。");
        });

        Button clearBtn = new Button("清理已完成");
        clearBtn.getStyleClass().add("secondary-button");
        clearBtn.setOnAction(e -> {
            ctx.getFileUploadService().clearFinished();
            uploadItems.setAll(ctx.getFileUploadService().getTasks());
        });

        HBox queueActions = new HBox(8, cancelCurrentBtn, retryFailedBtn, clearBtn);

        box.getChildren().addAll(lbl, dropZone, uploadQueueList, queueActions);
        return box;
    }

    private void installDropHandler(javafx.scene.Node node) {
        node.setOnDragOver(event -> {
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
                if (!dropZone.getStyleClass().contains("drop-zone-active")) {
                    dropZone.getStyleClass().add("drop-zone-active");
                }
            }
            event.consume();
        });
        node.setOnDragExited(event -> dropZone.getStyleClass().remove("drop-zone-active"));
        node.setOnDragDropped(event -> {
            Dragboard db = event.getDragboard();
            boolean success = false;
            if (db.hasFiles()) {
                List<Path> paths = new ArrayList<>();
                for (File f : db.getFiles()) {
                    if (f.isFile()) {
                        paths.add(f.toPath());
                    }
                }
                if (!paths.isEmpty()) {
                    enqueueUpload(paths);
                    success = true;
                } else {
                    statusLabel.setText("首期暂不支持直接拖拽文件夹，请选择一个或多个文件。");
                }
            }
            dropZone.getStyleClass().remove("drop-zone-active");
            event.setDropCompleted(success);
            event.consume();
        });
    }

    public void onServerConnected() {
        dirCache.clear();
        hasLoadedOnce = false;
        String initDir = ctx.getServerConnectionService().getCurrentRemoteDir();
        navigateTo(initDir == null || initDir.isBlank() ? "/" : initDir, true);
    }

    public void onServerDisconnected() {
        dirCache.clear();
        hasLoadedOnce = false;
        lastFetchedRows = List.of();
        remoteRows.clear();
        statusLabel.setText("未连接 SFTP 服务器，请先在“服务器”页面连接。");
    }

    /**
     * Called when user switches to the File Management tab.
     * Avoids redundant remote SFTP round-trips when the current directory is already loaded.
     */
    public void onTabActivated() {
        if (!ctx.getServerConnectionService().isConnected()) {
            onServerDisconnected();
            return;
        }
        if (!hasLoadedOnce) {
            navigateTo(currentDir, false);
        }
    }

    public void refreshRemoteDirectory() {
        if (!ctx.getServerConnectionService().isConnected()) {
            onServerDisconnected();
            return;
        }
        dirCache.remove(currentDir);
        navigateTo(currentDir, true);
    }

    public void navigateTo(String targetPath) {
        navigateTo(targetPath, false);
    }

    public void navigateTo(String targetPath, boolean forceRefresh) {
        if (!ctx.getServerConnectionService().isConnected()) {
            statusLabel.setText("当前未连接服务器。");
            return;
        }
        String normalized = normalizePath(targetPath);
        long seq = navigationSeq.incrementAndGet();

        // Instant UI path feedback on frame 0
        currentDir = normalized;
        pathField.setText(normalized);
        rebuildBreadcrumbs(normalized);
        if (onRemoteDirChanged != null) {
            onRemoteDirChanged.accept(normalized);
        }

        // Instant zero-lag render from cache if previously visited
        if (!forceRefresh) {
            List<RemoteFileRow> cached = dirCache.get(normalized);
            if (cached != null) {
                hasLoadedOnce = true;
                lastFetchedRows = cached;
                fileTable.setOpacity(1.0);
                applyHiddenFilter();
                statusLabel.setText("共 " + remoteRows.size() + " 项 — " + normalized + "（已缓存，点击“刷新”同步最新）");
                return;
            }
        }

        fileTable.setOpacity(0.65);
        statusLabel.setText("正在加载目录 " + normalized + " ...");

        ctx.getBackgroundExecutor().submit(() -> {
            try {
                List<RemoteFileEntry> entries = ctx.getServerConnectionService().listDirectory(normalized);
                List<RemoteFileRow> rows = new ArrayList<>(entries.size());
                for (RemoteFileEntry e : entries) {
                    rows.add(new RemoteFileRow(e));
                }
                dirCache.put(normalized, rows);

                Platform.runLater(() -> {
                    if (navigationSeq.get() != seq) {
                        return; // Discard stale response from earlier rapid clicks
                    }
                    hasLoadedOnce = true;
                    lastFetchedRows = rows;
                    fileTable.setOpacity(1.0);
                    applyHiddenFilter();
                    statusLabel.setText("共 " + remoteRows.size() + " 项 — " + normalized);
                });
            } catch (SftpException e) {
                Platform.runLater(() -> {
                    if (navigationSeq.get() != seq) return;
                    fileTable.setOpacity(1.0);
                    statusLabel.setText("读取目录失败：" + e.getUserMessage());
                    UiDialogs.showError(getWindow(), "读取远程目录失败", e.getUserMessage(), e.getTechnicalDetail());
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    if (navigationSeq.get() != seq) return;
                    fileTable.setOpacity(1.0);
                    statusLabel.setText("读取目录失败：" + e.getMessage());
                    UiDialogs.showError(getWindow(), "读取远程目录失败", e.getMessage(), e.toString());
                });
            }
        });
    }

    private String normalizePath(String raw) {
        if (raw == null || raw.isBlank()) return "/";
        String p = raw.trim();
        if (!p.startsWith("/")) p = "/" + p;
        while (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    private void goParentDir() {
        if ("/".equals(currentDir) || currentDir.isBlank()) return;
        String trimmed = currentDir.endsWith("/") ? currentDir.substring(0, currentDir.length() - 1) : currentDir;
        int idx = trimmed.lastIndexOf('/');
        String parent = idx <= 0 ? "/" : trimmed.substring(0, idx);
        navigateTo(parent, false);
    }

    private void createRemoteFolder() {
        if (!ctx.getServerConnectionService().isConnected()) {
            UiDialogs.showError(getWindow(), "未连接", "请先连接 SFTP 服务器后再新建文件夹。", null);
            return;
        }
        TextInputDialog dialog = new TextInputDialog();
        dialog.initOwner(getWindow());
        UiDialogs.applyTheme(dialog.getDialogPane());
        dialog.setTitle("新建远程文件夹");
        dialog.setHeaderText("当前目录：" + currentDir);
        dialog.setContentText("文件夹名称：");
        dialog.showAndWait().ifPresent(name -> {
            if (name.isBlank()) return;
            String dir = currentDir;
            ctx.getBackgroundExecutor().submit(() -> {
                try {
                    ctx.getServerConnectionService().createDirectory(dir, name.trim());
                    dirCache.remove(dir);
                    Platform.runLater(() -> navigateTo(dir, true));
                } catch (Exception e) {
                    Platform.runLater(() -> UiDialogs.showError(getWindow(), "新建文件夹失败", e.getMessage(), null));
                }
            });
        });
    }

    private void chooseAndUploadFiles() {
        if (!ctx.getServerConnectionService().isConnected()) {
            UiDialogs.showError(getWindow(), "未连接", "请先连接 SFTP 服务器后再选择上传文件。", null);
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择要上传的文件（支持多选）");
        List<File> files = chooser.showOpenMultipleDialog(getWindow());
        if (files != null && !files.isEmpty()) {
            List<Path> paths = files.stream().map(File::toPath).toList();
            enqueueUpload(paths);
        }
    }

    private void downloadSelectedFile() {
        if (!ctx.getServerConnectionService().isConnected()) {
            UiDialogs.showError(getWindow(), "未连接", "请先连接 SFTP 服务器。", null);
            return;
        }
        RemoteFileRow row = fileTable.getSelectionModel().getSelectedItem();
        RemoteFileEntry sel = row == null ? null : row.entry;
        if (sel == null || sel.directory()) {
            UiDialogs.showError(getWindow(), "请选择文件", "请选择一个远程文件进行下载（不支持直接下载文件夹）。", null);
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("保存下载文件");
        chooser.setInitialFileName(sel.name());
        File target = chooser.showSaveDialog(getWindow());
        if (target == null) return;

        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeDownloadCancel = cancelFlag;
        cancelDownloadBtn.setVisible(true);
        cancelDownloadBtn.setManaged(true);
        downloadBtn.setDisable(true);
        statusLabel.setText("正在下载 " + sel.name() + " ...");

        long totalBytes = Math.max(1L, sel.size());
        final long[] lastUiUpdate = {0L};

        ctx.getBackgroundExecutor().submit(() -> {
            try {
                ctx.getServerConnectionService().downloadFile(sel.fullPath(), target.toPath(), cancelFlag, bytes -> {
                    long now = System.currentTimeMillis();
                    if (now - lastUiUpdate[0] >= 100 || bytes >= totalBytes) {
                        lastUiUpdate[0] = now;
                        int pct = (int) Math.min(100, Math.round(bytes * 100.0 / totalBytes));
                        Platform.runLater(() -> statusLabel.setText(
                                "正在下载 " + sel.name() + "：" + formatSize(bytes) + " / " + formatSize(sel.size()) + " (" + pct + "%)"));
                    }
                });
                Platform.runLater(() -> {
                    finishDownloadUi("下载完成：" + target.getAbsolutePath());
                    UiDialogs.showInfo(getWindow(), "下载完成", "文件已保存到本地", target.getAbsolutePath());
                });
            } catch (CancellationException e) {
                Platform.runLater(() -> finishDownloadUi("已取消下载：" + sel.name()));
            } catch (SftpException e) {
                Platform.runLater(() -> {
                    finishDownloadUi("下载失败：" + e.getUserMessage());
                    UiDialogs.showError(getWindow(), "下载失败", e.getUserMessage(), e.getTechnicalDetail());
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    finishDownloadUi("下载失败：" + e.getMessage());
                    UiDialogs.showError(getWindow(), "下载失败", e.getMessage(), e.toString());
                });
            }
        });
    }

    private void finishDownloadUi(String message) {
        activeDownloadCancel = null;
        cancelDownloadBtn.setVisible(false);
        cancelDownloadBtn.setManaged(false);
        RemoteFileRow sel = fileTable.getSelectionModel().getSelectedItem();
        downloadBtn.setDisable(sel == null || sel.entry.directory());
        statusLabel.setText(message);
    }

    private void deleteSelectedFile() {
        if (!ctx.getServerConnectionService().isConnected()) {
            UiDialogs.showError(getWindow(), "未连接", "请先连接 SFTP 服务器。", null);
            return;
        }
        RemoteFileRow row = fileTable.getSelectionModel().getSelectedItem();
        RemoteFileEntry sel = row == null ? null : row.entry;
        if (sel == null) return;
        if (sel.directory()) {
            UiDialogs.showError(getWindow(), "不允许删除文件夹",
                    "出于安全考虑，仅支持删除单个文件，不支持删除文件夹。", null);
            return;
        }
        boolean confirmed = UiDialogs.showConfirm(getWindow(),
                "确认删除远程文件",
                "确定要永久删除服务器上的文件吗？",
                "目标路径：" + sel.fullPath() + "\n大小：" + formatSize(sel.size()) + "\n\n此操作不可恢复，请谨慎确认。");
        if (!confirmed) return;

        String dir = currentDir;
        statusLabel.setText("正在删除 " + sel.fullPath() + " ...");
        ctx.getBackgroundExecutor().submit(() -> {
            try {
                ctx.getServerConnectionService().deleteRemoteFile(sel);
                dirCache.remove(dir);
                Platform.runLater(() -> {
                    statusLabel.setText("已删除远程文件：" + sel.fullPath());
                    navigateTo(dir, true);
                });
            } catch (SftpException e) {
                Platform.runLater(() -> {
                    statusLabel.setText("删除失败：" + e.getUserMessage());
                    UiDialogs.showError(getWindow(), "删除远程文件失败", e.getUserMessage(), e.getTechnicalDetail());
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    statusLabel.setText("删除失败：" + e.getMessage());
                    UiDialogs.showError(getWindow(), "删除远程文件失败", e.getMessage(), e.toString());
                });
            }
        });
    }

    private void enqueueUpload(List<Path> paths) {
        if (!ctx.getServerConnectionService().isConnected()) {
            UiDialogs.showError(getWindow(), "未连接", "请先连接 SFTP 服务器后再上传文件。", null);
            return;
        }
        List<UploadTask> added = ctx.getFileUploadService().enqueueFiles(paths, currentDir);
        for (UploadTask t : added) {
            if (!uploadItems.contains(t)) {
                uploadItems.add(t);
            }
        }
        statusLabel.setText("已添加 " + added.size() + " 个文件到上传队列（目标：" + currentDir + "）。");
    }

    private void rebuildBreadcrumbs(String path) {
        if (path.equals(lastBreadcrumbPath)) {
            return;
        }
        lastBreadcrumbPath = path;
        breadcrumbBar.getChildren().clear();
        Button rootBtn = new Button("/");
        rootBtn.getStyleClass().add("breadcrumb-button");
        rootBtn.setOnAction(e -> navigateTo("/", false));
        breadcrumbBar.getChildren().add(rootBtn);

        if ("/".equals(path)) return;
        String[] parts = path.split("/");
        StringBuilder acc = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) continue;
            acc.append('/').append(part);
            String target = acc.toString();
            Button btn = new Button(part);
            btn.getStyleClass().add("breadcrumb-button");
            btn.setOnAction(e -> navigateTo(target, false));
            breadcrumbBar.getChildren().addAll(new Label("›"), btn);
        }
    }

    private void applyHiddenFilter() {
        boolean showHidden = showHiddenCheck.isSelected();
        if (showHidden) {
            remoteRows.setAll(lastFetchedRows);
        } else {
            List<RemoteFileRow> visible = new ArrayList<>(lastFetchedRows.size());
            for (RemoteFileRow r : lastFetchedRows) {
                if (!r.entry.isHidden()) {
                    visible.add(r);
                }
            }
            remoteRows.setAll(visible);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private Window getWindow() {
        return getScene() == null ? null : getScene().getWindow();
    }
}
