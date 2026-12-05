package com.company.bj.agent.memorykb.factory.trace;

/**
 * 一次工具调用的记录。
 *
 * <p>轨迹要能还原「哪一步开始跑偏」，所以必须记工具名、参数、结果与顺序。
 * 只记工具名与结果摘要（降级路径）时，仍保留顺序 —— 顺序本身就是关键信息。
 *
 * @param toolName 工具名
 * @param params   调用参数，可为 {@code null}（降级路径拿不到参数）
 * @param result   调用结果摘要，可为 {@code null}
 */
public record TraceStep(String toolName, String params, String result) {

    /**
     * 构造一个只记工具名与结果摘要的降级步骤。
     *
     * @param toolName 工具名
     * @param result   结果摘要
     * @return 步骤
     */
    public static TraceStep degraded(String toolName, String result) {
        return new TraceStep(toolName, null, result);
    }
}
