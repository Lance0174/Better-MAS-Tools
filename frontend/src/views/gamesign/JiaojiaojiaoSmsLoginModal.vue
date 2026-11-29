<script setup lang="ts">
// 皎皎角短信登录贡献来自 ZEROPOINTIX/5-in-1-auto-checkin（AGPL-3.0-or-later）。
import { onBeforeUnmount, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { useI18n } from 'vue-i18n'
import AdaptivePanel from '@/components/AdaptivePanel.vue'
import CaptchaModal from '@/components/CaptchaModal.vue'
import { errorMessage, useCommunityApi } from '@/composables/useCommunityApi'

const props = defineProps<{ open: boolean; accountId?: string }>()
const emit = defineEmits<{ close: []; saved: [accountId: string] }>()
const { t } = useI18n()
const api = useCommunityApi()
const phone = ref('')
const code = ref('')
const sessionId = ref('')
const captchaId = ref('')
const verifying = ref(false)
const sent = ref(false)
const busy = ref(false)
const cooldown = ref(0)
let generation = 0
let timer: ReturnType<typeof setInterval> | undefined

function cancelSession() {
  if (sessionId.value) void api.cancelJiaojiaojiaoSms(sessionId.value).catch(() => {})
  sessionId.value = ''
}

function reset() {
  generation++
  cancelSession()
  clearInterval(timer)
  phone.value = ''
  code.value = ''
  captchaId.value = ''
  verifying.value = false
  sent.value = false
  busy.value = false
  cooldown.value = 0
}

watch(() => [props.open, props.accountId], reset)
onBeforeUnmount(reset)

async function start() {
  if (busy.value || cooldown.value || !props.accountId) return
  if (!/^1[3-9][0-9]{9}$/.test(phone.value.trim())) {
    message.error(t('standalone.validPhone'))
    return
  }
  cancelSession()
  sent.value = false
  code.value = ''
  const current = generation
  busy.value = true
  try {
    const session = await api.createJiaojiaojiaoSms(props.accountId, phone.value.trim())
    if (current !== generation) {
      void api.cancelJiaojiaojiaoSms(session.sessionId).catch(() => {})
      return
    }
    sessionId.value = session.sessionId
    captchaId.value = session.captchaId
    verifying.value = true
  } catch (error) {
    if (current === generation) message.error(errorMessage(error, t('standalone.loginFailed')))
  } finally {
    if (current === generation) busy.value = false
  }
}

function cancelVerification() {
  verifying.value = false
  cancelSession()
}

async function send(solution: Record<string, string>) {
  const verification = solution.verification
  if (!verifying.value || busy.value || !sessionId.value || !verification) return
  verifying.value = false
  const current = generation
  busy.value = true
  cooldown.value = 60
  clearInterval(timer)
  timer = setInterval(() => {
    if (--cooldown.value <= 0) clearInterval(timer)
  }, 1000)
  try {
    await api.sendJiaojiaojiaoSms(sessionId.value, verification)
    if (current === generation) {
      sent.value = true
      message.success(t('standalone.smsSent'))
    }
  } catch (error) {
    if (current === generation) {
      cancelSession()
      message.error(errorMessage(error, t('standalone.loginFailed')))
    }
  } finally {
    if (current === generation) busy.value = false
  }
}

async function login() {
  const accountId = props.accountId
  if (!accountId || busy.value || !sent.value || !sessionId.value) return
  if (!/^[0-9]{4,8}$/.test(code.value)) {
    message.error(t('standalone.jiaojiaojiaoSmsCode'))
    return
  }
  const current = generation
  busy.value = true
  try {
    await api.loginJiaojiaojiaoSms(sessionId.value, code.value)
    if (current !== generation) return
    sessionId.value = ''
    message.success(t('standalone.loginSuccess'))
    emit('saved', accountId)
    emit('close')
  } catch (error) {
    if (current === generation) message.error(errorMessage(error, t('standalone.loginFailed')))
  } finally {
    if (current === generation) busy.value = false
  }
}
</script>

<template>
  <AdaptivePanel
    :open="open"
    :title="t('standalone.jiaojiaojiaoSmsLogin')"
    :width="440"
    :busy="busy"
    desktop-modal
    @close="emit('close')"
  >
    <a-form layout="vertical">
      <a-form-item :label="t('standalone.phone')" required>
        <a-input
          v-model:value="phone"
          inputmode="tel"
          autocomplete="off"
          :maxlength="11"
          :disabled="busy || verifying"
        />
      </a-form-item>
      <a-form-item :label="t('standalone.smsCode')" required>
        <a-space wrap>
          <a-input
            v-model:value="code"
            inputmode="numeric"
            autocomplete="one-time-code"
            :maxlength="8"
            :disabled="!sent || busy"
            @press-enter="login"
          />
          <a-button :disabled="busy || verifying || cooldown > 0" @click="start">{{
            cooldown ? t('standalone.smsCooldown', { seconds: cooldown }) : t('standalone.sendSms')
          }}</a-button>
        </a-space>
      </a-form-item>
    </a-form>
    <template #footer>
      <a-button :disabled="busy" @click="emit('close')">{{ t('standalone.cancel') }}</a-button>
      <a-button type="primary" :loading="busy" :disabled="!sent" @click="login">{{
        t('standalone.login')
      }}</a-button>
    </template>
  </AdaptivePanel>
  <CaptchaModal
    :open="verifying && open"
    :version="4"
    provider="jiaojiaojiao"
    :captcha-id="captchaId"
    @close="cancelVerification"
    @solved="send"
  />
</template>
