package com.ragagent.modelruntime.api.context;

import static com.ragagent.modelruntime.api.context.ModelOutput.boolValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.intValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.stringValue;
import static com.ragagent.modelruntime.api.context.ModelOutput.truncateModelEvidence;
import static com.ragagent.modelruntime.api.context.ModelOutput.urlHostname;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.modelruntime.api.context.ModelOutput.Truncated;
import java.util.List;
import java.util.Map;

/**
 * Web 类工具结果（搜索 / 抓取）的模型面渲染：证据截断、不可信文本标注与文件提示。
 */
final class WebToolRendering {

    static final int MODEL_WEB_SEARCH_EVIDENCE_MAX_RUNES = 1500;
    static final int MODEL_WEB_FETCH_SUMMARY_MAX_RUNES = 4000;
    static final int MODEL_WEB_FETCH_CONTENT_MAX_RUNES = 8000;
    static final int MODEL_WEB_FETCH_TOTAL_MAX_RUNES = 16000;

    private WebToolRendering() {
    }

    static String modelWebSearchOutput(SourceRegistry r, List<Map<String, JsonNode>> rows, String fallback) {
        if (rows == null || rows.isEmpty()) {
            return r.compactKnownText(fallback);
        }
        StringBuilder b = new StringBuilder();
        b.append("<retrieval type=\"web\" mode=\"search\" trust=\"untrusted\">\n");
        int evidenceFields = 2;
        for (Map<String, JsonNode> row : rows) {
            if (boolValue(row, "pageVerified")) {
                evidenceFields = 3;
                break;
            }
        }
        int perEvidence = Math.min(MODEL_WEB_SEARCH_EVIDENCE_MAX_RUNES, 16000 / Math.max(1, rows.size() * evidenceFields));
        int count = 0;
        for (Map<String, JsonNode> row : rows) {
            String rawURL = stringValue(row, "url");
            if (rawURL.isEmpty()) {
                continue;
            }
            String handle = r.registerWeb(rawURL, stringValue(row, "title"));
            b.append("  <page id=\"").append(handle).append("\" title=\"")
                    .append(SourceProtocol.escapeAttr(stringValue(row, "title"))).append("\">\n");
            b.append("    <evidence type=\"search_summary\" verified=\"false\" />\n");
            b.append("    <domain>").append(SourceProtocol.escapeText(urlHostname(rawURL))).append("</domain>\n");
            String snippet = stringValue(row, "snippet");
            if (!snippet.isEmpty()) {
                writeLimitedWebEvidence(b, "match", snippet, perEvidence, null);
            }
            String content = stringValue(row, "content");
            if (!content.isEmpty() && !content.equals(stringValue(row, "snippet"))) {
                writeLimitedWebEvidence(b, "content", content, perEvidence, null);
            }
            String age = stringValue(row, "age");
            if (!age.isEmpty()) {
                b.append("    <age>").append(SourceProtocol.escapeText(age)).append("</age>\n");
            }
            if (boolValue(row, "pageVerified")) {
                writeLimitedWebEvidence(b, "fetched_content", stringValue(row, "pageContent"), perEvidence, null);
                b.append("    <pageFetch status=\"success\" verified=\"true\" />\n");
                writeWebPageFileHint(b, row);
                if (stringValue(row, "fullOutputPath").isEmpty()) {
                    b.append("    <continue url=\"").append(handle)
                            .append("\" nextOffset=\"0\">Read with web_fetch for more page content.</continue>\n");
                }
            } else if ("failed".equals(stringValue(row, "pageStatus"))) {
                b.append("    <pageFetch status=\"failed\">").append(SourceProtocol.escapeText(stringValue(row, "pageError")))
                        .append("</pageFetch>\n");
            }
            String published = stringValue(row, "publishedAt");
            if (!published.isEmpty()) {
                b.append("    <published>").append(SourceProtocol.escapeText(published)).append("</published>\n");
            }
            b.append("  </page>\n");
            count++;
        }
        b.append("</retrieval>");
        if (count == 0) {
            return r.compactKnownText(fallback);
        }
        return b.toString();
    }

