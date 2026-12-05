package com.company.bj.agent.memorykb.factory.curator;

import java.util.List;
import java.util.Optional;

/**
 * 策展运行记录仓储端口。
 */
public interface CuratorRunRepository {

    /**
     * 保存一条运行记录。
     *
     * @param run 运行记录
     */
    void save(CuratorRun run);

    /**
     * 按标识查询运行记录。
     *
     * @param id 运行标识
     * @return 运行记录，不存在时为空
     */
    Optional<CuratorRun> findById(String id);

    /**
     * 列出全部运行记录。
     *
     * @return 运行记录列表
     */
    List<CuratorRun> findAll();
}
