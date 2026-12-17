<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import { api, date, money, toast, user, type Offer, type Page } from './api'
import { Ticket, Zap } from 'lucide-vue-next'
import Pager from './Pager.vue'

const emit = defineEmits<{ show: [Offer] }>()
const mine = ref(false)
const page = ref<Page<Offer>>()
const now = ref(Date.now())
const busy = ref(false)
let revision = 0
let timer: number
function filter(own: boolean) {
  mine.value = own
  load()
}
async function load(n = 1): Promise<void> {
  const id = ++revision
  const rows = await api<Page<Offer>>('/promotions?mine=' + mine.value + '&page=' + n)
  if (id !== revision) return
  if (!rows.rows.length && n > 1) return void load(1)
  page.value = rows
}
function timing(o: Offer) {
  if (now.value < o.startsAt) return date(o.startsAt) + ' 开始'
  if (now.value >= o.endsAt) return '已结束'
  const seconds = Math.ceil((o.endsAt - now.value) / 1000)
  return seconds >= 3600
    ? date(o.endsAt) + ' 结束'
    : '剩余 ' + Math.floor(seconds / 60) + ' 分 ' + (seconds % 60) + ' 秒'
}
async function claim(o: Offer) {
  busy.value = true
  try {
    await api('/promotions/' + o.id + '/claim', 'PUT')
    toast('已领取，查看商品即可使用')
  } finally {
    busy.value = false
    await load(page.value?.page)
  }
}
onMounted(() => {
  timer = window.setInterval(() => (now.value = Date.now()), 1000)
  load()
})
onUnmounted(() => window.clearInterval(timer))
</script>
<template>
  <div class="stack">
    <div class="row between">
      <div class="row tabs">
        <button :class="{ active: !mine }" @click="filter(false)">全部活动</button
        ><button :class="{ active: mine }" @click="filter(true)">我参与的</button>
      </div>
      <button class="link" @click="load()">刷新活动</button>
    </div>
    <div class="deals" v-if="page?.rows.length">
      <section
        v-for="o in page.rows"
        :key="o.id"
        class="stack deal"
        :class="{ flash: o.kind === 'FLASH' }"
      >
        <div class="row between">
          <strong class="row"
            ><Zap v-if="o.kind === 'FLASH'" /><Ticket v-else />{{
              o.kind === 'FLASH' ? '限时秒杀' : '单品券'
            }}
            · 减 ¥{{ money(o.discount) }}</strong
          >
          <small>{{ timing(o) }}</small>
        </div>
        <h3>{{ o.title }}</h3>
        <div class="muted">
          原价 ¥{{ money(o.price) }} ·
          {{
            o.kind === 'FLASH'
              ? '每人限购一件'
              : o.minSpend
                ? '满 ¥' + money(o.minSpend) + ' 可用'
                : '无门槛'
          }}
          · 剩 {{ o.remaining }} 份
        </div>
        <div class="row between">
          <span class="muted">{{
            o.sellerId === user?.id
              ? '我的活动'
              : o.used
                ? '已使用'
                : o.held
                  ? '已领取'
                  : !o.stock
                    ? '无库存'
                    : o.remaining === 0
                      ? '已抢完'
                      : '库存 ' + o.stock + ' 件'
          }}</span>
          <button
            class="primary"
            v-if="o.kind === 'COUPON' && !o.held && o.sellerId !== user?.id"
            :disabled="busy || !o.remaining || !o.stock || now < o.startsAt || now >= o.endsAt"
            @click="claim(o)"
          >
            立即领券
          </button>
          <button class="soft" v-else @click="emit('show', o)">查看商品</button>
        </div>
      </section>
    </div>
    <div class="empty" v-else-if="page">
      {{ mine ? '暂时没有参与中的活动' : '暂时没有活动，在「我的发布」中可为在售商品设置优惠。' }}
    </div>
    <Pager v-if="page" :page="page.page" :size="page.size" :total="page.total" @change="load" />
  </div>
</template>
<style scoped>
.deals {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 320px), 1fr));
  gap: 16px;
}
.deal {
  border: 1px solid var(--border);
  border-radius: 16px;
  padding: 20px;
  background: linear-gradient(120deg, #edf2ff, white 65%);
}
.deal strong {
  color: var(--blue);
}
.flash {
  background: linear-gradient(120deg, #ffefe5, white 65%);
}
.flash strong {
  color: #b5410d;
}
.deal h3 {
  font-size: 18px;
}
.deal .row {
  flex-wrap: wrap;
}
</style>