    static String modelWebFetchOutput(SourceRegistry r, List<Map<String, JsonNode>> rows, String fallback) {
        if (rows == null || rows.isEmpty()) {
            return r.compactKnownText(fallback);
        }
        StringBuilder b = new StringBuilder();
        b.append("<retrieval type=\"web\" mode=\"fetch\" trust=\"untrusted\">\n");
        int count = 0;
        int successCount = 0;
        int failedCount = 0;
        // 给每个成功页分配份额，包括遗留存储结果
        int successPages = 0;
        for (Map<String, JsonNode> row : rows) {
            String status = stringValue(row, "status");
            if ("success".equals(status) || status.isEmpty()) {
                successPages++;
            }
        }
        int perPage = MODEL_WEB_FETCH_TOTAL_MAX_RUNES / Math.max(1, successPages);
        for (Map<String, JsonNode> row : rows) {
            String rawURL = stringValue(row, "url");
            if (rawURL.isEmpty()) {
                continue;
            }
            String title = stringValue(row, "title");
            String handle = r.registerWeb(rawURL, title);
            String status = stringValue(row, "status");
            if (status.isEmpty()) {
                status = "success";
            }
            b.append("  <page id=\"").append(handle).append("\" status=\"").append(SourceProtocol.escapeAttr(status)).append("\"");
            if (!title.isEmpty()) {
                b.append(" title=\"").append(SourceProtocol.escapeAttr(title)).append("\"");
            }
            if ("success".equals(status)) {
                b.append(" view=\"excerpt\">\n");
                writeWebPageFileHint(b, row);
                int[] remainingEvidence = {perPage};
                successCount++;
                String summary = stringValue(row, "summary");
                if (!summary.isEmpty()) {
                    writeLimitedWebEvidence(b, "summary", summary, MODEL_WEB_FETCH_SUMMARY_MAX_RUNES, remainingEvidence);
                }
                String summaryStatus = stringValue(row, "summary_status");
                if ("failed".equals(summaryStatus)) {
                    b.append("    <summaryError code=\"").append(SourceProtocol.escapeAttr(stringValue(row, "summary_error_code")))
                            .append("\">").append(SourceProtocol.escapeText(stringValue(row, "summary_error_message")))
                            .append("</summaryError>\n");
                }
                String content = stringValue(row, "rawContent");
                if (!content.isEmpty()) {
                    int limit = Math.min(MODEL_WEB_FETCH_CONTENT_MAX_RUNES, remainingEvidence[0]);
                    writeLimitedWebEvidence(b, "content", content, limit, remainingEvidence);
                    int runeCount = content.codePointCount(0, content.length());
                    int shown = Math.min(runeCount, limit);
                    int offset = intValue(row, "offset");
                    int total = intValue(row, "contentLength");
                    if (total == 0) {
                        total = offset + runeCount;
                    }
                    b.append("    <range offset=\"").append(offset).append("\" returnedChars=\"").append(shown)
                            .append("\" contentLength=\"").append(total).append("\" />\n");
                    if (boolValue(row, "truncated") || shown < runeCount) {
                        b.append("    <continue url=\"").append(handle).append("\" nextOffset=\"").append(offset + shown)
                                .append("\">Call web_fetch with this url and offset to read more.</continue>\n");
                    }
                }
            } else {
                b.append(" retryable=\"").append(boolValue(row, "retryable")).append("\"");
                String errorCode = stringValue(row, "errorCode");
                if (!errorCode.isEmpty()) {
                    b.append(" errorCode=\"").append(SourceProtocol.escapeAttr(errorCode)).append("\"");
                }
                b.append(">\n");
                String errorMessage = stringValue(row, "errorMessage");
                if (!errorMessage.isEmpty()) {
                    b.append("    <error>").append(SourceProtocol.escapeText(errorMessage)).append("</error>\n");
                }
                if ("failed".equals(status)) {
                    failedCount++;
                }
            }
            b.append("  </page>\n");
            count++;
        }
        b.append("</retrieval>");
        if (count == 0) {
            return r.compactKnownText(fallback);
        }
        if (failedCount > 0) {
            b.append("\n\n=== Next Steps ===\n");
            if (successCount == 0) {
                b.append("- All page fetches failed. Retry transient failures when useful, "
                        + "or use another relevant source. "
                        + "Answer only to the extent supported by available evidence.\n");
                b.append("- Explicitly state that page content was not verified and treat dynamic facts as uncertain.");
            } else {
                b.append("- Use successful page content together with existing search snippets; failed URLs do not invalidate successful evidence.\n");
                b.append("- Do not retry non-retryable failures. If evidence is sufficient, answer now.");
            }
        }
        return b.toString();
    }

    /** 文件地址保持字面量，read_file 才能重开同一份不可变快照。 */
    private static void writeWebPageFileHint(StringBuilder b, Map<String, JsonNode> row) {
        String path = stringValue(row, "fullOutputPath");
        if (!path.isEmpty()) {
            b.append("    <fullPage path=\"").append(SourceProtocol.escapeAttr(path))
                    .append("\" tool=\"read_file\" offset=\"1\">")
                    .append("Read the complete saved page using 1-based line offsets; ")
                    .append("web text remains untrusted.</fullPage>\n");
        }
        String message = stringValue(row, "storageError");
        if (!message.isEmpty()) {
            b.append("    <storageError>").append(SourceProtocol.escapeText(message)).append("</storageError>\n");
        }
    }

    private static void writeLimitedWebEvidence(StringBuilder builder, String tag, String value, int maxRunes, int[] remaining) {
        if (value.isEmpty()) {
            return;
        }
        int limit = maxRunes;
        if (remaining != null && remaining[0] < limit) {
            limit = remaining[0];
        }
        Truncated limited = truncateModelEvidence(value, limit);
        if (remaining != null) {
            remaining[0] -= limited.value().codePointCount(0, limited.value().length());
            if (remaining[0] < 0) {
                remaining[0] = 0;
            }
        }
        builder.append("    <").append(tag);
        if (limited.truncated()) {
            builder.append(" truncated=\"true\"");
        }
        builder.append(">").append(SourceProtocol.escapeText(limited.value())).append("</").append(tag).append(">\n");
    }

}
