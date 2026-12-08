package com.company.bj.agent.memorykb.web.dto;

import com.company.bj.agent.memorykb.factory.item.LegacyItemMigrationService;
import java.util.List;

/**
 * 存量条目迁移的预览报告。
 *
 * <p><b>预览是迁移的前置步骤</b> —— 批量改状态不可逆，
 * 「会改哪些行」不确认就执行是运维事故的标准剧本。
 *
 * @param mode          迁移模式
 * @param toMigrate     将被迁为生效的条目
 * @param skipped       因已有生效版本而跳过的文档标识
 * @param draftCount    当前草稿条目总数
 * @param activeCount   当前生效条目总数
 */
public record MigrationPreviewView(
        String mode,
        List<String> toMigrate,
        List<String> skipped,
        int draftCount,
        int activeCount) {

    /**
     * 把预览报告转成展示体。
     *
     * @param preview 预览报告
     * @param mode    迁移模式名
     * @return 展示体
     */
    public static MigrationPreviewView of(LegacyItemMigrationService.MigrationPreview preview,
            String mode) {
        return new MigrationPreviewView(mode, preview.toMigrate(), preview.skipped(),
                preview.draftCount(), preview.activeCount());
    }
}
