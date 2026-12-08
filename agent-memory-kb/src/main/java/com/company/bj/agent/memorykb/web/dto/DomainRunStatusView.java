package com.company.bj.agent.memorykb.web.dto;

import com.company.bj.agent.memorykb.factory.observability.MultiDomainGovernanceView;
import java.time.Instant;

/**
 * 按业务域分组的策展运行状态视图。
 *
 * @param domainId      业务域标识
 * @param hasRun        该域是否有过策展运行记录
 * @param runId         最近一次运行标识，从未运行时为空
 * @param startedAt     最近一次开始时间，从未运行时为空
 * @param finishedAt    最近一次结束时间，未结束时为空
 * @param status        最近一次运行状态，从未运行时为空
 * @param failureReason 失败或异常原因；无异常时为空
 */
public record DomainRunStatusView(String domainId, boolean hasRun, String runId,
                                   Instant startedAt, Instant finishedAt,
                                   String status, String failureReason) {

    /**
     * 转换为视图。
     *
     * @param runStatus 运行状态
     * @return 视图
     */
    public static DomainRunStatusView of(MultiDomainGovernanceView.DomainRunStatus runStatus) {
        return new DomainRunStatusView(runStatus.domainId(), runStatus.hasRun(),
                runStatus.runId(), runStatus.startedAt(), runStatus.finishedAt(),
                runStatus.status(), runStatus.failureReason());
    }
}
