<script setup lang="ts">
import { newRequestId } from './requestId'
import { ref } from 'vue'
import { Wallet, ArrowDownLeft, ArrowUpRight } from 'lucide-vue-next'
import { api, date, money, states, toast, type Page } from './api'
import Pager from './Pager.vue'
import Modal from './Modal.vue'

type Entry = {
  id: number
  orderId?: number
  kind: string
  amount: number
  balanceAfter: number
  createdAt: number
}
type Summary = { balance: number; receivable: number; entries: Page<Entry> }
const wallet = ref<Summary>()
const amount = ref<number>(100)
const busy = ref(false)
const topping = ref(false)
let key = ''
let revision = 0
async function load(n = 1) {
  const version = ++revision
  const result = await api<Summary>('/wallet?page=' + n)
  if (version === revision) wallet.value = result
}
async function fund() {
  if (busy.value) return
  busy.value = true
  try {
    key ||= newRequestId()
    await api('/wallet/top-ups', 'POST', { amount: amount.value, requestId: key })
    key = ''
    topping.value = false
    await load()
    toast('模拟余额已到账')
  } finally {
    busy.value = false
  }
}
load()
</script>
<template>
  <div v-if="wallet" class="stack">
    <section class="wallet row between">
      <div>
        <span><Wallet /> 可用模拟余额</span>
        <h1>¥{{ money(wallet.balance) }}</h1>
      </div>
      <div>
        <span>待结算收入</span>
        <h2>¥{{ money(wallet.receivable) }}</h2>
      </div>
      <button class="soft" @click="topping = true">模拟充值</button>
    </section>
    <p class="muted">
      仅用于交易演示，无法提现。收货后有 7 天售后保护期，保护期内和售后处理中的款项不能消费。
    </p>
    <h2>交易流水</h2>
    <div class="empty" v-if="!wallet.entries.total">还没有流水，可先模拟充值</div>
    <div v-for="e in wallet.entries.rows" :key="e.id" class="record">
      <component :is="e.amount > 0 ? ArrowDownLeft : ArrowUpRight" />
      <div class="grow">
        <h3>
          {{ states[e.kind] }} <small v-if="e.orderId">订单 #{{ e.orderId }}</small>
        </h3>
        <time>{{ date(e.createdAt) }} · 流水 #{{ e.id }}</time>
      </div>
      <div class="amount">
        <strong :class="{ current: e.amount > 0 }"
          >{{ e.amount > 0 ? '+' : '−' }}¥{{ money(Math.abs(e.amount)) }}</strong
        ><small>余额 ¥{{ money(e.balanceAfter) }}</small>
      </div>
    </div>
    <Pager
      v-bind="{ page: wallet.entries.page, size: wallet.entries.size, total: wallet.entries.total }"
      @change="load"
    />
  </div>
  <Modal v-if="topping" title="模拟充值" @close="topping = false">
    <form class="stack" @submit.prevent="fund">
      <label
        >充值金额（模拟元）<input
          type="number"
          required
          min="0.01"
          max="10000"
          step=".01"
          v-model.number="amount"
          :disabled="busy"
          @input="key = ''"
      /></label>
      <small>单次最多 10,000 模拟元，不会扣取真实费用。</small>
      <button class="primary" :disabled="busy">确认充值</button>
    </form>
  </Modal>
</template>
<style scoped>
.wallet {
  background: linear-gradient(110deg, #193ea6, #355af1);
  color: white;
  border-radius: 18px;
  padding: 30px;
  flex-wrap: wrap;
  gap: 24px;
}
.wallet span {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  color: #e7eeff;
  margin-bottom: 8px;
}
.wallet h1 {
  font-size: 34px;
}
.amount {
  text-align: right;
  display: grid;
}
@media (max-width: 540px) {
  .wallet {
    padding: 20px;
    gap: 16px;
  }
  .wallet h1 {
    font-size: 26px;
  }
  .wallet button {
    width: 100%;
  }
}
</style>
