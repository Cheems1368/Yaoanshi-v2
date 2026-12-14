<template>
  <ion-page>
    <ion-header><ion-toolbar>
      <ion-buttons slot="start"><ion-back-button v-if="account?.bound" default-href="/tabs/profile" /></ion-buttons>
      <ion-title>{{ isPatient ? '亲情号管理' : '照护关系' }}</ion-title>
    </ion-toolbar></ion-header>
    <ion-content>
      <div class="family-page">
        <CareIdentity />
        <p class="account-info">当前登录手机号：{{ account?.mobile }}</p>
        <p v-if="loading" role="status">正在加载照护关系…</p>
        <p v-if="message" role="status" class="message">{{ message }}</p>
        <template v-if="isPatient">
          <h1>已占用 {{ bindings.length }}/2 个名额</h1>
          <p>待确认邀请占用名额，7 天内有效。家属接受后才能查看和协助操作。</p>
          <ion-card v-for="binding in bindings" :key="binding.id">
            <ion-card-header><ion-card-title>{{ binding.familyDisplayName || '家属' }}（{{ binding.relationshipType }}）</ion-card-title></ion-card-header>
            <ion-card-content>
              <p>{{ binding.familyMobileMasked }}</p>
              <p>{{ binding.status === 'PENDING' ? '等待家属确认' : '已绑定' }}</p>
              <p v-if="binding.status === 'PENDING'">有效期至 {{ formatDate(binding.expiresAt) }}</p>
              <ion-button fill="outline" color="danger" :disabled="busy" @click="remove(binding)">{{ binding.status === 'PENDING' ? '撤销邀请' : '解除绑定' }}</ion-button>
            </ion-card-content>
          </ion-card>
          <ion-card v-if="bindings.length < 2">
            <ion-card-header><ion-card-title>邀请家属</ion-card-title></ion-card-header>
            <ion-card-content>
              <ion-item><ion-input v-model="form.familyMobile" label="家属手机号" label-placement="stacked" type="tel" :maxlength="11" placeholder="请输入家属自己的手机号" /></ion-item>
              <ion-item><ion-input v-model="form.familyDisplayName" label="家属姓名" label-placement="stacked" :maxlength="64" /></ion-item>
              <ion-item><ion-input v-model="form.relationshipType" label="与患者的关系" label-placement="stacked" :maxlength="20" placeholder="例如：女儿、配偶、陪护" /></ion-item>
              <ion-button expand="block" :disabled="busy" @click="invite">发送邀请</ion-button>
              <p>家属用自己的手机号登录本 App，在“照护关系”中确认邀请。</p>
            </ion-card-content>
          </ion-card>
        </template>
        <template v-else>
          <ion-card v-for="binding in bindings" :key="binding.id">
            <ion-card-header><ion-card-title>正在照护：{{ binding.patientName }}</ion-card-title></ion-card-header>
            <ion-card-content>
              <p>可协助查看用药、打卡、提交求助、上传处方和完善资料。操作会标明由你代办。</p>
              <ion-button expand="block" @click="router.replace('/tabs/home')">进入照护首页</ion-button>
              <ion-button fill="outline" color="danger" :disabled="busy" @click="remove(binding)">解除我的照护关系</ion-button>
            </ion-card-content>
          </ion-card>
          <h1 v-if="invitations.length">待确认邀请</h1>
          <ion-card v-for="invitation in invitations" :key="invitation.id">
            <ion-card-header><ion-card-title>{{ invitation.patientName }} 邀请你协助照护</ion-card-title></ion-card-header>
            <ion-card-content>
              <p>请核对姓名和关系。接受后可协助用药、求助、处方及患者资料；本期同时只能照护一名患者。</p>
              <ion-item><ion-input v-model="invitation.familyDisplayName" label="我的姓名" label-placement="stacked" :maxlength="64" /></ion-item>
              <ion-item><ion-input v-model="invitation.relationshipType" label="我与患者的关系" label-placement="stacked" :maxlength="20" /></ion-item>
              <p>有效期至 {{ formatDate(invitation.expiresAt) }}</p>
              <ion-button :disabled="busy" @click="accept(invitation)">接受邀请</ion-button>
              <ion-button fill="outline" :disabled="busy" @click="reject(invitation)">拒绝</ion-button>
            </ion-card-content>
          </ion-card>
          <p v-if="!loading && !bindings.length && !invitations.length">暂无照护关系。请患者在“我的 → 亲情号管理”中邀请你的手机号。</p>
        </template>
        <ion-button v-if="!account?.bound" fill="clear" @click="logout">退出登录</ion-button>
      </div>
    </ion-content>
  </ion-page>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { IonPage, IonHeader, IonToolbar, IonTitle, IonContent, IonButtons, IonBackButton, IonCard, IonCardHeader, IonCardTitle, IonCardContent, IonItem, IonInput, IonButton, onIonViewWillEnter, alertController } from '@ionic/vue'
