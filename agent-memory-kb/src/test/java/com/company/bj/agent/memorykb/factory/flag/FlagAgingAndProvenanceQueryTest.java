package com.company.bj.agent.memorykb.factory.flag;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.ItemType;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.provenance.ProvenanceQueryService;
import com.company.bj.agent.memorykb.factory.provenance.SourceAuthority;
import com.company.bj.agent.memorykb.factory.provenance.SourceRef;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 老化标记清理与溯源查询的测试。
 *
 * <p>两者放在一起，因为它们都是「治理元数据的查询与状态维护」，
 * 且都用同一套 H2 内存库搭台。
 */
class FlagAgingAndProvenanceQueryTest {

    /** 标记仓储。 */
    private KnowledgeFlagRepository flags;

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /** 溯源查询服务。 */
    private ProvenanceQueryService provenanceQuery;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:aging;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_flag");
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("""
            CREATE TABLE kb_flag (
                id VARCHAR(36) PRIMARY KEY, agent_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                trace_id VARCHAR(36), issue_type VARCHAR(16) NOT NULL,
                description TEXT NOT NULL, suggestion TEXT, status VARCHAR(16) NOT NULL,
                created_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
            CREATE TABLE kb_knowledge_item (
                id VARCHAR(36) PRIMARY KEY, document_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                type VARCHAR(16) NOT NULL, title VARCHAR(256) NOT NULL, version INT NOT NULL,
                effective_from TIMESTAMP NOT NULL, status VARCHAR(16) NOT NULL,
                source_refs CLOB, updated_at TIMESTAMP NOT NULL)""");
        flags = new JdbcKnowledgeFlagRepository(dataSource);
        items = new JdbcKnowledgeItemRepository(dataSource, GovernanceJson.newMapper());
        provenanceQuery = new ProvenanceQueryService(items);
    }

    /**
     * 构造一条标记。
     *
     * @param id        标记标识
     * @param createdAt 上报时间
     * @return 标记
     */
    private KnowledgeFlag flag(String id, Instant createdAt) {
        return KnowledgeFlag.pending(id, "business-agent", null, IssueType.MISSING,
                "营收口径有问题", null, createdAt);
    }

    /**
     * 老化的标记被置为已失效，原始内容保留。
     */
    @Test
    @DisplayName("老化标记被置为已失效且原始内容保留")
    void agedFlagBecomesStaleAndContentIsPreserved() {
        Instant old = Instant.parse("2026-01-01T00:00:00Z");
        flags.save(flag("f1", old));

        FlagAgingService service = new FlagAgingService(flags, Duration.ofDays(30));
        FlagAgingService.AgingResult result =
                service.cleanAged(Instant.parse("2026-12-06T00:00:00Z"));

        assertThat(result.count()).isEqualTo(1);
        KnowledgeFlag reloaded = flags.findById("f1").orElseThrow();
        assertThat(reloaded.status()).isEqualTo(FlagStatus.STALE);
        // 原始内容与时间保留 —— 删除会让审计线索消失
        assertThat(reloaded.description()).isEqualTo("营收口径有问题");
        assertThat(reloaded.createdAt()).isEqualTo(old);
    }

    /**
     * 未达阈值的标记不受影响。
     */
    @Test
    @DisplayName("未达阈值的标记状态保持不变")
    void freshFlagIsNotCleaned() {
        Instant recent = Instant.parse("2026-12-05T00:00:00Z");
        flags.save(flag("f1", recent));

        FlagAgingService service = new FlagAgingService(flags, Duration.ofDays(30));
        FlagAgingService.AgingResult result =
                service.cleanAged(Instant.parse("2026-12-06T00:00:00Z"));

        assertThat(result.count()).isZero();
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 阈值为零时不启用清理。
     */
    @Test
    @DisplayName("阈值未配置时不执行清理")
    void zeroWindowDisablesAging() {
        flags.save(flag("f1", Instant.parse("2026-01-01T00:00:00Z")));

        FlagAgingService service = new FlagAgingService(flags, Duration.ZERO);
        FlagAgingService.AgingResult result =
                service.cleanAged(Instant.parse("2026-12-06T00:00:00Z"));

        assertThat(result.count()).isZero();
        assertThat(flags.findById("f1").orElseThrow().status()).isEqualTo(FlagStatus.PENDING);
    }

    /**
     * 已失效标记不参与策展输入。
     */
    @Test
    @DisplayName("已失效标记不参与策展输入")
    void staleFlagsAreExcludedFromPendingQuery() {
        flags.save(flag("f1", Instant.parse("2026-01-01T00:00:00Z")));
        FlagAgingService service = new FlagAgingService(flags, Duration.ofDays(30));
        service.cleanAged(Instant.parse("2026-12-06T00:00:00Z"));

        assertThat(flags.findByStatus(FlagStatus.PENDING)).isEmpty();
        assertThat(flags.findByStatus(FlagStatus.STALE)).hasSize(1);
    }

    /**
     * 已失效状态可被解析，非法状态仍抛异常。
     */
    @Test
    @DisplayName("已失效状态可被解析且非法取值仍被拒绝")
    void staleStatusParsesAndInvalidValueIsRejected() {
        assertThat(FlagStatus.parse("STALE")).isEqualTo(FlagStatus.STALE);
        assertThat(FlagStatus.parse("stale")).isEqualTo(FlagStatus.STALE);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> FlagStatus.parse("WHATEVER"));
    }

    /**
     * 有溯源的条目能反查出处。
     */
    @Test
    @DisplayName("有溯源的条目可反查信源位置与引用时间")
    void itemWithProvenanceCanBeLookedUp() {
        Instant cited = Instant.parse("2026-12-01T00:00:00Z");
        List<SourceRef> refs = List.of(SourceRef.of("policy-2026", "第 3 节 第 2 段",
                SourceAuthority.AUTHORITATIVE, cited));
        items.save(new KnowledgeItem("i1", "kf-doc-1", ItemType.DOMAIN, "营收口径",
                1, cited, ItemStatus.ACTIVE,
                refs, cited));

        ProvenanceQueryService.ProvenanceLookup lookup = provenanceQuery.lookupByItemId("i1");

        assertThat(lookup.itemFound()).isTrue();
        assertThat(lookup.hasProvenance()).isTrue();
        assertThat(lookup.sourceRefs()).hasSize(1);
        assertThat(lookup.sourceRefs().get(0).location()).isEqualTo("第 3 节 第 2 段");
        assertThat(lookup.sourceRefs().get(0).citedAt()).isEqualTo(cited);
    }

    /**
     * 缺溯源的条目给出可区分的说明 —— 不与「条目不存在」混淆。
     */
    @Test
    @DisplayName("缺溯源的条目与不存在的条目给出不同说明")
    void missingProvenanceIsDistinguishableFromMissingItem() {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        items.save(new KnowledgeItem("i1", "kf-doc-1", ItemType.DOMAIN, "营收口径",
                1, now, ItemStatus.ACTIVE,
                List.of(), now));

        ProvenanceQueryService.ProvenanceLookup withoutRefs =
                provenanceQuery.lookupByItemId("i1");
        ProvenanceQueryService.ProvenanceLookup notFound =
                provenanceQuery.lookupByItemId("nope");

        assertThat(withoutRefs.itemFound()).isTrue();
        assertThat(withoutRefs.hasProvenance()).isFalse();
        assertThat(withoutRefs.describe()).contains("没有携带溯源引用");

        assertThat(notFound.itemFound()).isFalse();
        assertThat(notFound.describe()).contains("不存在");
    }
}
