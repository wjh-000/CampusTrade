<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import { api, date, money, proofImage, states, toast, user, type Ticket } from './api'
import Modal from './Modal.vue'

const {
  id,
  admin = false,
  applying = false,
  paid,
} = defineProps<{ id: number; admin?: boolean; applying?: boolean; paid: boolean }>()
const emit = defineEmits<{ close: []; changed: [] }>()
const ticket = ref<Ticket>()
const proof = ref('')
const file = ref<File>()
const reason = ref('')
const busy = ref(false)
const approve = ref('')
const path = '/support/' + id
let disposed = false
onUnmounted(() => {
  disposed = true
  if (proof.value) URL.revokeObjectURL(proof.value)
})
async function load() {
  ticket.value = await api<Ticket>(path)
  if (ticket.value.hasProof) {
    try {
      const url = await proofImage(id)
      if (disposed) URL.revokeObjectURL(url)
      else proof.value = url
    } catch {
      toast('凭证未加载，请关闭后重试')
    }
  }
}
function upload(event: Event) {
  const input = event.target as HTMLInputElement
  file.value = input.files?.[0]
  if (file.value && file.value.size > 3 * 1024 * 1024) {
    file.value = undefined
    input.value = ''
    toast('图片最大 3 MB')
  }
}
async function submit() {
  if (busy.value) return
  busy.value = true
  try {
    if (applying) {
      const data = new FormData()
      data.append('reason', reason.value)
      if (file.value) data.append('file', file.value)
      await api(path, 'POST', data)
    } else {
      await api((admin ? '/admin' : '') + path, 'PATCH', {
        reason: reason.value,
        approve: approve.value === 'yes',
        version: admin ? ticket.value?.updatedAt : undefined,
      })
    }
    emit('changed')
    toast(applying ? '已提交售后申请' : '处理结果已保存')
  } finally {
    busy.value = false
  }
}
if (!applying) load()
</script>
<template>
  <Modal
    :title="(applying ? '申请售后' : admin ? '售后仲裁' : '售后详情') + ' · #' + id"
    @close="emit('close')"
  >
    <div class="stack">
      <small>{{
        paid
          ? '模拟支付 · 申请后暂停结算，通过后全额退回，驳回后结算给卖家。'
          : '线下面交 · 只记录协商结果，退款需双方线下完成。'
      }}</small>
      <template v-if="ticket">
        <h3>{{ ticket.title }} · ¥{{ money(ticket.total) }}</h3>
        <small>{{ date(ticket.createdAt) }} · {{ states[ticket.state] }}</small>
        <p>申请原因 · {{ ticket.reason }}</p>
        <img v-if="proof" class="proof" :src="proof" alt="售后凭证" />
        <small v-else-if="ticket.hasProof">等待加载私有凭证</small>
        <p v-if="ticket.sellerReply">卖家回复 · {{ ticket.sellerReply }}</p>
        <p v-if="ticket.verdict" class="current">仲裁意见 · {{ ticket.verdict }}</p>
      </template>
      <form
        class="stack"
        v-if="
          applying ||
          (ticket &&
            (admin
              ? ['OPEN', 'DISPUTED'].includes(ticket.state)
              : ticket.sellerId === user?.id && ticket.state === 'OPEN'))
        "
        @submit.prevent="submit"
      >
        <template v-if="applying">
          <small>每笔订单只能申请一次。请先沟通退货安排，图片会对卖家和管理员可见。</small>
          <label
            >图片凭证（可选）<input type="file" accept="image/jpeg,image/png" @change="upload"
          /></label>
        </template>
        <label v-else
          >处理决定<select v-model="approve" required>
            <option disabled value="">请选择</option>
            <option value="yes">同意售后</option>
            <option value="no">{{ admin ? '驳回申请' : '有异议，转管理员仲裁' }}</option>
          </select></label
        >
        <label
          >{{ applying ? '申请原因' : admin ? '仲裁意见' : '卖家回复'
          }}<textarea
            rows="4"
            maxlength="500"
            required
            v-model.trim="reason"
            placeholder="请说明具体原因，勿提供联系方式等隐私"
          ></textarea>
        </label>
        <button class="primary" :disabled="busy || (ticket?.hasProof && !proof)">
          {{ applying ? '提交申请' : admin ? '确认裁决' : '提交处理' }}
        </button>
      </form>
    </div>
  </Modal>
</template>
<style scoped>
.proof {
  display: block;
  max-width: 100%;
  max-height: 340px;
  object-fit: contain;
  border-radius: 10px;
}
</style>