import { appAuthService, patientService, type FamilyBindingDTO } from '@/modules/patient/api/mvp'
import { careState, refreshCareAccount } from '@/app/careSession'
import { patientSession } from '@/app/session'
import { httpService } from '@/shared/http/client'
import CareIdentity from '@/shared/components/CareIdentity.vue'

const router = useRouter()
const account = computed(() => careState.account)
const isPatient = computed(() => account.value?.accountType === 'PATIENT' && account.value.bound)
const bindings = ref<FamilyBindingDTO[]>([])
const invitations = ref<FamilyBindingDTO[]>([])
const loading = ref(false)
const busy = ref(false)
const message = ref('')
const form = reactive({ familyMobile: '', familyDisplayName: '', relationshipType: '' })
const formatDate = (value?: string) => value ? new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' }) : ''
const errors: Record<string, string> = {
  FAMILY_HAS_PATIENT_PROFILE: '该手机号已有本人患者档案，本期不能同时作为亲情号。',
  FAMILY_ALREADY_CARING: '该家属已关联其他患者，请先解除原照护关系。',
  FAMILY_BINDING_LIMIT_REACHED: '最多绑定 2 名家属，请先撤销邀请或解除绑定。',
  FAMILY_INVITATION_EXISTS: '该家属已有待确认邀请或有效绑定。',
  FAMILY_INVITATION_EXPIRED_OR_CLOSED: '邀请已过期或已关闭，请刷新查看。',
  FAMILY_NAME_OR_RELATIONSHIP_INVALID: '请填写家属姓名和与患者的关系。',
  FAMILY_MOBILE_INVALID: '请输入正确的家属手机号，不能邀请自己。'
}
async function load() {
  loading.value = true
  try {
    await refreshCareAccount()
    const [relations, pending] = await Promise.all([patientService.getFamilyBindings(), patientService.getFamilyInvitations()])
    bindings.value = relations.data
    invitations.value = pending.data
  } finally { loading.value = false }
}
async function run(action: () => Promise<unknown>, success: string) {
  if (busy.value) return
  busy.value = true
  message.value = ''
  try { await action(); message.value = success; await load() }
  catch (error) { const detail = error instanceof Error ? error.message : ''; message.value = errors[detail] || '操作失败，请稍后重试。' }
  finally { busy.value = false }
}
async function invite() {
  if (!/^1\d{10}$/.test(form.familyMobile) || !form.familyDisplayName.trim() || !form.relationshipType.trim()) {
    message.value = '请完整填写正确的家属手机号、姓名和关系。'; return
  }
  await run(async () => { await patientService.createFamilyBinding(form); Object.assign(form, { familyMobile: '', familyDisplayName: '', relationshipType: '' }) }, '邀请已发送，等待家属登录确认。')
}
async function accept(invitation: FamilyBindingDTO) {
  await run(async () => {
    await patientService.acceptFamilyInvitation(invitation.id, { familyDisplayName: invitation.familyDisplayName || '', relationshipType: invitation.relationshipType || '' })
    await httpService.renewSession()
  }, '已接受邀请，可以进入照护首页。')
}
async function reject(invitation: FamilyBindingDTO) {
  await run(() => patientService.rejectFamilyInvitation(invitation.id), '已拒绝邀请。')
}
async function remove(binding: FamilyBindingDTO) {
  const alert = await alertController.create({
    header: binding.status === 'PENDING' ? '撤销邀请' : '解除照护关系',
    message: binding.status === 'PENDING' ? '撤销后家属将无法接受这份邀请。' : '解除后家属将失去患者数据访问权限，历史代操作记录保留。',
    buttons: [{ text: '取消', role: 'cancel' }, { text: '确认', role: 'confirm' }]
  })
  await alert.present()
  const result = await alert.onDidDismiss()
  if (result.role === 'confirm') await run(() => patientService.deleteFamilyBinding(binding.id), '照护关系已更新。')
}
async function logout() {
  try { await appAuthService.logout() } finally { patientSession.clearAuthState(); patientSession.clearGateState(); await router.replace('/login') }
}
onIonViewWillEnter(() => { void load().catch(() => { message.value = '加载失败，请稍后重新进入。' }) })
</script>

<style scoped>
ion-content { --background: var(--patient-bg-page); }
.family-page { max-width: 40rem; margin: 0 auto; padding: var(--patient-space-4); color: var(--patient-text-primary); }
h1 { font-size: var(--patient-font-title); }
p { font-size: var(--patient-font-body); line-height: var(--patient-leading-relaxed); }
ion-card { margin: var(--patient-space-4) 0; border-radius: var(--patient-radius-lg); box-shadow: var(--patient-shadow-sm); }
.account-info { color: var(--patient-text-secondary); overflow-wrap: anywhere; }
.message { padding: var(--patient-space-3); background: var(--patient-primary-light); border-radius: var(--patient-radius-md); }
</style>
