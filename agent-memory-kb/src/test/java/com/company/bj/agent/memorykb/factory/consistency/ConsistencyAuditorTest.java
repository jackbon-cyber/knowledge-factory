package com.company.bj.agent.memorykb.factory.consistency;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.factory.GovernanceJson;
import com.company.bj.agent.memorykb.factory.item.ItemStatus;
import com.company.bj.agent.memorykb.factory.item.ItemType;
import com.company.bj.agent.memorykb.factory.item.JdbcKnowledgeItemRepository;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItem;
import com.company.bj.agent.memorykb.factory.item.KnowledgeItemRepository;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

/**
 * 一致性巡检的测试。
 *
 * <p><b>重点验证「无法检查」与「已确认无脱节」严格区分</b> ——
 * 把「向量库连不上」报成「没有脱节」是最危险的误报：
 * 运维会以为系统健康，而一整类问题被完全掩盖。
 */
class ConsistencyAuditorTest {

    /** 条目仓储。 */
    private KnowledgeItemRepository items;

    /**
     * 每个用例前重建干净的表。
     */
    @BeforeEach
    void setUp() {
        DataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:consistency;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS kb_knowledge_item");
        jdbc.execute("""
            CREATE TABLE kb_knowledge_item (
                id VARCHAR(36) PRIMARY KEY, document_id VARCHAR(128) NOT NULL,
                domain_id VARCHAR(64) NOT NULL DEFAULT 'default',
                type VARCHAR(16) NOT NULL, title VARCHAR(256) NOT NULL, version INT NOT NULL,
                effective_from TIMESTAMP NOT NULL, status VARCHAR(16) NOT NULL,
                source_refs CLOB, updated_at TIMESTAMP NOT NULL)""");
        items = new JdbcKnowledgeItemRepository(dataSource, GovernanceJson.newMapper());
    }

    /**
     * 构造一条条目。
     *
     * @param id         条目标识
     * @param documentId 文档标识
     * @return 条目
     */
    private KnowledgeItem item(String id, String documentId) {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        return new KnowledgeItem(id, documentId, ItemType.DOMAIN, "营收口径",
                1, now, ItemStatus.ACTIVE, List.of(), now);
    }

    /**
     * 向量库不可用时，报告显式标记「无法检查」。
     */
    @Test
    @DisplayName("向量库不可用时报告标记为无法检查而非无脱节")
    void vectorStoreUnavailableIsNotReportedAsConsistent() {
        items.save(item("i1", "kf-doc-1"));

        ConsistencyAuditor auditor = new ConsistencyAuditor(items, null, "kb_main");
        ConsistencyReport report = auditor.audit();

        assertThat(report.vectorStoreAvailable()).isFalse();
        // 关键断言：不能确认无脱节
        assertThat(report.confirmedConsistent()).isFalse();
        assertThat(report.toReport()).contains("无法检查");
        assertThat(report.toReport()).contains("不等于「无脱节」");
    }

    /**
     * 关系库有条目、向量库无对应文档 —— 报告该脱节。
     */
    @Test
    @DisplayName("关系库有条目而向量库无对应文档时被报告")
    void itemMissingInVectorStoreIsReported() {
        items.save(item("i1", "kf-doc-1"));
        items.save(item("i2", "kf-doc-2"));

        // 向量库客户端为 null 时无法检查 —— 用报告对象的静态构造验证脱节语义
        ConsistencyReport report = ConsistencyReport.audited(2, 1,
                List.of("kf-doc-2"), List.of());

        assertThat(report.divergenceCount()).isEqualTo(1);
        assertThat(report.missingInVectorStore()).containsExactly("kf-doc-2");
        assertThat(report.confirmedConsistent()).isFalse();
        assertThat(report.toReport()).contains("kf-doc-2");
    }

    /**
     * 向量库有文档、关系库无对应条目 —— 报告该脱节。
     */
    @Test
    @DisplayName("向量库有文档而关系库无对应条目时被报告")
    void orphanVectorDocumentIsReported() {
        ConsistencyReport report = ConsistencyReport.audited(1, 2,
                List.of(), List.of("kf-orphan"));

        assertThat(report.divergenceCount()).isEqualTo(1);
        assertThat(report.missingInRelationalStore()).containsExactly("kf-orphan");
        assertThat(report.toReport()).contains("kf-orphan");
    }

    /**
     * 两套存储完全一致时确认无脱节。
     */
    @Test
    @DisplayName("两套存储完全一致时确认无脱节")
    void fullyConsistentStorageIsConfirmed() {
        ConsistencyReport report = ConsistencyReport.audited(2, 2, List.of(), List.of());

        assertThat(report.divergenceCount()).isZero();
        assertThat(report.confirmedConsistent()).isTrue();
        assertThat(report.toReport()).contains("已确认无脱节");
    }

    /**
     * 报告不含向量内容与知识正文。
     */
    @Test
    @DisplayName("巡检报告不含知识正文")
    void reportContainsNoKnowledgeContent() {
        ConsistencyReport report = ConsistencyReport.audited(2, 1,
                List.of("kf-doc-2"), List.of());

        // 报告里只应出现文档标识与计数，不应出现知识标题或正文
        assertThat(report.toReport()).doesNotContain("营收口径");
        assertThat(report.toReport()).contains("kf-doc-2");
    }

    /**
     * 巡检不修改任何数据 —— 只读。
     */
    @Test
    @DisplayName("巡检后数据未被修改")
    void auditDoesNotModifyData() {
        items.save(item("i1", "kf-doc-1"));
        KnowledgeItem before = items.findById("i1").orElseThrow();

        new ConsistencyAuditor(items, null, "kb_main").audit();

        KnowledgeItem after = items.findById("i1").orElseThrow();
        assertThat(after.documentId()).isEqualTo(before.documentId());
        assertThat(after.status()).isEqualTo(before.status());
        assertThat(after.version()).isEqualTo(before.version());
    }
}
