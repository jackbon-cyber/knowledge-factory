package com.company.bj.agent.memorykb.factory.flag;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 老化标记清理服务。
 *
 * <p><b>为什么需要清理</b>：标记表只增不减，策展的输入质量会迅速下降 ——
 * 到后来要处理几百条早已过时、且多半已经被后续知识覆盖的历史标记。
 * 策展吞吐会被这些噪声拖垮，而真正的新缺口排在队列末尾。
 *
 * <p><b>为什么只改状态不删记录</b>：与「归档 ≠ 删除」同一条纪律。
 * 标记记录是「谁在什么时候觉得哪里不对」的审计线索 ——
 * 删了就查不到治理决策的依据。置为「已失效」既让队列干净，又留住证据。
 *
 * <p><b>「已失效」与「已忽略」的区别</b>：「已忽略」是有人判定了「不用管」，
 * 「已失效」只是「时间过去了、没人管」。前者是有判断的结论，后者是没有结论的事实。
 * 两者混同会让「有人明确判定无需处理」这条信息丢失。
 */
public class FlagAgingService {

    private static final Logger log = LoggerFactory.getLogger(FlagAgingService.class);

    /** 标记仓储。 */
    private final KnowledgeFlagRepository flags;

    /** 老化阈值时长。 */
    private final Duration agingWindow;

    /**
     * 构造老化清理服务。
     *
     * @param flags      标记仓储
     * @param agingWindow 老化阈值时长，为零表示不启用
     */
    public FlagAgingService(KnowledgeFlagRepository flags, Duration agingWindow) {
        this.flags = flags;
        this.agingWindow = agingWindow == null ? Duration.ZERO : agingWindow;
    }

    /**
     * 清理老化标记。
     *
     * <p><b>只处理待处理状态的标记</b> —— 已解决、已忽略、已失效的标记
     * 本来就不在策展的输入队列里，再改一次状态没有意义。
     *
     * @param now 当前时刻
     * @return 清理结果
     */
    public AgingResult cleanAged(Instant now) {
        if (agingWindow.isZero() || agingWindow.isNegative()) {
            return new AgingResult(Instant.now(), List.of(), 0);
        }
        Instant threshold = now.minus(agingWindow);
        List<KnowledgeFlag> aged = flags.findCreatedBefore(threshold);

        List<String> cleaned = new java.util.ArrayList<>();
        for (KnowledgeFlag flag : aged) {
            if (flag.status() != FlagStatus.PENDING) {
                continue;
            }
            if (flags.updateStatus(flag.id(), FlagStatus.STALE)) {
                cleaned.add(flag.id());
            }
        }
        log.info("老化标记清理完成，阈值 {}，共清理 {} 条", threshold, cleaned.size());
        return new AgingResult(threshold, List.copyOf(cleaned), cleaned.size());
    }

    /**
     * 清理结果。
     *
     * @param threshold 本次清理使用的阈值时刻
     * @param cleanedIds 被置为已失效的标记标识
     * @param count 被清理的条数
     */
    public record AgingResult(Instant threshold, List<String> cleanedIds, int count) {
    }
}
