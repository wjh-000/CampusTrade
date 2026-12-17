<script setup lang="ts">
import { ref } from 'vue'
import { api, date, money, states, user, type Ticket, type Page } from './api'
import SupportDialog from './SupportDialog.vue'
import Pager from './Pager.vue'
const result = ref<Page<Ticket>>()
const selected = ref<Ticket>()
async function load(n = 1) {
  selected.value = undefined
  result.value = await api<Page<Ticket>>('/admin/support?page=' + n)
}
load()
</script>
<template>
  <section class="stack">
    <small>争议订单和未答复的申请均可介入。请核对凭证与双方意见，不能处理自己参与的订单。</small>
    <div v-if="!result?.total" class="empty">{{ result ? '暂无待处理售后' : '加载中…' }}</div>
    <div class="record" v-for="t in result?.rows" :key="t.orderId">
      <div class="grow">
        <small
          >订单 #{{ t.orderId }} · {{ date(t.updatedAt) }} ·
          {{ t.payment ? '模拟支付' : '线下付款' }}</small
        >
        <h3>{{ t.title }} · ¥{{ money(t.total) }}</h3>
        <p>{{ t.reason }}</p>
      </div>
      <span class="status">{{ states[t.state] }}</span>
      <button
        class="soft"
        :disabled="user?.id === t.buyerId || user?.id === t.sellerId"
        @click="selected = t"
      >
        查看并仲裁
      </button>
    </div>
    <Pager
      v-if="result"
      :page="result.page"
      :total="result.total"
      :size="result.size"
      @change="load"
    />
    <SupportDialog
      v-if="selected"
      :id="selected.orderId"
      :paid="!!selected.payment"
      admin
      @close="selected = undefined"
      @changed="load()"
    />
  </section>
</template>
