package com.company.bj.agent.memorykb.factory.curator;

import java.time.Instant;
import java.util.List;

/**
 * 一次策展运行的记录。
 *
 * <p>这张表是知识工厂的运行日志 —— 有了它才能回答
 * 「上个月知识库更新了多少条，分别来自哪些标记」。没有它，
 * 知识库就是一个黑盒：只知道它在变，不知道它变什么、变得对不对。
 *
 * @param id               运行标识
 * @param startedAt        开始时间
 * @param finishedAt       结束时间，可为 {@code null}（未结束时）
 * @param flagsProcessed   处理了哪些标记
 * @param knowledgeUpdated 更新了哪些知识
 * @param domainIds        本次运行覆盖的业务域 —— 一次运行可跨多个域
 * @param status           运行状态
 * @param approvalGateEnabled 本次运行时审核闸门是否开启
 */
public record CuratorRun(String id, Instant startedAt, Instant finishedAt,
                         List<String> flagsProcessed, List<String> knowledgeUpdated,
                         List<String> domainIds,
                         RunStatus status, Boolean approvalGateEnabled) {

    /**
     * 策展运行状态。
     */
    public enum RunStatus {
        /** 全部成功。 */
        SUCCESS,
        /** 部分成功。 */
        PARTIAL,
        /** 失败。 */
        FAILED
    }

    /**
     * 构造一条进行中的运行记录。
     *
     * @param id        运行标识
     * @param startedAt 开始时间
     * @param approvalGateEnabled 本次运行时审核闸门是否开启
     * @return 运行记录，状态为空
     */
    public static CuratorRun started(String id, Instant startedAt, Boolean approvalGateEnabled) {
        return started(id, startedAt, approvalGateEnabled, List.of());
    }

    /**
     * 构造一条进行中的运行记录 —— 显式指定本次运行覆盖的业务域。
     *
     * <p><b>为什么运行记录要带域</b>：一次调度批处理跨域标记，
     * 所以「运行」本身不属于某个域；但「这次运行有没有照顾到某个域」
     * 必须可回答 —— 否则某个域的策展长期没跑，无人知晓。
     *
     * @param id        运行标识
     * @param startedAt 开始时间
     * @param approvalGateEnabled 本次运行时审核闸门是否开启
     * @param domainIds 本次运行覆盖的业务域
     * @return 运行记录，状态为空
     */
    public static CuratorRun started(String id, Instant startedAt, Boolean approvalGateEnabled,
                                     List<String> domainIds) {
        return new CuratorRun(id, startedAt, null, List.of(), List.of(),
                domainIds == null ? List.of() : List.copyOf(domainIds), null, approvalGateEnabled);
    }

    /**
     * 返回结束后的运行记录。
     *
     * @param finishedAt       结束时间
     * @param flags            处理过的标记标识
     * @param knowledge        更新过的知识标识
     * @param runStatus        运行状态
     * @return 已结束的运行记录
     */
    public CuratorRun finished(Instant finishedAt, List<String> flags,
                               List<String> knowledge, RunStatus runStatus) {
        return new CuratorRun(id, startedAt, finishedAt,
                flags == null ? List.of() : List.copyOf(flags),
                knowledge == null ? List.of() : List.copyOf(knowledge),
                domainIds, runStatus, approvalGateEnabled);
    }

    /**
     * 判断本次运行是否绕过了人工审核。
     *
     * <p>闸门关闭时写入的知识未经人工审核 —— 这个事实必须能被事后追溯，
     * 否则无法回答「这条错知识是怎么进来的」。
     *
     * @return 是否未经人工审核
     */
    public boolean bypassedApproval() {
        return approvalGateEnabled != null && !approvalGateEnabled;
    }
}
