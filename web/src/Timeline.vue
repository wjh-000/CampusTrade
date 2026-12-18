<script setup lang="ts">
import { onMounted, ref, computed } from 'vue'
import { api, date, money, states, toast, user, type Order } from './api'
import Modal from './Modal.vue'
import SupportDialog from './SupportDialog.vue'
interface Detail {
  order: Order
  events: { at: number; text: string }[]
  progress?: {
    deadline: number
    applicant?: number
    revision: number
    verified: boolean
    validity?: number
  }
}
const { id } = defineProps<{ id: number }>()
const emit = defineEmits<{ changed: []; close: [] }>()
const path = '/orders/' + id
const data = ref<Detail>()
const progress = computed(() => data.value?.progress)
const order = computed(() => data.value?.order)
const buyer = computed(() => !!user.value && user.value.id === order.value?.buyerId)
const participant = computed(() => buyer.value || user.value?.id === order.value?.sellerId)
const busy = ref(false)
const support = ref(false)
const digits = ref('')
const code = ref<{ digits: string; until: number }>()
const image = ref('')
async function load() {
  data.value = await api<Detail>(path)
}
async function act(action: string) {
  if (busy.value) return
  busy.value = true
  try {
    if (action === 'issue') {
      image.value = ''
      code.value = await api(path + '/pickup', 'POST')
      const qr = await import('qrcode')
      image.value = await qr.toDataURL('CT:' + id + ':' + code.value!.digits, { width: 208 })
      return
    }
    if (action === 'verify') {
      const ok = await api<boolean>(path + '/pickup', 'PUT', { digits: digits.value })
      digits.value = ''
      if (!ok) return toast('取货码不正确，错误五次后需要重新生成')
      toast('核验通过，等待买家确认收货')
    } else {
      await api(path + '/extension', 'PATCH', { action, revision: progress.value?.revision })
    }
    await load()
    emit('changed')
  } finally {
    busy.value = false
  }
}
// 在浏览器本地识别图片，只提交用户确认过的八位码。
async function scan(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  digits.value = ''
  if (file.size > 10000000) return toast('图片太大，请裁剪取货码后重试')
  try {
    const { default: decode } = await import('jsqr')
    const bitmap = await createImageBitmap(file)
    const canvas = document.createElement('canvas')
    const scale = Math.min(1, 1600 / Math.max(bitmap.width, bitmap.height))
    canvas.width = Math.round(bitmap.width * scale)
    canvas.height = Math.round(bitmap.height * scale)
    const ctx = canvas.getContext('2d')!
    ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    bitmap.close()
    const pixels = ctx.getImageData(0, 0, canvas.width, canvas.height)
    const parts = decode(pixels.data, pixels.width, pixels.height)?.data.split(':')
    if (
      parts?.length !== 3 ||
      parts[0] !== 'CT' ||
      parts[1] !== String(id) ||
      !/^\d{8}$/.test(parts[2])
    )
      return toast('未识别到本单二维码，请重拍或输入数字')
    digits.value = parts[2]
    toast('已识别，请核对后点击核验取货码')
  } catch {
    toast('图片无法识别，请输入数字')
  }
}
onMounted(load)
</script>
<template>
  <Modal :title="'订单 #' + id + ' · 交易进度'" @close="emit('close')">
    <div v-if="order && data" class="stack">
      <div class="row between">
        <strong>{{ order.title }} × {{ order.quantity }} · ¥{{ money(order.total) }}</strong
        ><span class="status">{{ states[order.status] }}</span>
      </div>
      <p class="muted" v-if="order.bundleLines">
        整包明细 · {{ order.bundleLines.map((l) => l.title + ' × 1').join('、') }}
      </p>
      <p>
        面交 · {{ order.meeting?.place || order.location }}
        {{ order.meeting ? date(order.meeting.meetAt) : '' }}
      </p>
      <button class="soft" v-if="order.info?.serviceState" @click="support = true">
        查看售后详情
      </button>
      <div class="stack handover" v-if="progress">
        <div class="row between">
          <strong>面交期限</strong><span>{{ date(progress.deadline) }}</span>
        </div>
        <p class="current" v-if="progress.verified">卖家已核验，请买家验货后在订单列表确认收货。</p>
        <template v-else-if="participant">
          <button v-if="!progress.applicant" class="link" :disabled="busy" @click="act('REQUEST')">
            申请延期一天
          </button>
          <small v-else-if="progress.applicant === user?.id">延期申请等待对方确认</small>
          <div class="row" v-else>
            <button class="soft" :disabled="busy" @click="act('APPROVE')">同意延期</button>
            <button class="link" :disabled="busy" @click="act('DECLINE')">拒绝延期</button>
          </div>
          <div class="stack" v-if="buyer">
            <small>仅在当面交接时出示。启用后须先由卖家核验，再由你确认收货。有效期 5 分钟。</small>
            <button class="primary" :disabled="busy" @click="act('issue')">
              {{ code || progress.validity ? '重新生成取货码' : '生成取货码' }}
            </button>
            <div class="code" v-if="code">
              <img v-if="image" :src="image" alt="面交取货二维码" /><strong>{{
                code.digits
              }}</strong
              ><small>有效至 {{ date(code.until) }}</small>
            </div>
          </div>
          <form class="stack" v-else @submit.prevent="act('verify')">
            <label
              >拍照或选择取货码图片<input
                type="file"
                accept="image/*"
                capture="environment"
                @change="scan"
            /></label>
            <label
              >八位取货码<input
                v-model="digits"
                inputmode="numeric"
                required
                pattern="[0-9]{8}"
                maxlength="8"
                placeholder="也可直接输入数字"
            /></label>
            <button class="primary" :disabled="busy">核验取货码</button>
          </form>
        </template>
      </div>
      <div class="row between">
        <h3>订单时间线</h3>
        <button class="link" :disabled="busy" @click="load">刷新进度</button>
      </div>
      <ol>
        <li v-for="(event, index) in data.events" :key="index">
          <small>{{ date(event.at) }}</small>
          <p>{{ event.text }}</p>
        </li>
      </ol>
      <SupportDialog
        v-if="support"
        :id="id"
        :admin="!participant"
        :paid="!!order.info?.payment"
        @close="support = false"
        @changed="
          () => {
            support = false
            load()
            emit('changed')
          }
        "
      />
    </div>
    <p class="muted" v-else>正在读取订单…</p>
  </Modal>
</template>
<style scoped>
.handover {
  background: #f3f6ff;
  border-radius: 16px;
  padding: 16px;
}
.code {
  display: grid;
  justify-items: center;
  gap: 6px;
}
.code strong {
  font-size: 24px;
  letter-spacing: 4px;
}
ol {
  list-style: none;
  padding: 0 0 0 12px;
  margin: 0;
}
li {
  position: relative;
  padding: 0 0 18px 18px;
  border-left: 2px solid var(--border);
}
li:before {
  content: '';
  position: absolute;
  width: 10px;
  height: 10px;
  background: var(--blue);
  border-radius: 50%;
  left: -6px;
  top: 5px;
}
li p {
  margin: 5px 0;
  overflow-wrap: anywhere;
}
input {
  max-width: 100%;
}
</style>
