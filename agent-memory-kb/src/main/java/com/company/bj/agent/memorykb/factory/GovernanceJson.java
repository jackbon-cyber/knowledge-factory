package com.company.bj.agent.memorykb.factory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 治理层的 JSON 序列化辅助。
 *
 * <p><b>为什么要自己处理 java.time 类型</b>：治理数据大量使用
 * {@link java.time.Instant}（生效时间、上报时间、引用时间），
 * 而 Jackson 默认<b>不支持</b> java.time 类型 —— 直接序列化会抛
 * {@code InvalidDefinitionException}。
 *
 * <p><b>为什么不复用注入的 mapper</b>：Spring Boot 自动配置的
 * {@code ObjectMapper} 虽已带 {@code JavaTimeModule}，但仓储层不假设
 * 注入进来的 mapper 一定是那个 —— 单元测试里用 {@code new ObjectMapper()}
 * 是常态。更关键的是，<b>不能靠「试写一次」来探测是否已注册</b>：
 * 探测失败会把「找不到 Instant 序列化器」这一结论缓存进 mapper，
 * 之后再注册模块也不生效 —— 缓存不会被自动清掉。
 * 因此这里无条件注册模块，靠 Jackson 的
 * {@code MapperFeature.IGNORE_DUPLICATE_MODULE_REGISTRATIONS} 保证幂等。
 */
public final class GovernanceJson {

    /** 工具类，禁止实例化。 */
    private GovernanceJson() {
    }

    /**
     * 构造一个专用于治理数据持久化的 mapper。
     *
     * <p>与业务侧的 mapper 分开：治理数据要的是稳定可预期的存储格式，
     * 不受业务侧 Jackson 配置变动的影响。
     *
     * @return 配好时间类型支持的 mapper
     */
    public static ObjectMapper newMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        // 时间以 ISO-8601 字符串落库，而不是时间戳数字 ——
        // 数字形式在跨时区、跨版本读取时容易产生歧义。
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    /**
     * 确保给定 mapper 支持 java.time 类型。
     *
     * @param mapper JSON 序列化器
     * @return 传入的 mapper，便于链式调用
     */
    public static ObjectMapper withJavaTime(ObjectMapper mapper) {
        if (mapper == null) {
            throw new IllegalArgumentException("mapper must not be null");
        }
        // 无条件注册：重复注册由 Jackson 的 IGNORE_DUPLICATE_MODULE_REGISTRATIONS 处理。
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }
}
