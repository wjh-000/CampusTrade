<script setup lang="ts">
import { showWallet } from './api'
import { ref, onMounted, watch } from 'vue'
import { Bell, Inbox } from 'lucide-vue-next'
import { api, date, states, money, toast, type Order, type Notice, type Page } from './api'
import AdminUsers from './AdminUsers.vue'
import Operations from './Operations.vue'
import CachePanel from './CachePanel.vue'
import ListState from './ListState.vue'
import Timeline from './Timeline.vue'
import Bargains from './Bargains.vue'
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
const emit = defineEmits<{ changed: []; chat: [number]; wallet: []; item: [number] }>()
const admin = view === 'admin'
const tabs = admin
  ? [
      '用户管理',
      '商品管理',
      '订单管理',
      '售后仲裁',
      '举报审核',
      '运营看板',
      '校园认证',
      '面交超时',
      '交易核对',
      '操作审计',
      '风险复核',
      '缓存监测',
    ]
  : ['我买到的', '我卖出的', '我的议价']
const tab = ref(0)
const detailId = ref<number>()
const late = ref<{ id: number; title: string; deadline: number; verified: boolean }[]>([])
function open(n: Notice) {
  if (!n.seen) read(n.id)
  if (n.orderId) detailId.value = n.orderId
  else if (n.itemId) emit('item', n.itemId)
}
const orders = ref<Order[]>([])
const failed = ref(false)
const notices = ref<Notice[]>([])
const page = ref(1)
const total = ref(0)
const pending = ref<{ path: string; label: string; method: string }>()
const loading = ref(false)
let revision = 0
async function load(n = 1) {
  if (admin && tab.value === 7) late.value = await api<typeof late.value>('/admin/overdue')
  if ((admin && tab.value !== 2) || (!admin && tab.value === 2)) {
    revision++
    return
  }
  const id = ++revision
  const url =
    view === 'notices'
      ? '/notices?'
      : admin
        ? '/admin/orders?'
        : '/orders?selling=' + (tab.value === 1) + '&'
  failed.value = false
  loading.value = true
  try {
    const result = await api<Page<Notice | Order>>(url + 'page=' + n)
    if (id !== revision) return
    total.value = result.total
    page.value = n
    if (view === 'notices') notices.value = result.rows as Notice[]
    else orders.value = result.rows as Order[]
  } catch {
    if (id === revision) failed.value = true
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
  <div :class="{ workspace: admin }">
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
      <button v-if="showWallet && !admin" class="current" @click="emit('wallet')">我的钱包</button>
    </div>
    <div v-else class="section row between">
      <span>共 {{ total }} 条交易通知</span><button class="link" @click="read()">全部已读</button>
    </div>
    <div class="board-content">
      <Timeline
        v-if="detailId"
        :id="detailId"
        @close="detailId = undefined"
        @changed="refreshOrders"
      />
      <AdminUsers v-if="admin && !tab" :key="refresh" />
      <CachePanel v-else-if="admin && tab === 11" :key="refresh" />
      <Operations v-else-if="admin && tab >= 8" :key="tab * 100000 + refresh" :tab="tab" />
      <Bargains
        v-else-if="!admin && tab === 2"
        :key="refresh"
        @ordered="
          () => {
            tab = 0
            refreshOrders()
          }
        "
      />
      <div class="list" v-else-if="admin && tab === 7">
        <p class="muted">仅提醒，不自动退款。核实实际交接后再处理。按到期时间展示前 100 单。</p>
        <div class="empty" v-if="!late.length">暂无超时面交</div>
        <div class="record" v-for="row in late" :key="row.id">
          <strong class="grow">#{{ row.id }} · {{ row.title }}</strong>
          <small>{{ date(row.deadline) }} · {{ row.verified ? '已核验' : '未核验' }}</small>
          <button class="link" @click="detailId = row.id">查看进度</button>
          <button
            class="soft"
            @click="ask('/admin/orders/' + row.id + '/cancel', '经核实后取消订单并退回模拟款')"
          >
            取消异常单
          </button>
        </div>
      </div>
      <Market v-else-if="admin && tab === 1" :key="refresh" mode="admin" />
      <SupportQueue v-else-if="admin && tab === 3" :key="refresh" />
      <Reports v-else-if="admin && tab === 4" :key="refresh" admin />
      <Insights v-else-if="admin && tab === 5" :key="refresh" />
      <Enrollment v-else-if="admin && tab === 6" :key="refresh" admin />
      <template v-else>
        <ListState
          v-if="loading || failed || !total"
          :loading="loading"
          :failed="failed"
          @retry="load()"
          ><Inbox
        /></ListState>
        <div class="list" v-else-if="view === 'notices'">
          <div class="record" v-for="n in notices" :key="n.id">
            <Bell :class="{ current: !n.seen }" />
            <div class="grow">
              <button class="notice-target" v-if="n.orderId || n.itemId" @click="open(n)">
                {{ n.body }}
                <span class="current">{{ n.orderId ? '查看订单' : '查看商品' }} ↗</span>
              </button>
              <h3 v-else>{{ n.body }}</h3>
              <small>{{ date(n.createdAt) }}</small>
            </div>
            <button v-if="!n.seen" class="link" @click="read(n.id)">标为已读</button
            ><small v-else>已读</small>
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
            <button class="link" @click="detailId = o.id">
              {{ o.status === 'ACCEPTED' && !admin ? '面交与取货码' : '订单时间线' }}
            </button>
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
              v-if="
                !admin && (o.status === 'COMPLETED' || o.status === 'ACCEPTED' || o.info?.payment)
              "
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
    </div>
  </div>
</template>

<style scoped>
.board-content {
  min-width: 0;
}
@media (min-width: 960px) {
  .workspace {
    display: grid;
    grid-template-columns: 175px minmax(0, 1fr);
    align-items: start;
    gap: 24px;
  }
  .admin-tabs {
    position: sticky;
    top: 90px;
    display: flex;
    flex-direction: column;
    align-items: stretch;
    border-radius: 18px;
    background: white;
    border: 1px solid var(--border);
    padding: 10px;
    margin: 0;
  }
  .admin-tabs button {
    justify-content: flex-start;
    text-align: left;
  }
}

.notice-target {
  display: block;
  text-align: left;
  line-height: 1.65;
  padding: 0;
  font-weight: 600;
  white-space: normal;
  overflow-wrap: anywhere;
}
.tabs {
  flex-wrap: wrap;
}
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
