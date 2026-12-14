<template>
  <el-tag v-if="order.priority === 'URGENT'" type="danger" size="small" effect="plain">紧急</el-tag>
  <el-tag v-if="order.screeningStatus === 'PENDING_RECHECK'" type="warning" size="small">筛查待核</el-tag>
  <el-tag v-else-if="order.screeningRiskLevel === 'MEDIUM'" type="warning" size="small">中风险</el-tag>
  <el-tag v-else-if="order.priority !== 'URGENT'" type="info" size="small" effect="plain">普通</el-tag>
</template>

<script setup>
defineProps({ order: { type: Object, required: true } })
</script>
