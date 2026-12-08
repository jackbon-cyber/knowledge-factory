<script setup lang="ts">
import { computed } from 'vue'
import { DEFAULT_DOMAIN_ID } from '../api/types'

/**
 * 业务域切换器。
 *
 * <p><b>与租户/主体切换并列，但语义不同</b>：租户与主体切的是「记忆的作用域」，
 * 业务域切的是「知识库的治理边界」—— 域是白名单式的：
 * 选中某个域后，检索只看该域的知识，不会看到别的域的内容。
 *
 * <p><b>缺省域不是公共域</b>：它只是「没分域」的那一档，
 * 不会吸收其他域的数据。所以界面上必须把它显式呈现出来，
 * 否则使用者会以为「切到缺省域 = 看全部」。
 */

/** 当前选中的业务域标识。 */
const props = defineProps<{
  domainId: string
  /** 可选的业务域清单；为空时只提供缺省域。 */
  domains?: string[]
}>()

/** 业务域切换事件。 */
const emit = defineEmits<{
  (event: 'change', domainId: string): void
}>()

/**
 * 可选域清单。
 *
 * <p><b>缺省域永远在最前</b>：它是缺省档位，不是「全部」。
 * 传入的清单里去重后追加，保持调用方给定的顺序。
 */
const options = computed<string[]>(() => {
  const provided = props.domains ?? []
  const unique: string[] = []
  for (const domain of provided) {
    const trimmed = domain.trim()
    if (trimmed && !unique.includes(trimmed)) {
      unique.push(trimmed)
    }
  }
  return [DEFAULT_DOMAIN_ID, ...unique.filter((item) => item !== DEFAULT_DOMAIN_ID)]
})

/**
 * 切换业务域。
 *
 * @param event 选择事件
 */
function onSelect(event: Event): void {
  const target = event.target as HTMLSelectElement
  emit('change', target.value)
}
</script>

<template>
  <label class="domain-switch">
    <span class="domain-label">业务域</span>
    <select
      class="domain-select"
      :value="props.domainId"
      aria-label="业务域"
      @change="onSelect"
    >
      <option v-for="option in options" :key="option" :value="option">
        {{ option }}
      </option>
    </select>
  </label>
</template>

<style scoped>
.domain-switch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ink-faint);
}

.domain-select {
  background: var(--panel-raised);
  color: var(--ink);
  border: 1px solid var(--edge);
  border-radius: var(--radius);
  padding: 5px 9px;
  font-family: var(--mono);
  font-size: 12px;
}
</style>
