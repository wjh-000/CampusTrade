<script setup lang="ts">
import { ref } from 'vue'
import { CalendarClock } from 'lucide-vue-next'
import { api, user, toast, type Order } from './api'
import Modal from './Modal.vue'

const { order } = defineProps<{ order: Order }>()
const emit = defineEmits<{ changed: [] }>()
const editing = ref(false)
const busy = ref(false)
const place = ref('')
const time = ref('')
const path = '/orders/' + order.id + '/meeting'

// datetime-local 没有时区。页面与站内通知约定统一使用北京时间。
function localTime(ms: number) {
  return new Date(ms + 8 * 3600000).toISOString().slice(0, 16)
}
function edit() {
  place.value = order.meeting?.place || order.location
  const current = order.meeting?.meetAt || 0
  time.value = localTime(current > Date.now() ? current : Date.now() + 3600000)
  editing.value = true
}
async function save(confirm: boolean) {
  if (busy.value) return
  busy.value = true
  const version = order.meeting?.version || 0
  try {
    if (confirm) await api(path + '?version=' + version, 'PATCH')
    else
      await api(path, 'PUT', {
        meetAt: Date.parse(time.value + ':00+08:00'),
        place: place.value,
        version,
      })
    editing.value = false
    emit('changed')
    toast(confirm ? '已确认面交安排' : '已通知对方确认面交安排')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="meeting row">
    <CalendarClock />
    <div class="grow" v-if="order.meeting">
      <strong>{{
        order.meeting.confirmed
          ? '面交已约定'
          : order.meeting.proposedBy === user?.id
            ? '等待对方确认'
            : '对方邀请你确认'
      }}</strong>
      <p>
        {{ localTime(order.meeting.meetAt).replace('T', ' ') }}（北京时间） ·
        {{ order.meeting.place }}
      </p>
    </div>
    <div v-else class="grow">约好时间地点，再当面验货</div>
    <button
      v-if="order.meeting && !order.meeting.confirmed && order.meeting.proposedBy !== user?.id"
      class="primary"
      :disabled="busy"
      @click="save(true)"
    >
      确认预约
    </button>
    <button class="soft" :disabled="busy" @click="edit">
      {{ order.meeting ? '改约' : '预约面交' }}
    </button>
  </div>
  <Modal
    v-if="editing"
    :title="order.meeting ? '修改面交安排' : '预约面交'"
    @close="editing = false"
  >
    <form class="stack" @submit.prevent="save(false)">
      <strong>{{ order.title }} · 订单 #{{ order.id }}</strong>
      <label
        >面交时间（北京时间）<input
          type="datetime-local"
          v-model="time"
          required
          :min="localTime(Date.now() + 60000)"
          :max="localTime(Date.now() + 30 * 86400000)"
      /></label>
      <label
        >面交地点<input v-model.trim="place" required maxlength="48" placeholder="如图书馆南门"
      /></label>
      <small>限未来 30 天内的校内公共场所。提交后，双方以最新确认的安排为准。</small>
      <button class="primary" :disabled="busy">
        {{ order.meeting ? '发送改约请求' : '发送预约' }}
      </button>
    </form>
  </Modal>
</template>
<style scoped>
.meeting {
  width: 100%;
  background: #f3f6ff;
  border-radius: 12px;
  padding: 12px 16px;
  color: #254291;
  flex-wrap: wrap;
  font-size: 14px;
}
.meeting p {
  color: #4a5975;
}
@media (max-width: 640px) {
  .meeting {
    padding: 12px;
  }
  .meeting .grow {
    flex-basis: 70%;
  }
}
</style>
