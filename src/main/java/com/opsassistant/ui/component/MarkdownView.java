package com.opsassistant.ui.component;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Lightweight native JavaFX Markdown renderer with copy-only code blocks.
 * Deliberately provides NO command execution button per security requirements.
 */
public class MarkdownView extends VBox {
    public MarkdownView() {
        setSpacing(8);
        setPadding(new Insets(6));
        setFillWidth(true);
    }

    public void setMarkdown(String markdown) {
        getChildren().clear();
        if (markdown == null || markdown.isBlank()) {
            Label empty = new Label("暂无内容");
            empty.getStyleClass().add("muted-text");
            getChildren().add(empty);
            return;
        }

        String[] lines = markdown.split("\\R", -1);
        StringBuilder paraBuf = new StringBuilder();
        StringBuilder codeBuf = new StringBuilder();
        boolean inCode = false;
        String codeLang = "";

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    flushParagraph(paraBuf);
                    inCode = true;
                    codeLang = trimmed.substring(3).trim();
                    codeBuf.setLength(0);
                } else {
                    addCodeBlock(codeLang, codeBuf.toString());
                    inCode = false;
                    codeLang = "";
                    codeBuf.setLength(0);
                }
                continue;
            }

            if (inCode) {
                if (!codeBuf.isEmpty()) codeBuf.append('\n');
                codeBuf.append(line);
                continue;
            }

            if (trimmed.isEmpty()) {
                flushParagraph(paraBuf);
                continue;
            }

            if (trimmed.startsWith("#")) {
                flushParagraph(paraBuf);
                addHeading(trimmed);
                continue;
            }

            if (!paraBuf.isEmpty()) paraBuf.append('\n');
            paraBuf.append(line);
        }

        if (inCode && !codeBuf.isEmpty()) {
            addCodeBlock(codeLang, codeBuf.toString());
        } else {
            flushParagraph(paraBuf);
        }
    }

    private void flushParagraph(StringBuilder buf) {
        if (buf.isEmpty()) return;
        String text = buf.toString().trim();
        buf.setLength(0);
        if (text.isEmpty()) return;

        Label lbl = new Label(text);
        lbl.setWrapText(true);
        lbl.setMaxWidth(Double.MAX_VALUE);
        lbl.setStyle("-fx-line-spacing: 3px;");
        getChildren().add(lbl);
    }

    private void addHeading(String line) {
        int level = 0;
        while (level < line.length() && line.charAt(level) == '#') {
            level++;
        }
        String text = line.substring(level).trim();
        Label lbl = new Label(text);
        lbl.setWrapText(true);
        lbl.setMaxWidth(Double.MAX_VALUE);
        double fontSize = switch (level) {
            case 1 -> 18;
            case 2 -> 15.5;
            case 3 -> 14;
            default -> 13.5;
        };
        lbl.getStyleClass().add("md-heading");
        lbl.setStyle("-fx-font-size: " + fontSize + "px;");
        getChildren().add(lbl);
    }

    private void addCodeBlock(String lang, String code) {
        VBox card = new VBox(4);
        card.getStyleClass().add("code-card");

        HBox header = new HBox(8);
        header.getStyleClass().add("code-card-header");
        header.setAlignment(Pos.CENTER_LEFT);

        Label langLabel = new Label((lang == null || lang.isBlank() ? "shell / code" : lang) + "  （仅支持复制，不会自动执行）");
        langLabel.getStyleClass().add("code-lang-label");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button copyBtn = new Button("复制代码");
        copyBtn.getStyleClass().add("code-copy-button");
        copyBtn.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(code);
            Clipboard.getSystemClipboard().setContent(content);
            copyBtn.setText("已复制");
        });

        header.getChildren().addAll(langLabel, spacer, copyBtn);

        TextArea area = new TextArea(code);
        area.setEditable(false);
        area.setWrapText(false);
        area.getStyleClass().add("code-area");
        int lineCount = Math.max(1, code.split("\\R", -1).length);
        area.setPrefRowCount(Math.min(14, lineCount + 1));
        area.setPrefHeight(Math.min(280, lineCount * 20 + 24));

        card.getChildren().addAll(header, area);
        getChildren().add(card);
    }
}
