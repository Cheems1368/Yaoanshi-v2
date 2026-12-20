<template>
  <div class="adherence-window">
    <h4 v-if="label">{{ label }}</h4>
    <p class="adherence-rate">已服记录率 <strong>{{ rateText }}</strong></p>
    <template v-if="stats">
      <dl class="adherence-counts" :class="{ 'adherence-counts-summary': label }">
        <div v-for="([key, name]) in counts" :key="key">
          <dt>{{ name }}</dt>
          <dd>{{ stats[key] }}</dd>
        </div>
      </dl>
      <p>统计区间 {{ stats.from }} 至 {{ stats.to }}</p>
      <p>截止 {{ cutoffText }}（北京时间）</p>
    </template>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  label: { type: String, default: '' },
  stats: { type: Object, default: null }
})

const counts = [
  ['totalTasks', '到期有效剂次'],
  ['completedTasks', '已服'],
  ['missedTasks', '漏服'],
  ['skippedTasks', '跳过'],
  ['unrecordedTasks', '未记录'],
  ['reviewTasks', '异常待核']
]

const rateText = computed(() => {
  const stats = props.stats
  return stats?.totalTasks > 0 && stats.adherenceRate != null
    ? `${Number(stats.adherenceRate).toFixed(2)}%`
    : '暂无数据'
})

const cutoffText = computed(() => new Date(props.stats?.asOf).toLocaleString('zh-CN', {
  timeZone: 'Asia/Shanghai',
  hourCycle: 'h23',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit'
}))
</script>

<style scoped>
.adherence-window {
  container-type: inline-size;
  display: grid;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--pro-border-color);
  border-radius: var(--pro-radius-md);
  background: var(--pro-bg-secondary);
}

.adherence-window h4,
.adherence-window p,
.adherence-counts,
.adherence-counts dd {
  margin: 0;
}

.adherence-window p,
.adherence-counts dt {
  color: var(--pro-text-secondary);
}

.adherence-rate strong {
  margin-left: 4px;
  color: var(--pro-text-primary);
  font-size: 1.2em;
}

.adherence-counts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(96px, 1fr));
  gap: 8px;
}

.adherence-counts-summary {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

@container (max-width: 360px) {
  .adherence-counts-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.adherence-counts dd {
  color: var(--pro-text-primary);
  font-weight: 600;
}
</style>
