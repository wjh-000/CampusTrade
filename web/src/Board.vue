<script setup lang="ts">
import { ref, onMounted, watch } from 'vue'
import { Bell, Inbox } from 'lucide-vue-next'
import {
  api,
  date,
  states,
  money,
  toast,
  type Order,
  type Account,
  type Notice,
  type Page,
} from './api'
import Market from './Market.vue'
import Pager from './Pager.vue'
import Cover from './Cover.vue'
import Modal from './Modal.vue'
import MeetingPanel from './MeetingPanel.vue'
import OrderTools from './OrderTools.vue'
import Enrollment from './Enrollment.vue'
import Insights from './Insights.vue'
import Reports from './Reports.vue'
import SupportQueue from './SupportQueue.vue'

const { view, refresh } = defineProps<{ view: string; refresh: number }>()
const emit = defineEmits<{ changed: []; chat: [number]; wallet: [] }>()
const admin = view === 'admin'
const tabs = admin
  ? ['用户管理', '商品管理', '订单管理', '售后仲裁', '举报审核', '运营看板', '校园认证']
  : ['我买到的', '我卖出的']
const tab = ref(0)
const orders = ref<Order[]>([])
const accounts = ref<Account[]>([])
const notices = ref<Notice[]>([])
const page = ref(1)
const total = ref(0)
const pending = ref<{ path: string; label: string; method: string }>()
const loading = ref(false)
let revision = 0
async function load(n = 1) {
  if (admin && ![0, 2].includes(tab.value)) {
    revision++
    return
  }
  const id = ++revision
  const url =
    view === 'notices'
      ? '/notices?'
      : admin
        ? tab.value === 0
          ? '/admin/users?'
          : '/admin/orders?'
        : '/orders?selling=' + (tab.value === 1) + '&'
  loading.value = true
  try {
    const result = await api<Page<Account | Notice | Order>>(url + 'page=' + n)
    if (id !== revision) return
    total.value = result.total
    page.value = n
    if (view === 'notices') notices.value = result.rows as Notice[]
    else if (admin && !tab.value) accounts.value = result.rows as Account[]
    else orders.value = result.rows as Order[]
  } finally {
    if (id === revision) loading.value = false
  }
}
async function contact(id: number) {
  const room = await api<{ id: number }>('/chats/orders/' + id, 'POST')
  emit('chat', room.id)
}
function ask(path: string, label: string, method = 'POST') {
  pending.value = { path, label, method }
}
async function confirm() {
  const action = pending.value
  pending.value = undefined
  if (!action) return
  await api(action.path, action.method)
  await load(page.value)
  emit('changed')
  toast('操作成功')
}
function refreshOrders() {
  load(page.value)
  emit('changed')
}
async function read(id?: number) {
  await api('/notices/read' + (id ? '?id=' + id : ''), 'PATCH')
  emit('changed')
  load(page.value)
}
watch(
  () => refresh,
  () => load(page.value),
)
onMounted(() => load())
</script>
<template>
  <div class="row tabs section" :class="{ 'admin-tabs': admin }" v-if="view !== 'notices'">
    <button
      v-for="(name, i) in tabs"
      :class="{ active: i === tab }"
      @click="
        () => {
          tab = i
          load()
        }
      "
    >
      {{ name }}
    </button>
    <button v-if="!admin" class="current" @click="emit('wallet')">我的钱包</button>
  </div>
  <div v-else class="section row between">
    <span>共 {{ total }} 条交易通知</span><button class="link" @click="read()">全部已读</button>
  </div>
  <Market v-if="admin && tab === 1" :key="refresh" mode="admin" />
  <SupportQueue v-else-if="admin && tab === 3" :key="refresh" />
  <Reports v-else-if="admin && tab === 4" :key="refresh" admin />
  <Insights v-else-if="admin && tab === 5" :key="refresh" />
  <Enrollment v-else-if="admin && tab === 6" :key="refresh" admin />
  <template v-else>
    <div class="empty" v-if="loading || !total">
      <Inbox />{{ loading ? '加载中…' : '这里还没有记录' }}
    </div>
    <div class="list" v-else-if="view === 'notices'">
      <div class="record" v-for="n in notices" :key="n.id">
        <Bell :class="{ current: !n.seen }" />
        <div class="grow">
          <h3>{{ n.body }}</h3>
          <small>{{ date(n.createdAt) }}</small>
        </div>
        <button v-if="!n.seen" class="link" @click="read(n.id)">标为已读</button
        ><small v-else>已读</small>
      </div>
    </div>
    <div class="list" v-else-if="admin && tab === 0">
      <div v-for="a in accounts" class="record" :key="a.id">
        <div class="grow">
          <h3>#{{ a.id }} · {{ a.nickname }}（{{ a.username }}）</h3>
          <small
            >{{ a.campus }} · {{ a.roleName === 'ADMIN' ? '管理员' : '普通用户' }} ·
            {{ a.enabled ? '正常' : '停用' }}</small
          >
        </div>
        <button
          v-if="a.roleName !== 'ADMIN'"
          class="soft"
          @click="
            ask(
              '/admin/users/' + a.id + '?enabled=' + !a.enabled,
              a.enabled ? '停用账号' : '启用账号',
              'PATCH',
            )
          "
        >
          {{ a.enabled ? '停用' : '启用' }}
        </button>
      </div>
    </div>
    <div v-else class="list">
      <div v-for="o in orders" :key="o.id" class="record">
        <Cover :cover="o.cover" class="thumb" />
        <div class="grow">
          <small
            >订单 #{{ o.id }} · {{ date(o.createdAt) }} · 买家 #{{ o.buyerId }} / 卖家 #{{
              o.sellerId
            }}</small
          >
          <h3>{{ o.title }} × {{ o.quantity }}　¥{{ money(o.total) }}</h3>
          <div class="muted" v-if="o.bundleLines?.length">
            整包明细 · {{ o.bundleLines.map((l) => l.title + ' × 1').join('、') }}
          </div>
          <span class="current" v-if="o.info?.discount"
            >{{ o.info.promotionKind === 'FLASH' ? '限时秒杀' : '单品券' }} · 已减 ¥{{
              money(o.info.discount)
            }}</span
          >
          <small
            >{{ o.meeting ? '原定地点' : '面交' }} · {{ o.location }}
            {{ o.status === 'PENDING' ? ' · 接单截止 ' + date(o.expiresAt) : '' }}</small
          >
        </div>
        <span class="status">{{ states[o.status] }}</span>
        <div class="row order-actions" v-if="['PENDING', 'ACCEPTED'].includes(o.status)">
          <button v-if="!admin" class="link" @click="contact(o.id)">联系对方</button>
          <button
            class="soft"
            @click="
              ask(
                admin ? '/admin/orders/' + o.id + '/cancel' : '/orders/' + o.id + '/CANCEL',
                '取消订单',
              )
            "
          >
            取消订单
          </button>
          <button
            v-if="!admin && tab === 1 && o.status === 'PENDING'"
            class="primary"
            @click="ask('/orders/' + o.id + '/ACCEPT', '接单')"
          >
            接单
          </button>
          <button
            v-if="!admin && tab === 0 && o.status === 'ACCEPTED'"
            class="primary"
            @click="
              ask(
                '/orders/' + o.id + '/COMPLETE',
                o.info?.payment
                  ? '确认收货，开始 7 天售后保护（已模拟支付）'
                  : '确认已线下付款并收货',
              )
            "
          >
            确认收货
          </button>
        </div>
        <MeetingPanel
          v-if="!admin && o.status === 'ACCEPTED'"
          :order="o"
          @changed="refreshOrders"
        />
        <OrderTools
          v-if="!admin && (o.status === 'COMPLETED' || o.status === 'ACCEPTED' || o.info?.payment)"
          :order="o"
          @changed="refreshOrders"
          @wallet="emit('wallet')"
        />
      </div>
    </div>
    <Pager :total="total" :page="page" :size="10" @change="load" />
  </template>
  <Modal v-if="pending" title="确认操作" @close="pending = undefined">
    <div class="stack">
      <p>确定要{{ pending.label }}吗？</p>
      <button class="primary" @click="confirm">确认</button>
    </div>
  </Modal>
</template>

<style scoped>
@media (max-width: 640px) {
  .admin-tabs {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 6px;
    background: white;
    border-radius: 14px;
    padding: 6px;
  }
}
</style>
