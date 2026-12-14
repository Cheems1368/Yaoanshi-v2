<template>
  <span v-if="actor" class="care-operator">{{ label }}：{{ actor.operatorType === 'FAMILY' ? '亲情号 · ' : '' }}{{ actor.name || (actor.operatorType === 'FAMILY' ? '家属' : '本人') }}<template v-if="actor.relationship">（{{ actor.relationship }}）</template></span>
</template>

<script setup lang="ts">
import type { CareOperatorDTO } from '@/modules/patient/api/mvp'
withDefaults(defineProps<{ actor?: CareOperatorDTO | null; label?: string }>(), { label: '操作人' })
</script>

<style scoped>
.care-operator { display: block; color: var(--patient-text-secondary); font-size: var(--patient-font-caption); line-height: var(--patient-leading-relaxed); }
</style>
