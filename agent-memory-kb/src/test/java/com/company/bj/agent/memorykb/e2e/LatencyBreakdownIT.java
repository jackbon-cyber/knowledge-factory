package com.company.bj.agent.memorykb.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.company.bj.agent.memorykb.chroma.ChromaClient;
import com.company.bj.agent.memorykb.config.ChromaProperties;
import com.company.bj.agent.memorykb.config.EmbeddingProperties;
import com.company.bj.agent.memorykb.knowledge.embed.OpenAiCompatibleEmbeddingService;
import com.company.bj.agent.memorykb.memory.CachedEmbeddingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 延迟构成诊断（<b>不是验收</b>）。
 *
 * <p>把一次检索的耗时拆成「嵌入调用」与「向量库查询」两段，
 * 用来回答一个问题：P95 超标时，瓶颈究竟在哪一段？
 *
 * <p><b>本测试不做门禁判定</b>，只打印分解数据。
 * 它的产出是<b>决策依据</b>，不是验收结论 ——
 * 验收结论由 {@code QualityEvaluationIT} 与
 * {@code EndToEndRealIT.质量门禁通过()} 给出。
 *
 * <p><b>为什么需要环境变量开关</b>：
 * 本用例同时依赖<b>真实嵌入服务</b>（需要 API Key）与<b>真实向量库</b>，
 * 两者都不在 CI 的默认供给里。
 * 没有开关时它会在 CI 上「跑起来然后失败」——
 * 报错会指向「网络不可达 / 鉴权失败」这类与本工程代码无关的原因，
 * 把真实缺陷淹没在噪音里。
 * 开关让 CI <b>明确跳过</b>（而不是误报失败），
 * 本地要跑时设 {@code E2E_IT=true} 与 {@code DASHSCOPE_API_KEY} 即可。
 */
@EnabledIfEnvironmentVariable(named = "E2E_IT", matches = "true")
// 本用例还依赖真实嵌入服务（见类注释）：
// 只开 E2E_IT 而不配 Key 时，它会在建集合之后才炸在 requireApiKey 上，
// 报错指向「没配环境变量」而不是本工程代码，正好是类注释里说要避免的噪音。
// 补上第二个开关，让「缺 Key」表现为明确跳过。
@EnabledIfEnvironmentVariable(named = "DASHSCOPE_API_KEY", matches = ".+")
class LatencyBreakdownIT {

    @Test
    void 拆解检索延迟() {
        EmbeddingProperties props = new EmbeddingProperties();
        props.setApiKey(System.getenv("DASHSCOPE_API_KEY"));

        OpenAiCompatibleEmbeddingService embedding =
            new OpenAiCompatibleEmbeddingService(props, HttpClient.newHttpClient(),
                new ObjectMapper());

        ChromaProperties chromaProps = new ChromaProperties();
        // 必须用 HTTP/1.1：JDK HttpClient 默认 HTTP/2，会对明文地址发 h2c 升级，
        // 而 Chroma 的 uvicorn 服务端不支持 h2c，直接回 400。
        ChromaClient chroma = new ChromaClient(chromaProps,
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build(),
            new ObjectMapper());

        String collectionId = chroma.createCollection(chromaProps.getKnowledgeCollection());

        // 单条嵌入调用的耗时 —— 这是冷路径上的主要候选瓶颈。
        List<Double> embedLatencies = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            long start = System.nanoTime();
            embedding.embed(List.of("旅客通关流程包含哪几个环节 " + i));
            embedLatencies.add((System.nanoTime() - start) / 1_000_000.0);
        }

        // 批量嵌入调用的耗时 —— 生产环境可一次批多条。
        long batchStart = System.nanoTime();
        embedding.embed(List.of("查询甲", "查询乙", "查询丙", "查询丁", "查询戊"));
        double batchLatency = (System.nanoTime() - batchStart) / 1_000_000.0;

        // 纯向量库查询的耗时 —— 复用同一个查询向量，不含嵌入开销。
        double[] queryVector = embedding.embed(List.of("旅客通关流程包含哪几个环节")).get(0);
        List<Double> chromaLatencies = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            long start = System.nanoTime();
            chroma.query(collectionId, queryVector, 10, null, List.of("documents", "metadatas"));
            chromaLatencies.add((System.nanoTime() - start) / 1_000_000.0);
        }

        // 带查询向量缓存的检索路径 —— 生产实际走的就是这一条。
        // 预热一次让缓存里有内容，再测第二次（命中缓存）。
        CachedEmbeddingService cached = new CachedEmbeddingService(embedding, 60);
        cached.embed("旅客通关流程包含哪几个环节");
        List<Double> cachedLatencies = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            long start = System.nanoTime();
            cached.embed("旅客通关流程包含哪几个环节 " + (i % 2 == 0 ? "" : " "));
            cachedLatencies.add((System.nanoTime() - start) / 1_000_000.0);
        }

        Collections.sort(embedLatencies);
        Collections.sort(chromaLatencies);
        Collections.sort(cachedLatencies);

        System.out.println("========== 延迟构成诊断 ==========");
        System.out.printf("嵌入调用（单条，n=5）      : 最小 %.1f ms / 中位 %.1f ms / 最大 %.1f ms%n",
            embedLatencies.get(0), embedLatencies.get(2), embedLatencies.get(4));
        System.out.printf("嵌入调用（批量 5 条）      : %.1f ms%n", batchLatency);
        System.out.printf("向量库查询（n=20，不含嵌入）: 中位 %.1f ms / 最大 %.1f ms%n",
            chromaLatencies.get(10), chromaLatencies.get(19));
        System.out.printf("查询向量缓存命中           : 中位 %.3f ms%n", cachedLatencies.get(10));
        System.out.println("==================================");

        assertThat(chromaLatencies.get(10)).isPositive();
    }
}
