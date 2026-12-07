package com.company.bj.agent.memorykb.web.dto;

import java.util.List;

/**
 * 一致性巡检的展示体。
 *
 * <p><b>「无法检查」与「已确认无脱节」在结构上就是两回事</b>：
 * 前者 {@code vectorStoreAvailable} 为 {@code false}，
 * 后者 {@code confirmedConsistent} 为 {@code true}。
 * 把两者压进同一个布尔字段，是巡检工具最容易被误用的地方。
 *
 * @param vectorStoreAvailable   向量库是否可用 —— false 表示本次未得出脱节结论
 * @param relationalCount        关系库侧文档标识数量
 * @param vectorCount            向量库侧文档标识数量
 * @param missingInVectorStore   关系库有、向量库无的文档标识
 * @param missingInRelationalStore 向量库有、关系库无的文档标识
 * @param confirmedConsistent    是否已确认无脱节
 */
public record ConsistencyReportView(
        boolean vectorStoreAvailable,
        int relationalCount,
        int vectorCount,
        List<String> missingInVectorStore,
        List<String> missingInRelationalStore,
        boolean confirmedConsistent) {

    /**
     * 把巡检报告转成展示体。
     *
     * @param report 巡检报告
     * @return 展示体
     */
    public static ConsistencyReportView of(
            com.company.bj.agent.memorykb.factory.consistency.ConsistencyReport report) {
        return new ConsistencyReportView(report.vectorStoreAvailable(),
                report.relationalCount(), report.vectorCount(),
                report.missingInVectorStore(), report.missingInRelationalStore(),
                report.confirmedConsistent());
    }
}
