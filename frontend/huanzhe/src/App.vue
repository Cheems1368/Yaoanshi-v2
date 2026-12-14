<template>
  <ion-app>
    <ion-router-outlet :key="careState.epoch" />
    <CareSessionHost />
    <ReminderHost />
  </ion-app>
</template>

<script setup lang="ts">
import { careState } from '@/app/careSession';
import CareSessionHost from '@/modules/patient/components/CareSessionHost.vue';
import { IonApp, IonRouterOutlet } from '@ionic/vue';
import ReminderHost from '@/modules/patient/reminders/ReminderHost.vue';
</script>
