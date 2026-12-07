package com.company.bj.agent.memorykb.factory.consistency;

import java.util.List;

/**
 * 一致性巡检报告。
 *
 * <p><b>「无法检查」与「已确认无脱节」必须显式区分</b> —— 这是本报告最重要的设计。
 * 把「向量库连不上」报成「没有脱节」，会让运维误以为系统健康，
 * 而实际上有一整类问题被完全掩盖了。两者混同是巡检工具最危险的缺陷。
 *
 * @param relationalCount          关系库侧的文档标识数量
 * @param vectorCount              向量库侧的文档标识数量
 * @param missingInVectorStore     关系库有、向量库无的文档标识
 * @param missingInRelationalStore 向量库有、关系库无的文档标识
 * @param vectorStoreAvailable     向量库是否可用（false 表示无法检查）
 */
public record ConsistencyReport(int relationalCount, int vectorCount,
                                List<String> missingInVectorStore,
                                List<String> missingInRelationalStore,
                                boolean vectorStoreAvailable) {

    /**
     * 构造巡检完成的结果。
     *
     * @param relationalCount          关系库侧的文档标识数量
     * @param vectorCount              向量库侧的文档标识数量
     * @param missingInVectorStore     关系库有、向量库无的文档标识
     * @param missingInRelationalStore 向量库有、关系库无的文档标识
     * @return 巡检结果
     */
    public static ConsistencyReport audited(int relationalCount, int vectorCount,
                                            List<String> missingInVectorStore,
                                            List<String> missingInRelationalStore) {
        return new ConsistencyReport(relationalCount, vectorCount,
                List.copyOf(missingInVectorStore), List.copyOf(missingInRelationalStore), true);
    }

    /**
     * 构造「向量库不可用、无法检查」的结果。
     *
     * @param relationalCount 关系库侧的文档标识数量
     * @return 巡检结果
     */
    public static ConsistencyReport vectorStoreUnavailable(int relationalCount) {
        return new ConsistencyReport(relationalCount, 0, List.of(), List.of(), false);
    }

    /**
     * 脱节总数。
     *
     * @return 脱节数量
     */
    public int divergenceCount() {
        return missingInVectorStore.size() + missingInRelationalStore.size();
    }

    /**
     * 是否已确认无脱节。
     *
     * <p><b>向量库不可用时返回 {@code false}</b> —— 此时「没有脱节」是未知的，
     * 不能当成「已确认无脱节」。
     *
     * @return 是否已确认无脱节
     */
    public boolean confirmedConsistent() {
        return vectorStoreAvailable && divergenceCount() == 0;
    }

    /**
     * 导出为可读报告。
     *
     * <p><b>不含向量内容与知识正文</b> —— 巡检只需要说明「哪些文档脱节了」，
     * 不该把知识内容搬进报告。报告会被贴到工单、聊天群里。
     *
     * @return 报告文本
     */
    public String toReport() {
        if (!vectorStoreAvailable) {
            return "一致性巡检报告\n"
                    + "状态：无法检查 —— 向量库不可用（关系库侧共 " + relationalCount + " 条文档标识）。\n"
                    + "说明：本次未得出脱节结论，不等于「无脱节」。请先恢复向量库连接后重新巡检。";
        }
        StringBuilder builder = new StringBuilder();
        builder.append("一致性巡检报告\n");
        builder.append("关系库文档标识数：").append(relationalCount).append('\n');
        builder.append("向量库文档标识数：").append(vectorCount).append('\n');
        builder.append("脱节总数：").append(divergenceCount()).append('\n');
        builder.append("关系库有、向量库无：").append(missingInVectorStore.size()).append('\n');
        for (String documentId : missingInVectorStore) {
            builder.append("  - ").append(documentId).append('\n');
        }
        builder.append("向量库有、关系库无：").append(missingInRelationalStore.size()).append('\n');
        for (String documentId : missingInRelationalStore) {
            builder.append("  - ").append(documentId).append('\n');
        }
        builder.append(confirmedConsistent() ? "结论：已确认无脱节。" : "结论：存在脱节，需处理。");
        return builder.toString();
    }
}
