<template>
  <el-tag v-if="order.requiresOfflineEmergency" type="danger" size="small" effect="plain">线下急救留档</el-tag>
  <template v-else>
    <el-tag v-if="order.priority === 'URGENT'" type="danger" size="small" effect="plain">高风险</el-tag>
    <el-tag v-if="order.screeningStatus === 'PENDING_RECHECK'" type="warning" size="small">筛查待核</el-tag>
    <el-tag v-else-if="order.screeningRiskLevel === 'MEDIUM'" type="warning" size="small">中风险</el-tag>
    <el-tag v-else-if="order.priority !== 'URGENT'" type="info" size="small" effect="plain">普通</el-tag>
  </template>
</template>

<script setup>
defineProps({ order: { type: Object, required: true } })
</script>
