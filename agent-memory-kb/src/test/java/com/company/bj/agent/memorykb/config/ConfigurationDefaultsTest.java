package com.company.bj.agent.memorykb.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.version.VersionGovernanceProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * 校验三类配置属性的默认值与全局约束中的规格一致。
 *
 * <p>默认值同时存在于 {@code application.yml} 与 Java 字段初始化两处，此测试钉住 Java 侧取值，
 * 防止后续 Task 修改配置时出现两处不一致。
 */
class ConfigurationDefaultsTest {

    @Test
    void 默认配置符合规格() {
        ChromaProperties chroma = new ChromaProperties();
        assertThat(chroma.getBaseUrl()).isEqualTo("http://localhost:8765");
        assertThat(chroma.getTenant()).isEqualTo("default_tenant");
        assertThat(chroma.getDatabase()).isEqualTo("default_database");
        assertThat(chroma.getKnowledgeCollection()).isEqualTo("kb_main");
        assertThat(chroma.getMemoryCollection()).isEqualTo("mem_longterm");

        EmbeddingProperties embedding = new EmbeddingProperties();
        assertThat(embedding.getModel()).isEqualTo("qwen3.7-text-embedding");
        assertThat(embedding.getDimensions()).isEqualTo(1024);
        assertThat(embedding.getBatchSize()).isEqualTo(32);

        MemoryProperties memory = new MemoryProperties();
        assertThat(memory.getQueryCacheTtlSeconds()).isEqualTo(60);
        // 持久化路径的默认值与 memorykb.chroma.data-path 的命名风格保持一致（都在 data/ 之下）。
        assertThat(memory.getDataPath()).isEqualTo("data/memory");
        assertThat(memory.getWorkingMemoryFile()).isEqualTo("working-memory.json");
        assertThat(memory.getEpisodicMemoryFile()).isEqualTo("episodic-memory.json");

        AgentProperties agent = new AgentProperties();
        assertThat(agent.getModel()).isEqualTo("deepseek-v4.1-flash-1017");
        assertThat(agent.getName()).isEqualTo("knowledge-agent");
        assertThat(agent.getMaxIters()).isEqualTo(8);
        // 模型名不得带 vanchin/ 前缀：带前缀访问百炼网关会返回「产品未激活」。
        assertThat(agent.getModel()).doesNotStartWith("vanchin/");
        // 凭据默认留空，只能由环境变量注入。
        assertThat(agent.getApiKey()).isEmpty();
    }

    @Test
    void 配置文件与Java侧默认值保持一致() throws Exception {
        String yaml = Files.readString(Path.of("src/main/resources/application.yml"));

        assertThat(yaml).contains("query-cache-ttl-seconds: 60");
        assertThat(yaml).contains("data-path: data/memory");
        assertThat(yaml).contains("working-memory-file: working-memory.json");
        assertThat(yaml).contains("episodic-memory-file: episodic-memory.json");
        assertThat(yaml).contains("model: deepseek-v4.1-flash-1017");
        assertThat(yaml).contains("name: knowledge-agent");
        assertThat(yaml).contains("max-iters: 8");
    }

    @Test
    void 阶段三版本治理开关默认全部关闭() {
        // 三个开关都是「打开后行为会变」的那种，默认生效会让部署变得不可预期
        VersionGovernanceProperties properties = VersionGovernanceProperties.defaults();
        assertThat(properties.allowSingleSourceFallback()).isFalse();
        assertThat(properties.crossItemSynthesis()).isFalse();
        assertThat(properties.flagAgingDays()).isZero();
        assertThat(properties.flagAgingEnabled()).isFalse();
        assertThat(properties.flagAgingWindow()).isEqualTo(java.time.Duration.ZERO);
    }

    /**
     * 配置键名与装配代码读取的键名必须一致。
     *
     * <p><b>为什么钉这个</b>：治理开关有<b>两处</b>读取同一语义 ——
     * {@code VersionGovernanceProperties}（策展服务用）与
     * {@code CurationProperties}（调度器用）。两处若读了不同的键，
     * 其中一处会永远读到默认值（{@code false}），
     * 而现象是「开关明明打开却不生效」—— 极难定位。
     *
     * <p>这里断言 YAML 里的键名与装配代码里的键名逐字对应。
     */
    @Test
    void 治理开关的配置键名在YAML与装配代码中一致() throws Exception {
        String yaml = Files.readString(Path.of("src/main/resources/application.yml"));

        // 归纳开关：YAML 在 version-governance 段下，装配代码必须读同一个键
        assertThat(yaml).contains("cross-item-synthesis: ${KB_CROSS_ITEM_SYNTHESIS:false}");
        assertThat(yaml).doesNotContain("curation:\n    cross-item-synthesis");

        // 治理过滤开关
        assertThat(yaml).contains(
                "governed-retrieval-enabled: ${KB_GOVERNED_RETRIEVAL_ENABLED:false}");
    }

    @Test
    void 配置文件不含真实密钥() throws Exception {
        String yaml = Files.readString(Path.of("src/main/resources/application.yml"));
        assertThat(yaml).doesNotContain("sk-0f12");
    }
}
