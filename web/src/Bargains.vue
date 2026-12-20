<script setup lang="ts">
import { newRequestId } from './requestId'
import { onMounted, ref } from 'vue'
import { api, date, money, toast, user, type Page } from './api'
import Modal from './Modal.vue'
import Pager from './Pager.vue'
interface Bid {
  id: number
  itemId: number
  title: string
  sellerId: number
  buyerId: number
  amount: number
  listPrice: number
  state: string
  revision: number
  expires: number
  orderId?: number
}
const emit = defineEmits<{ ordered: [] }>()
const names: Record<string, string> = {
  OFFER: '待卖家答复',
  COUNTER: '待买家答复',
  AGREED: '已谈妥',
  USED: '已下单',
  REJECTED: '未达成',
  EXPIRED: '已过期',
  WITHDRAWN: '已撤回',
  STALE: '标价已变更',
}
const page = ref<Page<Bid>>()
const busy = ref(false)
const pending = ref<Bid>()
const amount = ref<number>()
const keys = new Map<number, string>()
async function load(n = 1) {
  page.value = await api<Page<Bid>>('/bids?page=' + n)
}
async function answer(b: Bid, action: string) {
  if (busy.value) return
  busy.value = true
  try {
    await api('/bids/' + b.id, 'PATCH', {
      action,
      revision: b.revision,
      amount: action === 'COUNTER' ? amount.value : undefined,
    })
    pending.value = undefined
    await load(page.value?.page)
  } finally {
    busy.value = false
  }
}
async function buy(b: Bid) {
  if (busy.value) return
  busy.value = true
  if (!keys.has(b.id)) keys.set(b.id, newRequestId())
  try {
    await api('/orders', 'POST', {
      bidId: b.id,
      itemId: b.itemId,
      requestId: keys.get(b.id),
      quantity: 1,
      expectedPrice: b.listPrice,
    })
    toast('已按协议价下单，等待接单')
    emit('ordered')
  } finally {
    busy.value = false
  }
}
onMounted(() => load())
</script>
<template>
  <div class="list" v-if="page">
    <div class="row between">
      <p class="muted">每次有效报价保留一天。谈妥后由买家下单，不预占库存。</p>
      <button class="link" @click="load(page.page)">刷新议价</button>
    </div>
    <div class="empty" v-if="!page.total">暂无记录，去商品详情试试「我要议价」</div>
    <div class="record" v-for="b in page.rows" :key="b.id">
      <div class="grow">
        <small
          >议价 #{{ b.id }} · {{ b.buyerId === user?.id ? '我买' : '我卖' }} · 标价 ¥{{
            money(b.listPrice)
          }}</small
        >
        <h3>{{ b.title }} · ¥{{ money(b.amount) }}</h3>
        <small v-if="['OFFER', 'COUNTER', 'AGREED'].includes(b.state)"
          >有效至 {{ date(b.expires) }}</small
        >
      </div>
      <span class="status">{{ names[b.state] }} {{ b.orderId ? '#' + b.orderId : '' }}</span>
      <template
        v-if="
          (b.state === 'OFFER' && b.sellerId === user?.id) ||
          (b.state === 'COUNTER' && b.buyerId === user?.id)
        "
      >
        <button
          class="soft"
          v-if="b.state === 'OFFER'"
          @click="
            () => {
              amount = undefined
              pending = b
            }
          "
        >
          还价
        </button>
        <button class="link" :disabled="busy" @click="answer(b, 'REJECT')">拒绝</button>
        <button class="primary" :disabled="busy" @click="answer(b, 'ACCEPT')">接受报价</button>
      </template>
      <button
        v-if="b.state === 'OFFER' && b.buyerId === user?.id"
        class="link"
        :disabled="busy"
        @click="answer(b, 'WITHDRAW')"
      >
        撤回
      </button>
      <button
        v-if="b.state === 'AGREED' && b.buyerId === user?.id"
        class="primary"
        :disabled="busy"
        @click="buy(b)"
      >
        协议价下单 · ¥{{ money(b.amount) }}
      </button>
    </div>
    <Pager :page="page.page" :total="page.total" :size="page.size" @change="load" />
  </div>
  <Modal v-if="pending" title="卖家还价" @close="pending = undefined">
    <form class="stack" @submit.prevent="answer(pending, 'COUNTER')">
      <label
        >还价金额（元）<input
          type="number"
          required
          :min="(pending.amount + 0.01).toFixed(2)"
          :max="(pending.listPrice - 0.01).toFixed(2)"
          step="0.01"
          v-model.number="amount"
      /></label>
      <small
        >高于买家报价 ¥{{ money(pending.amount) }} 且低于标价 ¥{{ money(pending.listPrice) }}</small
      >
      <button class="primary" :disabled="busy">提交还价</button>
    </form>
  </Modal>
</template>
