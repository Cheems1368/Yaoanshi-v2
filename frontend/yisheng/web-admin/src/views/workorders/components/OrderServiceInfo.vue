<template>
  <el-alert
    v-if="order.requiresOfflineEmergency"
    title="线下急救留档"
    :description="compact ? undefined : '请立即寻求线下急救或拨打 120，勿等待线上回复。'"
    type="error"
    :closable="false"
  />
  <div v-else class="service-info">
    <p v-if="order.serviceNotice">{{ order.serviceNotice }}</p>
    <template v-if="!compact">
      <p v-if="order.pharmacistResponseDueAt">药师首响截止 {{ beijingTime(order.pharmacistResponseDueAt) }}</p>
      <p v-if="order.pharmacistFirstRespondedAt">药师首响 {{ beijingTime(order.pharmacistFirstRespondedAt) }}</p>
      <p v-if="order.doctorResponseDueAt">医生首响截止 {{ beijingTime(order.doctorResponseDueAt) }}</p>
      <p v-if="order.doctorFirstRespondedAt">医生首响 {{ beijingTime(order.doctorFirstRespondedAt) }}</p>
      <p v-if="order.resolutionNote">处理意见：{{ order.resolutionNote }}</p>
    </template>
    <p v-else-if="due">{{ role === 'doctor' ? '医生' : '药师' }}首响截止 {{ beijingTime(due) }}</p>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  order: { type: Object, required: true },
  role: { type: String, default: 'pharmacist' },
  compact: Boolean
})
const due = computed(() => {
  if (['CLOSED', 'REJECTED'].includes(props.order.status)) return null
  return props.role === 'doctor'
    ? !props.order.doctorFirstRespondedAt && props.order.doctorResponseDueAt
    : !props.order.pharmacistFirstRespondedAt && props.order.pharmacistResponseDueAt
})
function beijingTime(value) {
  return new Date(value).toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai', hour12: false, year: 'numeric', month: 'short', day: 'numeric',
    hour: '2-digit', minute: '2-digit'
  }) + '（北京时间）'
}
</script>

<style scoped>
.service-info p {
  margin: 4px 0;
  color: var(--pro-text-secondary);
  overflow-wrap: anywhere;
}
</style>
