<template>
  <aside class="emergency-notice" role="alert">
    <strong>请立即寻求线下急救或拨打 <a href="tel:120">120</a>，勿等待线上回复。</strong>
    <p v-if="message">{{ message }}</p>
  </aside>
</template>

<script setup lang="ts">
defineProps<{ message?: string }>()
</script>

<style scoped>
.emergency-notice {
  border-inline-start: 4px solid #b42927;
  border-radius: 8px;
  padding: 12px 14px;
  margin-block: 8px 16px;
  background: #fff0ed;
  color: #851d1b;
}
.emergency-notice a {
  color: inherit;
  text-decoration: underline;
}
.emergency-notice p {
  margin: 6px 0 0;
}
</style>
