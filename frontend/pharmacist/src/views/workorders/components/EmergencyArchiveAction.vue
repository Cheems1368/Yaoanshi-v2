<template>
  <section v-if="order.canArchiveEmergency" class="emergency-archive">
    <el-button type="warning" :loading="archiving" @click="confirmArchive">登记已提醒线下急救并归档</el-button>
    <p v-if="failed" role="alert">归档未确认，请刷新工单后重试。</p>
  </section>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { archiveEmergencyWorkOrder } from '@/modules/pharmacist/api/workorders'

const props = defineProps({ order: { type: Object, required: true } })
const emit = defineEmits(['refresh'])
const archiving = ref(false)
const failed = ref(false)

async function confirmArchive() {
  const id = props.order.id
  archiving.value = true
  failed.value = false
  try {
    await ElMessageBox.confirm(
      '请确认你已提醒患者或家属立即寻求线下急救或拨打 120，勿等待线上回复。',
      '确认提醒并归档',
      { type: 'warning', confirmButtonText: '确认已提醒', cancelButtonText: '取消' }
    )
  } catch {
    archiving.value = false
    return
  }
  try {
    await archiveEmergencyWorkOrder(id)
    ElMessage.success('已登记线下急救提醒并归档')
    emit('refresh', id)
  } catch {
    failed.value = true
  } finally {
    archiving.value = false
  }
}
</script>

<style scoped>
.emergency-archive p {
  color: var(--el-color-danger-dark-2);
}
</style>
