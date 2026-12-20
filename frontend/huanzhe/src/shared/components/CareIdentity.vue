<template>
  <div v-if="careState.account?.accountType === 'FAMILY'" class="care-identity" role="status">
    <strong>{{ careState.account.bound ? `正在照护：${careState.account.patient?.name || '患者'}` : '当前暂无照护关系' }}</strong>
    <span>亲情号 · {{ careState.account.displayName }}<template v-if="careState.account.careRelationship">（{{ careState.account.careRelationship }}）</template></span>
  </div>
</template>

<script setup lang="ts">
import { careState } from '@/app/careSession'
</script>

<style scoped>
.care-identity { display: grid; gap: var(--patient-space-2); padding: var(--patient-space-4); margin-bottom: var(--patient-space-3); border: var(--patient-border-light); border-radius: var(--patient-radius-lg); background: var(--patient-primary-light); color: var(--patient-text-primary); font-size: var(--patient-font-body); }
.care-identity span { color: var(--patient-text-secondary); font-size: var(--patient-font-caption); }
</style>
