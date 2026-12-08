import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import DomainSwitch from '../components/DomainSwitch.vue'
import { DEFAULT_DOMAIN_ID } from '../api/types'

/**
 * 业务域切换器的测试。
 *
 * <p>重点钉住两件事：
 * <ul>
 *   <li><b>缺省域永远在选项里且排第一</b> —— 缺省域是「没分域」的那一档，
 *       不是「全部」，必须显式可见；</li>
 *   <li><b>切换时把选中的域标识抛给父组件</b> —— 域变了旧命中必须失效。</li>
 * </ul>
 */
describe('DomainSwitch', () => {
  it('缺省域始终作为第一个选项出现', () => {
    const wrapper = mount(DomainSwitch, { props: { domainId: 'sales' } })

    const options = wrapper.findAll('option').map((option) => option.attributes('value'))
    expect(options[0]).toBe(DEFAULT_DOMAIN_ID)
  })

  it('传入的域清单去重且缺省域不重复出现', () => {
    const wrapper = mount(DomainSwitch, {
      props: { domainId: 'sales', domains: ['sales', 'finance', 'sales', DEFAULT_DOMAIN_ID] },
    })

    const options = wrapper.findAll('option').map((option) => option.attributes('value'))
    expect(options).toEqual([DEFAULT_DOMAIN_ID, 'sales', 'finance'])
  })

  it('切换时把选中的域标识抛给父组件', async () => {
    const wrapper = mount(DomainSwitch, {
      props: { domainId: DEFAULT_DOMAIN_ID, domains: ['sales', 'finance'] },
    })

    await wrapper.get('select').setValue('finance')

    expect(wrapper.emitted('change')?.[0]).toEqual(['finance'])
  })

  it('下拉框的当前值与传入的域一致', () => {
    const wrapper = mount(DomainSwitch, {
      props: { domainId: 'sales', domains: ['sales', 'finance'] },
    })

    expect((wrapper.get('select').element as HTMLSelectElement).value).toBe('sales')
  })
})
