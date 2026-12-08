<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { explain } from '../api/client'
import { getDomainRunStatus, listDomainBacklog } from '../api/knowledge'
import type { DomainBacklog, DomainRunStatus } from '../api/types'

/**
 * 多业务域治理观测视图。
 *
 * <p>展示两件事：
 * <ul>
 *   <li><b>按域的缺口积压</b> —— 哪个域的缺口在堆积；</li>
 *   <li><b>按域的策展运行状态</b> —— 哪个域最近被策展过、有没有失败。</li>
 * </ul>
 *
 * <p><b>为什么必须有这个视图</b>：多域接入后，全库一个数字答不上问题 ——
 * 一个域正常、另一个域积压三千条，总数三千看不出问题出在哪。
 */
const backlogs = ref<DomainBacklog[]>([])

/** 各域的策展运行状态：域标识 → 状态。 */
const runStatuses = ref<Record<string, DomainRunStatus>>({})

/** 加载失败的错误说明。 */
const errorMessage = ref('')

/** 是否正在加载。 */
const loading = ref(false)

/**
 * 拉取多域治理数据。
 *
 * <p><b>单个域的运行状态拉取失败不阻断整体</b>：
 * 积压视图仍然有用，不能因为一个域没跑过策展就整页报错。
 */
async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    backlogs.value = await listDomainBacklog()
    const entries = await Promise.all(
      backlogs.value.map(async (backlog) => {
        try {
          const status = await getDomainRunStatus(backlog.domainId)
          return [backlog.domainId, status] as const
        } catch {
          // 单域失败时给一个可区分的占位，不让整页失败
          return [
            backlog.domainId,
            {
              domainId: backlog.domainId,
              hasRun: false,
              runId: null,
              startedAt: null,
              finishedAt: null,
              status: null,
              failureReason: '运行状态不可用',
            } satisfies DomainRunStatus,
          ] as const
        }
      }),
    )
    runStatuses.value = Object.fromEntries(entries)
  } catch (error) {
    errorMessage.value = explain(error)
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="governance-panel">
    <div class="panel-head">
      <h3 class="section-title">多域治理</h3>
      <button class="btn btn-sm" type="button" :disabled="loading" @click="load">
        {{ loading ? '刷新中…' : '刷新' }}
      </button>
    </div>

    <p v-if="errorMessage" class="panel-error">{{ errorMessage }}</p>

    <table v-if="backlogs.length" class="governance-table">
      <thead>
        <tr>
          <th>业务域</th>
          <th>待处理缺口</th>
          <th>其中已超时</th>
          <th>最近策展</th>
          <th>状态</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="backlog in backlogs" :key="backlog.domainId">
          <td class="mono">{{ backlog.domainId }}</td>
          <td>{{ backlog.pendingCount }}</td>
          <td :class="{ 'is-signal': backlog.staleCount > 0 }">{{ backlog.staleCount }}</td>
          <td class="mono">
            {{ runStatuses[backlog.domainId]?.hasRun ? '已运行' : '从未策展' }}
          </td>
          <td>
            <span v-if="runStatuses[backlog.domainId]?.failureReason" class="cell-note">
              {{ runStatuses[backlog.domainId]?.failureReason }}
            </span>
            <span v-else class="mono">{{ runStatuses[backlog.domainId]?.status ?? '—' }}</span>
          </td>
        </tr>
      </tbody>
    </table>

    <p v-else-if="!loading && !errorMessage" class="panel-empty">暂无业务域数据。</p>
  </section>
</template>

<style scoped>
.governance-panel {
  background: var(--panel);
  border: 1px solid var(--edge-soft);
  border-radius: var(--radius);
  padding: 16px;
}

.panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.governance-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}

.governance-table th,
.governance-table td {
  text-align: left;
  padding: 6px 8px;
  border-bottom: 1px solid var(--edge-soft);
}

.governance-table th {
  color: var(--ink-faint);
  font-weight: 500;
}

.cell-note {
  color: var(--alert);
}

.panel-error {
  margin: 0 0 10px;
  font-size: 12px;
  color: var(--alert);
}

.panel-empty {
  margin: 0;
  font-size: 12px;
  color: var(--ink-faint);
}
</style>
