package com.company.bj.agent.memorykb.web.dto;

import java.time.Instant;
import java.util.List;

/**
 * 老化清理结果。
 *
 * @param threshold  本次清理使用的阈值时刻
 * @param count      被清理的条数
 * @param cleanedIds 被置为已失效的标记标识
 */
public record AgingResultView(Instant threshold, int count, List<String> cleanedIds) {
}
