<script setup lang="ts">
import { newRequestId } from './requestId'
import { ref, computed, onMounted } from 'vue'
import { GraduationCap, PackageOpen } from 'lucide-vue-next'
import { api, money, user, date, toast, type Item, type Page, type BundleLine } from './api'
import Modal from './Modal.vue'
import Cover from './Cover.vue'
import Pager from './Pager.vue'
interface Bundle {
  id: number
  title: string
  sellerId: number
  location: string
  state: string
  total: number
  endsAt: number
  lines: BundleLine[]
}
const emit = defineEmits<{ ordered: []; inspect: [number] }>()
const page = ref<Page<Bundle>>()
const mine = ref(false)
const labels: Record<string, string> = {
  OPEN: '已发布',
  RESERVED: '已预订',
  SOLD: '已售出',
  CLOSED: '已撤下',
}
const picking = ref<Page<Item>>()
const title = ref('')
const location = ref('')
const days = ref(7)
const price = ref<number>()
const selected = ref<Item[]>([])
const busy = ref(false)
const pending = ref<{ bundle: Bundle; remove: boolean }>()
const keys = new Map<number, string>()
let seq = 0
function sum(lines: { price: number }[]) {
  return lines.reduce((s, i) => s + Math.round(i.price * 100), 0) / 100
}
const total = computed(() => sum(selected.value))
async function load(n = 1) {
  const current = ++seq
  const data = await api<Page<Bundle>>('/bundles?mine=' + mine.value + '&page=' + n)
  if (current === seq) page.value = data
}
function filter(own: boolean) {
  mine.value = own
  load()
}
async function pick(n = 1) {
  picking.value = await api<Page<Item>>('/me/items?size=8&page=' + n)
}
function chosen(i: Item) {
  return selected.value.some((x) => x.id === i.id)
}
function toggle(i: Item) {
  if (chosen(i)) {
    selected.value = selected.value.filter((x) => x.id !== i.id)
    return
  }
  if (selected.value.length >= 6) return toast('最多选择 6 件不同商品')
  selected.value.push(i)
}
function reset() {
  picking.value = undefined
  selected.value = []
  title.value = ''
  location.value = ''
  price.value = undefined
  days.value = 7
}
async function publish() {
  if (busy.value) return
  busy.value = true
  try {
    await api('/bundles', 'POST', {
      title: title.value,
      location: location.value,
      total: price.value,
      days: days.value,
      itemIds: selected.value.map((i) => i.id),
    })
    reset()
    filter(true)
    toast('清仓包已发布，单品仍可单独购买')
  } finally {
    busy.value = false
  }
}
async function confirm() {
  if (!pending.value || busy.value) return
  busy.value = true
  const { bundle: b, remove } = pending.value
  try {
    if (remove) {
      await api('/bundles/' + b.id, 'DELETE')
      pending.value = undefined
      await load()
      toast('已撤下清仓包')
    } else {
      // 请求结果未知时，重复点击同一清仓包继续使用同一个请求编号。
      if (!keys.has(b.id)) keys.set(b.id, newRequestId())
      await api('/bundles/' + b.id + '/orders', 'POST', {
        expectedTotal: b.total,
        requestId: keys.get(b.id),
      })
      emit('ordered')
      toast('整包预订成功，等待接单')
    }
  } finally {
    busy.value = false
  }
}
onMounted(() => load())
</script>
<template>
  <div class="stack">
    <div class="season">
      <div class="grow">
        <h2 class="row"><GraduationCap />毕业季清仓</h2>
        <p>选 2 至 6 件在售商品，打包定价，一次面交。</p>
      </div>
      <button class="primary" @click="pick()">发布清仓包</button>
    </div>
    <div class="row tabs">
      <button :class="{ active: !mine }" @click="filter(false)">在售清仓包</button
      ><button :class="{ active: mine }" @click="filter(true)">我发布的</button>
    </div>
    <small v-if="mine"
      >有商品售罄、下架或标题、封面、价格发生变化时，组合将从在售区隐藏。可撤下后重新打包。</small
    >
    <div v-if="!page?.total" class="empty"><PackageOpen />暂时没有清仓包</div>
    <div class="bundles" v-else>
      <article class="stack pack" v-for="b in page.rows" :key="b.id">
        <div class="row between">
          <h3 class="grow">{{ b.title }}</h3>
          <small>{{
            b.state === 'OPEN' && b.endsAt <= Date.now() ? '已到期' : labels[b.state]
          }}</small>
        </div>
        <div class="row entry" v-for="line in b.lines" :key="line.itemId">
          <Cover :cover="line.cover" />
          <button v-if="!mine" class="grow link" @click="emit('inspect', line.itemId)">
            {{ line.title }}
          </button>
          <span v-else class="grow">{{ line.title }}</span
          ><small>¥{{ money(line.price) }} × 1</small>
        </div>
        <small>卖家 #{{ b.sellerId }} · {{ b.location }} · {{ date(b.endsAt) }} 截止</small>
        <div class="row between bar">
          <div>
            <strong class="price">¥{{ money(b.total) }}</strong> <s>¥{{ money(sum(b.lines)) }}</s>
          </div>
          <button
            class="soft"
            v-if="b.state === 'OPEN' && (user?.id === b.sellerId || user?.roleName === 'ADMIN')"
            @click="pending = { bundle: b, remove: true }"
          >
            撤下清仓包
          </button>
          <button
            class="primary"
            v-if="!mine && user?.id !== b.sellerId"
            @click="pending = { bundle: b, remove: false }"
          >
            打包购买
          </button>
        </div>
      </article>
    </div>
    <Pager v-if="page" :page="page.page" :size="page.size" :total="page.total" @change="load" />
  </div>
  <Modal v-if="picking" title="发布毕业清仓包" @close="reset">
    <form class="stack" @submit.prevent="publish">
      <small
        >选 2 至 6 件本人商品，每款 1
        件，支持跨页勾选。打包价低于单买合计。售出任一单品后，库存不足的组合会隐藏。</small
      >
      <div v-if="!picking.total">请先在市集发布至少两件商品。</div>
      <button
        type="button"
        v-for="i in picking.rows"
        class="row entry choice"
        :aria-pressed="chosen(i)"
        :disabled="i.stock === 0 || i.status !== 'ACTIVE'"
        @click="toggle(i)"
      >
        <Cover :cover="i.cover" /><span class="grow">{{ i.title }}</span
        ><span>¥{{ money(i.price) }} {{ chosen(i) ? '✓' : '＋' }}</span>
      </button>
      <Pager :page="picking.page" :size="picking.size" :total="picking.total" @change="pick" />
      <strong>已选 {{ selected.length }} 件 · 单买 ¥{{ money(total) }}</strong>
      <label
        >清仓包名称<input
          v-model.trim="title"
          placeholder="例如 宿舍开学套装"
          required
          maxlength="48"
      /></label>
      <label>统一面交地点<input v-model.trim="location" required maxlength="48" /></label>
      <div class="pair">
        <label
          >打包价（元）<input
            v-model.number="price"
            type="number"
            step=".01"
            min=".01"
            :max="Math.min(total - 0.01, 9999999.99).toFixed(2)"
            required
        /></label>
        <label
          >有效天数<input v-model.number="days" type="number" min="1" max="30" required
        /></label>
      </div>
      <button class="primary" :disabled="busy || selected.length < 2">确认发布清仓包</button>
    </form>
  </Modal>
  <Modal
    v-if="pending"
    :title="pending.remove ? '撤下清仓包' : '确认整包预订'"
    @close="pending = undefined"
  >
    <div class="stack">
      <h3>{{ pending.bundle.title }} · {{ pending.bundle.location }}</h3>
      <p v-for="line in pending.bundle.lines" :key="line.itemId">{{ line.title }} × 1</p>
      <small>{{
        pending.remove
          ? '撤下清仓包不影响单件商品的在售状态。'
          : '生成一张订单，打包价不叠加优惠。取消和售后按整包处理。'
      }}</small>
      <button class="primary" :disabled="busy" @click="confirm">
        {{ pending.remove ? '确认撤下' : '确认打包下单 · ¥' + money(pending.bundle.total) }}
      </button>
    </div>
  </Modal>
</template>
<style scoped>
.season {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 24px;
  border-radius: 18px;
  background: linear-gradient(108deg, #e0ebff, #e4f6ed);
  flex-wrap: wrap;
}
.season p {
  margin-top: 6px;
  color: #485674;
}
.bundles {
  display: grid;
  gap: 16px;
  grid-template-columns: repeat(auto-fit, minmax(min(340px, 100%), 1fr));
}
.pack {
  background: white;
  border: 1px solid var(--border);
  border-radius: 18px;
  padding: 20px;
  align-content: start;
}
.entry {
  text-align: left;
  min-width: 0;
  flex-wrap: nowrap !important;
}
.entry .grow {
  justify-content: flex-start;
  text-align: left;
  min-width: 0;
  overflow-wrap: anywhere;
}
.entry .cover {
  width: 44px;
  height: 42px;
  flex: none;
  border-radius: 8px;
  object-fit: cover;
}
.entry small {
  flex: none;
}
.choice {
  border: 1px solid var(--border);
  padding: 6px;
  border-radius: 12px;
}
.choice[aria-pressed='true'] {
  background: var(--light);
  border-color: var(--blue);
  color: var(--blue);
}
.bar {
  flex-wrap: wrap;
}
s {
  color: var(--muted);
}
</style>
