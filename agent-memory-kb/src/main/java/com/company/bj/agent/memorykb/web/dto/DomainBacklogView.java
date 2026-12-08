package com.company.bj.agent.memorykb.web.dto;

import com.company.bj.agent.memorykb.factory.observability.MultiDomainGovernanceView;
import java.util.List;

/**
 * 按业务域分组的缺口积压视图。
 *
 * @param domainId    业务域标识
 * @param pendingCount 该域的待处理标记数
 * @param staleCount  其中已超时（老化）的标记数
 */
public record DomainBacklogView(String domainId, int pendingCount, int staleCount) {

    /**
     * 转换为视图。
     *
     * @param backlog 积压数据
     * @return 视图
     */
    public static DomainBacklogView of(MultiDomainGovernanceView.DomainBacklog backlog) {
        return new DomainBacklogView(backlog.domainId(), backlog.pendingCount(), backlog.staleCount());
    }

    /**
     * 批量转换。
     *
     * @param backlogs 积压数据列表
     * @return 视图列表
     */
    public static List<DomainBacklogView> of(List<MultiDomainGovernanceView.DomainBacklog> backlogs) {
        return backlogs.stream().map(DomainBacklogView::of).toList();
    }
}
