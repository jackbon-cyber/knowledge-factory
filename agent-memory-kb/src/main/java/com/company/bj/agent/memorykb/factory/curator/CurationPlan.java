package com.company.bj.agent.memorykb.factory.curator;

import com.company.bj.agent.memorykb.factory.flag.FlagStatus;
import com.company.bj.agent.memorykb.factory.flag.IssueType;
import com.company.bj.agent.memorykb.factory.flag.KnowledgeFlag;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.util.List;

/**
 * 策展方案：一条标记该怎么修的结论。
 *
 * @param flag        待处理的标记
 * @param title       拟写入的知识标题
 * @param content     拟写入的知识正文
 * @param itemType    拟写入的知识类型
 * @param sourceRefs  溯源引用
 * @param traceInsight 从运行轨迹里读到的使用习惯摘要，可为 {@code null}
 */
public record CurationPlan(KnowledgeFlag flag, String title, String content,
                           com.company.bj.agent.memorykb.factory.item.ItemType itemType,
                           List<SourceRef> sourceRefs, String traceInsight) {

    /**
     * 构造一个策展方案。
     *
     * @param flag        待处理的标记
     * @param title       知识标题
     * @param content     知识正文
     * @param itemType    知识类型
     * @param sourceRefs  溯源引用
     * @param traceInsight 轨迹洞察摘要，可为 {@code null}
     * @return 策展方案
     * @throws IllegalArgumentException 标题或正文为空时抛出
     */
    public static CurationPlan of(KnowledgeFlag flag, String title, String content,
                                  com.company.bj.agent.memorykb.factory.item.ItemType itemType,
                                  List<SourceRef> sourceRefs, String traceInsight) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("curation title must not be blank");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("curation content must not be blank");
        }
        return new CurationPlan(flag, title, content, itemType,
                sourceRefs == null ? List.of() : List.copyOf(sourceRefs), traceInsight);
    }

    /**
     * 该方案要新建知识还是改现有知识。
     *
     * <p>标记类型决定分流路径 —— 「缺失」要新建，「错误」是改现有条目。
     * 这是区分两种 issue_type 的全部意义。
     *
     * @return 是否为新建
     */
    public boolean createsNewItem() {
        return flag.issueType() == IssueType.MISSING;
    }

    /**
     * 该方案是否可被执行。
     *
     * <p>没有权威信源就不可执行 —— 「先改了再说」正是错误自我强化的起点。
     *
     * @return 是否具备执行条件
     */
    public boolean executable() {
        return !sourceRefs.isEmpty() && hasAuthoritativeSource();
    }

    /**
     * 是否含权威信源。
     *
     * @return 是否含权威信源
     */
    private boolean hasAuthoritativeSource() {
        for (SourceRef ref : sourceRefs) {
            if (ref.authority() == com.company.bj.agent.memorykb.factory.provenance.SourceAuthority.AUTHORITATIVE) {
                return true;
            }
        }
        return false;
    }

    /**
     * 标记是否可被本次策展消费。
     *
     * @return 是否为待处理状态
     */
    public boolean flagIsPending() {
        return flag.status() == FlagStatus.PENDING;
    }
}
