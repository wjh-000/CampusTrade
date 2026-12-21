<script setup lang="ts">
import { showWallet } from './api'
import { computed, ref } from 'vue'
import { Star, Wallet } from 'lucide-vue-next'
import { api, date, money, states, toast, user, type Order } from './api'
import Modal from './Modal.vue'
import SupportDialog from './SupportDialog.vue'
import Reputation from './Reputation.vue'

const { order } = defineProps<{ order: Order }>()
const emit = defineEmits<{ changed: []; wallet: [] }>()
const buyer = order.buyerId === user.value?.id
const info = computed(() => order.info)
const complete = computed(() => order.status === 'COMPLETED')
const protectedUntil = computed(() => info.value?.releaseAt || order.updatedAt + 7 * 86400000)
const eligible = computed(
  () =>
    complete.value &&
    (!info.value?.payment || info.value.payment === 'PROTECTED') &&
    protectedUntil.value > Date.now(),
)
const modal = ref('')
const stars = ref(5)
const body = ref('')
const busy = ref(false)
const balance = ref<number>()
async function openPayment() {
  if (busy.value) return
  busy.value = true
  try {
    balance.value = (await api<{ balance: number }>('/wallet')).balance
    modal.value = 'pay'
  } finally {
    busy.value = false
  }
}
function changed() {
  modal.value = ''
  emit('changed')
}
async function submit() {
  if (busy.value) return
  busy.value = true
  const mode = modal.value
  try {
    if (mode === 'review') {
      await api('/reviews/' + order.id, 'POST', { stars: stars.value, body: body.value })
    } else {
      await api('/wallet/payments/' + order.id + (mode === 'release' ? '/release' : ''), 'POST')
    }
    changed()
    toast(mode === 'review' ? '评价已发布' : mode === 'pay' ? '已使用模拟余额支付' : '已结算给卖家')
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="order-tools row between">
    <div>
      <strong>{{
        info?.payment ? states[info.payment] : complete || !showWallet ? '线下付款' : '未使用模拟钱包'
      }}</strong>
      <small v-if="eligible && !info?.serviceState">售后截止 {{ date(protectedUntil) }}</small>
      <small v-if="info?.serviceState">{{ states[info.serviceState] }}</small>
    </div>
    <div class="row">
      <button class="link" @click="modal = 'credit'">对方信用</button>
      <button
        v-if="showWallet && buyer && order.status === 'ACCEPTED' && !info?.payment"
        class="soft"
        :disabled="busy"
        @click="openPayment"
      >
        <Wallet />模拟支付
      </button>
      <button v-if="showWallet && buyer && info?.payment === 'PROTECTED'" class="link" @click="modal = 'release'">
        提前结算
      </button>
      <button v-if="info?.serviceState" class="soft" @click="modal = 'support'">
        {{ !buyer && info.serviceState === 'OPEN' ? '处理售后' : '售后详情' }}
      </button>
      <button v-else-if="buyer && eligible" class="link" @click="modal = 'apply'">申请售后</button>
      <button v-if="complete" class="soft" :disabled="info?.reviewed" @click="modal = 'review'">
        <Star />{{ info?.reviewed ? '已评价' : '评价对方' }}
      </button>
    </div>
  </div>
  <Modal v-if="modal === 'credit'" title="对方信用" @close="modal = ''">
    <Reputation :id="buyer ? order.sellerId : order.buyerId" />
  </Modal>
  <SupportDialog
    v-else-if="modal === 'support' || modal === 'apply'"
    :applying="modal === 'apply'"
    :id="order.id"
    :paid="!!info?.payment"
    @changed="changed"
    @close="modal = ''"
  />
  <Modal
    v-else-if="modal"
    :title="modal === 'pay' ? '模拟余额支付' : modal === 'release' ? '提前结算给卖家' : '评价对方'"
    @close="modal = ''"
  >
    <form class="stack" @submit.prevent="submit">
      <strong>{{ order.title }} · 订单 #{{ order.id }}</strong>
      <template v-if="modal === 'review'">
        <div class="row">
          <button
            v-for="n in 5"
            type="button"
            :aria-label="n + ' 星'"
            :aria-pressed="stars === n"
            @click="stars = n"
          >
            <Star :fill="n <= stars ? '#f4a623' : 'none'" color="#b76b00" />
          </button>
          <span>{{ stars }} 星</span>
        </div>
        <label
          >交易评价<textarea
            v-model.trim="body"
            required
            rows="4"
            maxlength="300"
            placeholder="评价对方的沟通、守约或商品情况"
          ></textarea>
        </label>
        <small>每人只能评价一次。评价对登录用户可见，请勿填写隐私信息。</small>
        <button class="primary" :disabled="busy">发布评价</button>
      </template>
      <template v-else-if="modal === 'pay'">
        <h2>¥{{ money(order.total) }}</h2>
        <p>模拟可用余额 ¥{{ money(balance || 0) }}</p>
        <small>仅演示资金流转。取消订单原路退回，收货后暂存 7 天。已线下付款请勿重复支付。</small>
        <button
          v-if="(balance || 0) < order.total"
          type="button"
          class="soft"
          @click="emit('wallet')"
        >
          余额不足，去充值
        </button>
        <button v-else class="primary" :disabled="busy">确认模拟支付</button>
      </template>
      <template v-else>
        <p>
          将 ¥{{ money(order.total) }} 模拟款立即转入卖家钱包。提前结束保护后，将无法再发起售后。
        </p>
        <button class="primary" :disabled="busy">确认结束保护并结算</button>
      </template>
    </form>
  </Modal>
</template>
<style scoped>
.order-tools {
  width: 100%;
  border-top: 1px solid var(--border);
  padding-top: 12px;
  flex-wrap: wrap;
  font-size: 14px;
}
.order-tools strong {
  color: #324989;
}
.order-tools small {
  display: block;
  margin-top: 4px;
}
.order-tools .row {
  flex-wrap: wrap;
}
.order-tools .soft {
  font-size: 14px;
  padding: 6px 12px;
  min-height: 36px;
}
</style>
