<template>
  <ion-modal :is-open="reminderState.active.length > 0" :backdrop-dismiss="false">
    <ion-header><ion-toolbar><ion-title>{{ reminderState.cache.accountType === 'FAMILY' ? '需要你协助记录' : '该服药了' }}</ion-title></ion-toolbar></ion-header>
    <ion-content class="ion-padding">
      <p>{{ reminderState.cache.accountType === 'FAMILY' ? '患者有超过 30 分钟未记录的用药任务，请确认实际服药情况后代记录。' : '按已确认的用药计划记录服药情况' }}</p>
      <ion-card v-for="task in reminderState.active" :key="task.id">
        <ion-card-header><ion-card-title>{{ task.drugName }}</ion-card-title></ion-card-header>
        <ion-card-content>
          <p>{{ task.dosage }} · {{ beijingTime(task.scheduledAt!) }}（北京时间）</p>
          <p v-if="task.instructions">{{ task.instructions }}</p>
          <ion-button expand="block" color="success" :disabled="reminderState.busy" @click="recordTaken(task)">已服药</ion-button>
        </ion-card-content>
      </ion-card>
      <ion-button expand="block" fill="outline" @click="closeReminder">关闭</ion-button>
      <p>关闭提醒不会记录为已服药。</p>
    </ion-content>
  </ion-modal>
  <ion-modal :is-open="reminderState.settingsOpen" @did-dismiss="reminderState.settingsOpen = false">
    <ion-header><ion-toolbar><ion-title>用药提醒设置</ion-title>
      <ion-buttons slot="end"><ion-button @click="reminderState.settingsOpen = false">完成</ion-button></ion-buttons>
    </ion-toolbar></ion-header>
    <ion-content class="ion-padding">
      <ion-item><ion-toggle :checked="reminderState.cache.sound" @ion-change="setReminderOption('sound', $event.detail.checked)">声音提醒</ion-toggle></ion-item>
      <ion-item><ion-toggle :checked="reminderState.cache.vibration" @ion-change="setReminderOption('vibration', $event.detail.checked)">震动提醒</ion-toggle></ion-item>
      <p>{{ reminderState.capability }}</p>
      <ion-button expand="block" @click="enableReminders">启用提醒</ion-button>
      <p v-if="reminderState.cache.window">已缓存 {{ reminderState.cache.window.windowStart }} 至 {{ reminderState.cache.window.windowEnd }} 的任务，按北京时间提醒。</p>
      <p v-else>联网加载用药计划后才能安排提醒。</p>
      <p role="status">{{ reminderState.message }}</p>
      <ion-card v-for="record in reminderState.cache.pending" :key="record.clientRequestId">
        <ion-card-content>
          <strong>{{ record.task.drugName }} · 本机已记录服药</strong>
          <p>{{ new Date(record.actualTakenAt).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' }) }}</p>
          <p>{{ record.error || '待联网同步' }}</p>
          <template v-if="record.conflict">
            <p>服务器状态：{{ record.conflict.status === 'COMPLETED' ? '已服药' : record.conflict.status === 'MISSED' ? '漏服' : record.conflict.status }}</p>
            <ion-button @click="resolveConflict(record, true)">确认更正为已服药</ion-button>
            <ion-button fill="outline" @click="resolveConflict(record, false)">保留服务器记录</ion-button>
          </template>
        </ion-card-content>
      </ion-card>
    </ion-content>
  </ion-modal>
</template>

<script setup lang="ts">
import { IonModal, IonHeader, IonToolbar, IonTitle, IonContent, IonCard, IonCardHeader,
  IonCardTitle, IonCardContent, IonButton, IonButtons, IonItem, IonToggle } from '@ionic/vue'
import { beijingTime } from './model'
import { reminderState, closeReminder, recordTaken, enableReminders, setReminderOption, resolveConflict } from './service'
</script>
