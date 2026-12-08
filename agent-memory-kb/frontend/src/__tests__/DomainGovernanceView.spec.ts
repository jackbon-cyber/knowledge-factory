import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import DomainGovernanceView from '../components/DomainGovernanceView.vue'

/**
 * 多域治理观测视图的测试。
 *
 * <p>重点钉住两件事：
 * <ul>
 *   <li><b>无积压的域也要出现</b> —— 只列出有积压的域，
 *       「有没有域被漏掉了」就无从判断；</li>
 *   <li><b>单个域的运行状态拉取失败不阻断整页</b> ——
 *       积压视图仍然有用，不能因为一个域没跑过策展就整页报错。</li>
 * </ul>
 */

/**
 * 构造一个 JSON 响应的工厂。
 *
 * @param payload 响应体
 * @param status  HTTP 状态码
 */
function jsonResponse(payload: unknown, status = 200): () => Response {
  return () =>
    new Response(JSON.stringify(payload), {
      status,
      headers: { 'Content-Type': 'application/json' },
    })
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('DomainGovernanceView', () => {
  it('展示各域的缺口积压与策展运行状态', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = String(input)
      if (url.includes('/domains/backlog')) {
        return jsonResponse([
          { domainId: 'default', pendingCount: 0, staleCount: 0 },
          { domainId: 'sales', pendingCount: 3, staleCount: 1 },
        ])()
      }
      return jsonResponse({
        domainId: 'sales',
        hasRun: true,
        runId: 'run-1',
        startedAt: '2026-12-08T10:00:00Z',
        finishedAt: '2026-12-08T10:00:05Z',
        status: 'SUCCESS',
        failureReason: null,
      })()
    })

    const wrapper = mount(DomainGovernanceView)
    await vi.waitFor(() => {
      expect(wrapper.text()).toContain('sales')
    })

    // 无积压的缺省域也出现
    expect(wrapper.text()).toContain('default')
    // sales 有 3 条待处理、1 条超时
    const row = wrapper.findAll('tr').find((item) => item.text().includes('sales'))
    expect(row?.text()).toContain('3')
    expect(row?.text()).toContain('1')
  })

  it('从未策展过的域显示为可区分的状态', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = String(input)
      if (url.includes('/domains/backlog')) {
        return jsonResponse([{ domainId: 'finance', pendingCount: 0, staleCount: 0 }])()
      }
      return jsonResponse({
        domainId: 'finance',
        hasRun: false,
        runId: null,
        startedAt: null,
        finishedAt: null,
        status: null,
        failureReason: '尚无运行记录',
      })()
    })

    const wrapper = mount(DomainGovernanceView)
    await vi.waitFor(() => {
      expect(wrapper.text()).toContain('从未策展')
    })
    expect(wrapper.text()).toContain('尚无运行记录')
  })

  it('单个域的运行状态拉取失败不阻断整页', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = String(input)
      if (url.includes('/domains/backlog')) {
        return jsonResponse([{ domainId: 'sales', pendingCount: 1, staleCount: 0 }])()
      }
      return jsonResponse({ error: 'INTERNAL_ERROR', message: 'boom' }, 500)()
    })

    const wrapper = mount(DomainGovernanceView)
    await vi.waitFor(() => {
      expect(wrapper.text()).toContain('sales')
    })

    // 页面没有整体报错，且该域显示为不可用
    expect(wrapper.text()).not.toContain('服务端异常')
    expect(wrapper.text()).toContain('运行状态不可用')
  })

  it('积压视图拉取失败时展示错误', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(
      jsonResponse({ error: 'INTERNAL_ERROR', message: 'boom', path: '/x' }, 500),
    )

    const wrapper = mount(DomainGovernanceView)
    await vi.waitFor(() => {
      expect(wrapper.text()).toContain('服务端异常')
    })
  })
})
