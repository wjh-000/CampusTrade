<script setup lang="ts">
import { ref } from 'vue'
import { api, money, toast, type Item } from './api'
import Modal from './Modal.vue'

const { item } = defineProps<{ item: Item }>()
const emit = defineEmits<{ close: [] }>()
const kind = ref('COUPON')
const discount = ref(Math.max(0.01, Math.floor(item.price * 10) / 100))
const minSpend = ref(0)
const quota = ref(1)
const delay = ref(0)
const duration = ref(60)
const busy = ref(false)
async function submit() {
  if (busy.value) return
  busy.value = true
  try {
    const startsAt = Date.now() + delay.value * 60000
    await api('/promotions', 'POST', {
      itemId: item.id,
      kind: kind.value,
      discount: discount.value,
      minSpend: kind.value === 'FLASH' ? 0 : minSpend.value,
      quota: quota.value,
      startsAt: delay.value ? startsAt : 0,
      endsAt: startsAt + duration.value * 60000,
    })
    emit('close')
    toast('活动已发布，可在市集的「领券秒杀」查看')
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <Modal title="设置优惠" @close="emit('close')">
    <form class="stack" @submit.prevent="submit">
      <strong>{{ item.title }} · ¥{{ money(item.price) }} · 库存 {{ item.stock }}</strong>
      <label
        >优惠类型<select v-model="kind">
          <option value="COUPON">单品优惠券</option>
          <option value="FLASH">限时秒杀</option>
        </select></label
      >
      <label
        >每单减免（元）<input
          type="number"
          required
          step=".01"
          min=".01"
          :max="(item.price - 0.01).toFixed(2)"
          v-model.number="discount"
      /></label>
      <label v-if="kind === 'COUPON'"
        >使用门槛（元）<input
          type="number"
          required
          step=".01"
          min="0"
          :max="(item.price * Math.min(item.stock, 99)).toFixed(2)"
          v-model.number="minSpend"
      /></label>
      <label
        >活动名额<input
          type="number"
          required
          min="1"
          :max="kind === 'FLASH' ? Math.min(item.stock, 999) : 999"
          v-model.number="quota"
      /></label>
      <label
        >几分钟后开始（0 为立即）<input
          type="number"
          required
          min="0"
          max="43199"
          v-model.number="delay"
      /></label>
      <label
        >持续分钟数<input
          type="number"
          required
          min="1"
          :max="43200 - delay"
          v-model.number="duration"
      /></label>
      <small
        >优惠由你承担，每人每场一次。{{
          kind === 'FLASH' ? '秒杀限买一件，与原价订单共用库存。' : '领取不锁库存，每单限用一张。'
        }}发布后规则固定，到期自动结束。</small
      >
      <button class="primary" :disabled="busy">发布活动</button>
    </form>
  </Modal>
</template>
