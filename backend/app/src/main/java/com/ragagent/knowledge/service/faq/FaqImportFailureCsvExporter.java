package com.ragagent.knowledge.service.faq;

import com.ragagent.knowledge.dto.faq.FaqFailedEntry;
import com.ragagent.knowledge.storage.LocalStorageService;
import com.ragagent.knowledge.storage.TenantFileStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * FAQ 导入失败条目 CSV 导出：BOM + 8 列，云上落临时桶回预签名 URL、
 * 本地落 {base}/{tenant}/exports/ 回 {@code local://} URL。
 */
@Component
final class FaqImportFailureCsvExporter {

    private static final Logger log = LoggerFactory.getLogger(FaqImportFailureCsvExporter.class);

    private final LocalStorageService storage;
    private final TenantFileStorage fileStorage;

    FaqImportFailureCsvExporter(LocalStorageService storage,
                                TenantFileStorage fileStorage) {
        this.storage = storage;
        this.fileStorage = fileStorage;
    }

    /** 生成失败条目 CSV；返回 URL（null = 生成失败，由调用方保持原消息）。 */
    String generateFailedEntriesCsv(long tenantId, String taskId, List<FaqFailedEntry> failedEntries) {
        StringBuilder buf = new StringBuilder();
        buf.append('\uFEFF');
        buf.append("错误原因,分类(必填),问题(必填),相似问题(选填-多个用##分隔),反例问题(选填-多个用##分隔),")
                .append("机器人回答(必填-多个用##分隔),是否全部回复(选填-默认FALSE),是否停用(选填-默认FALSE)")
                .append('\n');
        for (FaqFailedEntry entry : failedEntries) {
            String answerAll = entry.answerAll() ? "true" : "false";
            String isDisabled = entry.disabled() ? "true" : "false";
            buf.append(csvEscape(entry.reason())).append(',')
                    .append(csvEscape(entry.tagName())).append(',')
                    .append(csvEscape(entry.standardQuestion())).append(',')
                    .append(csvEscape(entry.similarQuestions() == null ? "" : String.join("##", entry.similarQuestions())))
                    .append(',')
                    .append(csvEscape(entry.negativeQuestions() == null ? "" : String.join("##", entry.negativeQuestions())))
                    .append(',')
                    .append(csvEscape(entry.answers() == null ? "" : String.join("##", entry.answers())))
                    .append(',')
                    .append(answerAll).append(',')
                    .append(isDisabled).append('\n');
        }
        String base = storage.baseDir().toString();
        Path dir = Path.of(base, String.valueOf(tenantId), "exports");
        String unique = "faq_dryrun_failed_" + taskId + "_" + System.nanoTime() + ".csv";
        byte[] csv = buf.toString().getBytes(StandardCharsets.UTF_8);
        if (fileStorage != null) {
            // fileSvc.SaveBytes(..., temp=true) + GetFileURL → 云上落临时桶、回预签名 URL
            TenantFileStorage.Exported exported =
                    fileStorage.saveExportedBytesToUrl(tenantId, unique, csv, true);
            if (exported.handled()) {
                if (exported.url() == null) {
                    log.warn("FAQ import task {}: failed to generate failed entries CSV", taskId);
                }
                return exported.url();
            }
        }
        try {
            // 本地租户：既有落盘 + local:// 引用（契约样例 形态）
            Files.createDirectories(dir);
            Path target = dir.resolve(unique);
            Files.write(target, csv);
            return "local://" + tenantId + "/exports/" + unique;
        } catch (IOException e) {
            log.warn("FAQ import task {}: failed to generate failed entries CSV", taskId, e);
            return null;
        }
    }

    static String csvEscape(String s) {
        if (s == null) {
            s = "";
        }
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
