package com.opsassistant.infrastructure.rag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chinese-friendly keyword tokenizer and BM25-style scorer.
 * Extracts ASCII/alphanumeric/version tokens (e.g. "2.4.0", "order-service") and CJK bigrams/unigrams.
 */
public class ChineseKeywordScorer {
    private static final Pattern ASCII_TOKEN = Pattern.compile("[a-z0-9][a-z0-9._\\-]*");
    private static final Set<String> STOP_CHARS = Set.of(
            "的", "了", "在", "是", "我", "有", "和", "就", "不", "人", "都", "一", "一个",
            "上", "也", "很", "到", "说", "要", "去", "你", "会", "着", "没有", "看", "好",
            "把", "如何", "怎么", "怎样", "什么", "请问", "一下", "可以", "吗", "呢"
    );

    public List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String lower = text.toLowerCase(Locale.ROOT);

        Matcher m = ASCII_TOKEN.matcher(lower);
        while (m.find()) {
            String tok = m.group();
            if (tok.length() >= 2 || Character.isDigit(tok.charAt(0))) {
                tokens.add(tok);
            }
        }

        // Extract contiguous CJK runs -> unigrams + bigrams
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (isCjk(ch)) {
                cjkRun.append(ch);
            } else if (!cjkRun.isEmpty()) {
                emitCjkTokens(cjkRun.toString(), tokens);
                cjkRun.setLength(0);
            }
        }
        if (!cjkRun.isEmpty()) {
            emitCjkTokens(cjkRun.toString(), tokens);
        }
        return tokens;
    }

    private void emitCjkTokens(String run, List<String> tokens) {
        for (int i = 0; i < run.length(); i++) {
            String uni = run.substring(i, i + 1);
            if (!STOP_CHARS.contains(uni)) {
                tokens.add(uni);
            }
            if (i + 1 < run.length()) {
                String bi = run.substring(i, i + 2);
                if (!STOP_CHARS.contains(bi)) {
                    tokens.add(bi);
                }
            }
        }
    }

    private boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    /**
     * Scores each document text against query and returns normalized scores in [0, 1].
     */
    public Map<String, Double> scoreAll(String query, Map<String, String> docTexts) {
        Map<String, Double> scores = new HashMap<>();
        List<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty() || docTexts.isEmpty()) {
            return scores;
        }
        Set<String> uniqueQueryTokens = new HashSet<>(queryTokens);

        Map<String, Map<String, Integer>> docTermFreqs = new HashMap<>();
        Map<String, Integer> docLengths = new HashMap<>();
        Map<String, Integer> docFreq = new HashMap<>();
        long totalLen = 0;

        for (Map.Entry<String, String> entry : docTexts.entrySet()) {
            List<String> docToks = tokenize(entry.getValue());
            docLengths.put(entry.getKey(), docToks.size());
            totalLen += docToks.size();

            Map<String, Integer> tf = new HashMap<>();
            for (String tok : docToks) {
                tf.merge(tok, 1, Integer::sum);
            }
            docTermFreqs.put(entry.getKey(), tf);

            for (String qt : uniqueQueryTokens) {
                if (tf.containsKey(qt)) {
                    docFreq.merge(qt, 1, Integer::sum);
                }
            }
        }

        double avgDocLen = Math.max(1.0, (double) totalLen / docTexts.size());
        int n = docTexts.size();
        double k1 = 1.5;
        double b = 0.75;
        double maxRaw = 0.0;

        for (Map.Entry<String, Map<String, Integer>> entry : docTermFreqs.entrySet()) {
            String docId = entry.getKey();
            Map<String, Integer> tfMap = entry.getValue();
            int dl = docLengths.getOrDefault(docId, 1);
            double raw = 0.0;
            int matchedDistinct = 0;

            for (String qt : uniqueQueryTokens) {
                int tf = tfMap.getOrDefault(qt, 0);
                if (tf == 0) continue;
                matchedDistinct++;
                int df = docFreq.getOrDefault(qt, 0);
                double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
                // Give slightly higher weight to multi-char tokens (bigrams / English words / versions)
                double tokenWeight = qt.length() >= 2 ? 1.5 : 0.6;
                raw += tokenWeight * idf * ((tf * (k1 + 1.0)) / (tf + k1 * (1.0 - b + b * dl / avgDocLen)));
            }

            if (matchedDistinct > 0) {
                double coverage = (double) matchedDistinct / uniqueQueryTokens.size();
                double adjusted = raw * (0.5 + 0.5 * coverage);
                scores.put(docId, adjusted);
                if (adjusted > maxRaw) {
                    maxRaw = adjusted;
                }
            }
        }

        if (maxRaw > 0.0) {
            for (Map.Entry<String, Double> e : scores.entrySet()) {
                // Scale into [0, 1] while keeping small scores meaningful
                double norm = e.getValue() / Math.max(maxRaw, 2.5);
                e.setValue(Math.min(1.0, norm));
            }
        }
        return scores;
    }
}
