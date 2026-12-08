package com.company.bj.agent.memorykb.web.dto;

import com.company.bj.agent.memorykb.factory.item.LegacyItemMigrationService;
import java.util.List;

/**
 * 存量条目迁移的执行报告。
 *
 * @param mode             迁移模式
 * @param migratedIds      被迁为生效的条目标识
 * @param skippedDocuments 因已有生效版本而跳过的文档标识
 * @param activeCount      迁移后的生效条目总数
 */
public record MigrationResultView(
        String mode,
        List<String> migratedIds,
        List<String> skippedDocuments,
        int activeCount) {

    /**
     * 把迁移报告转成展示体。
     *
     * @param report 迁移报告
     * @param mode   迁移模式名
     * @return 展示体
     */
    public static MigrationResultView of(LegacyItemMigrationService.MigrationReport report,
            String mode) {
        return new MigrationResultView(mode, report.migratedIds(),
                report.skippedDocumentIds(), report.activeCount());
    }
}
