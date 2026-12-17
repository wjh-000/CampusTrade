<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import {
  Heart,
  MessageCircle,
  LayoutGrid,
  MonitorSmartphone,
  BookOpen,
  Coffee,
  Volleyball,
  Bike,
  Boxes,
  SlidersHorizontal,
  MapPin,
  ShoppingBag,
  PackageOpen,
  ArrowUpDown,
} from 'lucide-vue-next'
import {
  api,
  categories,
  qualities,
  states,
  date,
  money,
  toast,
  message,
  user,
  type Item,
  type Page,
} from './api'
import Cover from './Cover.vue'
import Carousel from './Carousel.vue'
import Modal from './Modal.vue'
import Editor from './Editor.vue'
import Pager from './Pager.vue'
import Reputation from './Reputation.vue'

const {
  mode,
  q = '',
  expireMinutes,
} = defineProps<{ mode: string; q?: string; expireMinutes?: number }>()
const emit = defineEmits<{ go: [string]; chat: [number]; login: []; changed: [] }>()
const icons = [LayoutGrid, MonitorSmartphone, BookOpen, Coffee, Volleyball, Bike, Boxes]
const tabs = { '': '全部', ...categories }
const filters = reactive({ category: '', quality: '', min: '', max: '', sort: 'NEWEST' })
const expanded = ref(false)
const page = ref<Page<Item>>({ rows: [], total: 0, page: 1, size: 8 })
const detail = ref<Item>()
const extra = ref('')
const reason = ref('')
const reporting = ref(false)
async function report() {
  if (!detail.value || reporting.value) return
  reporting.value = true
  try {
    await api('/reports/' + detail.value.id, 'POST', {
      version: detail.value.version,
      reason: reason.value,
    })
    extra.value = ''
    detail.value = undefined
    toast('举报已提交，进度可在「我的举报」查看')
  } finally {
    reporting.value = false
  }
}
const browsing = mode === 'market' || mode === 'favorites'
const saved = ref(false)
const saving = ref(false)
const edit = ref<Item>()
const quantity = ref(1)
const loading = ref(true)
const busy = ref(false)
const failed = ref(false)
let seq = 0
let requestId = ''

// 带序号防止快速切分类时，上一页的慢响应覆盖当前结果。
async function load(n = 1) {
  const current = ++seq
  loading.value = true
  failed.value = false
  const params = new URLSearchParams({ page: String(n), size: '8' })
  const publicView = mode === 'market'
  if (publicView) {
    for (const [key, value] of Object.entries({ q, ...filters })) {
      if (String(value) !== '') params.set(key, String(value))
    }
  }
  try {
    let result: Page<Item>
    if (
      publicView &&
      filters.sort === 'HOT' &&
      !q &&
      !filters.category &&
      !filters.quality &&
      filters.min === '' &&
      filters.max === ''
    ) {
      const rows = await api<Item[]>('/items/hot')
      result = { rows, total: rows.length, page: 1, size: 6 }
    } else {
      const path = publicView
        ? '/items'
        : mode === 'favorites'
          ? '/favorites'
          : mode === 'mine'
            ? '/me/items'
            : '/admin/items'
      result = await api<Page<Item>>(path + '?' + params)
    }
    if (current === seq) page.value = result
  } catch {
    if (current === seq) failed.value = true
  } finally {
    if (current === seq) loading.value = false
  }
}
function reset() {
  Object.assign(filters, { quality: '', category: '', min: '', max: '', sort: 'NEWEST' })
  load()
}
async function inspect(row: Item) {
  message.value = ''
  const [item, favorite] = await Promise.all([
    browsing ? api<Item>('/items/' + row.id) : row,
    user.value && browsing ? api<boolean>('/favorites/' + row.id) : false,
  ])
  saved.value = favorite
  detail.value = item
  quantity.value = 1
  requestId = crypto.randomUUID()
}
async function toggleFavorite(id: number, remove: boolean) {
  if (!user.value) {
    detail.value = undefined
    return emit('login')
  }
  if (saving.value) return
  saving.value = true
  try {
    const value = await api<boolean>('/favorites/' + id, remove ? 'DELETE' : 'PUT')
    if (detail.value?.id === id) saved.value = value
    if (mode === 'favorites') {
      if (detail.value?.id === id) detail.value = undefined
      await load(Math.max(1, page.value.page - (page.value.rows.length === 1 ? 1 : 0)))
    }
    toast(value ? '已收藏，降价时会收到通知' : '已移出收藏')
  } finally {
    saving.value = false
  }
}
async function contact(id: number) {
  if (!user.value) {
    detail.value = undefined
    return emit('login')
  }
  const room = await api<{ id: number }>('/chats?itemId=' + id, 'POST')
  emit('chat', room.id)
}
async function checkout() {
  if (!user.value) {
    detail.value = undefined
    emit('login')
    return
  }
  if (busy.value || !detail.value) return
  busy.value = true
  try {
    // 请求超时后保留同一请求号，只有改变购买意图才换号。
    await api('/orders', 'POST', {
      itemId: detail.value.id,
      quantity: quantity.value,
      expectedPrice: detail.value.price,
      requestId,
    })
    detail.value = undefined
    emit('changed')
    emit('go', 'orders')
    toast('已预留库存，等待卖家接单')
  } finally {
    busy.value = false
  }
}
function changeQuantity() {
  requestId = crypto.randomUUID()
}
async function change(row: Item) {
  const active = row.status !== 'ACTIVE'
  await api((mode === 'admin' ? '/admin' : '') + '/items/' + row.id + '?active=' + active, 'PATCH')
  await load(page.value.page)
  toast(active ? '商品已上架' : '商品已下架')
}
onMounted(() => load())
</script>
<template>
  <template v-if="mode === 'market'">
    <div class="toolbar row between">
      <div class="row tabs">
        <button
          v-for="(name, key, index) in tabs"
          :class="{ active: filters.category === key }"
          @click="
            () => {
              filters.category = key
              load()
            }
          "
        >
          <component :is="icons[index]" />{{ name }}
        </button>
      </div>
      <div class="row controls">
        <label class="sort"
          ><ArrowUpDown />
          <select aria-label="排序" v-model="filters.sort" @change="load()">
            <option value="NEWEST">最新发布</option>
            <option value="HOT">热门优先</option>
            <option value="LOW">价格升序</option>
            <option value="HIGH">价格降序</option>
          </select>
        </label>
        <button
          :class="{ current: expanded || filters.quality || filters.min || filters.max }"
          @click="expanded = !expanded"
        >
          <SlidersHorizontal />筛选
        </button>
      </div>
    </div>
    <form v-if="expanded" class="row filters" @submit.prevent="load()">
      <select aria-label="成色" v-model="filters.quality">
        <option value="">全部成色</option>
        <option v-for="(v, k) in qualities" :value="k">{{ v }}</option>
      </select>
      <input
        v-model="filters.min"
        type="number"
        min="0"
        step=".01"
        placeholder="最低价"
        aria-label="最低价"
      />
      <input
        v-model="filters.max"
        type="number"
        min="0"
        step=".01"
        placeholder="最高价"
        aria-label="最高价"
      />
      <button class="primary">应用筛选</button><button type="button" @click="reset">重置</button>
    </form>
    <p class="muted" v-if="filters.sort === 'HOT'">按成交件数排序，未设置筛选时展示前 6 件。</p>
  </template>
  <p v-if="mode === 'favorites'" class="section muted">
    收藏不占库存。在售商品降价时，你会收到站内通知。
  </p>
  <div v-if="loading || failed || !page.rows.length" class="empty">
    <PackageOpen />
    {{
      loading
        ? '加载中…'
        : failed
          ? '暂时无法获取列表'
          : mode === 'favorites'
            ? '还没有收藏，在商品详情点一下爱心吧'
            : '暂无符合条件的商品'
    }}
    <button class="link" v-if="!loading" @click="reset">{{ failed ? '重试' : '重新加载' }}</button>
  </div>
  <div class="cards" v-else>
    <article v-for="row in page.rows" :key="row.id">
      <div class="empty" v-if="mode === 'favorites' && row.status !== 'ACTIVE'">
        <PackageOpen />{{ row.title }} · #{{ row.id }}
      </div>
      <button v-else class="product" @click="inspect(row)">
        <div class="image">
          <Cover :cover="row.cover" /><span class="tag">{{
            mode === 'favorites' ? '#' + row.id : qualities[row.quality]
          }}</span>
        </div>
        <div class="copy">
          <h3>{{ row.title }}</h3>
          <div class="row between">
            <strong class="price"><small>¥</small>{{ money(row.price) }}</strong>
            <span class="status" v-if="mode !== 'market'"
              >{{ states[row.status] }} · {{ row.stock }} 件</span
            >
            <span v-else class="muted">{{ categories[row.category] }}</span>
          </div>
          <div v-if="mode !== 'favorites'" class="row between meta">
            <span><MapPin />{{ row.location }}</span
            ><time>{{ date(row.createdAt) }}</time>
          </div>
        </div>
      </button>
      <div v-if="mode === 'favorites'" class="actions row">
        <button class="link" :disabled="saving" @click="toggleFavorite(row.id, true)">
          <Heart fill="currentColor" />移出收藏
        </button>
      </div>
      <div v-else-if="mode !== 'market'" class="actions row">
        <button
          class="link"
          v-if="mode === 'mine'"
          :disabled="row.status === 'BLOCKED'"
          @click="edit = row"
        >
          编辑
        </button>
        <button
          class="link"
          :disabled="mode === 'mine' && row.status === 'BLOCKED'"
          @click="change(row)"
        >
          {{ row.status === 'ACTIVE' ? (mode === 'admin' ? '封禁下架' : '下架') : '重新上架' }}
        </button>
      </div>
    </article>
  </div>
  <Pager
    v-if="!failed"
    :page="page.page"
    :total="page.total"
    :size="page.size"
    @change="
      (n) => {
        load(n)
      }
    "
  />
  <Editor
    v-if="edit"
    :item="edit"
    @close="edit = undefined"
    @saved="
      () => {
        edit = undefined
        load(page.page)
        toast('已保存')
      }
    "
  />
  <Modal v-if="detail" title="商品详情" @close="detail = undefined">
    <div class="stack detail">
      <Carousel :images="[detail.cover, ...(detail.gallery || [])]" />
      <h2>{{ detail.title }}</h2>
      <div class="row between">
        <strong class="price">¥{{ money(detail.price) }}</strong>
        <span>{{ qualities[detail.quality] }} · 余 {{ detail.stock }} 件</span>
      </div>
      <p>{{ detail.description }}</p>
      <div class="muted row"><MapPin />{{ detail.location }} · 卖家 #{{ detail.sellerId }}</div>
      <div v-if="browsing && user && user.id !== detail.sellerId" class="row between">
        <button class="link" @click="extra = 'credit'">查看卖家信用</button>
        <button
          class="link red"
          @click="
            () => {
              reason = ''
              extra = 'report'
            }
          "
        >
          举报商品
        </button>
      </div>
      <div v-if="browsing && user?.id !== detail.sellerId" class="row">
        <button
          class="soft grow"
          :aria-pressed="saved"
          :disabled="saving"
          @click="toggleFavorite(detail.id, saved)"
        >
          <Heart :fill="saved ? 'currentColor' : 'none'" />{{ saved ? '已收藏' : '收藏' }}
        </button>
        <button class="soft grow" @click="contact(detail.id)"><MessageCircle />私聊卖家</button>
      </div>
      <template v-if="browsing && user?.id !== detail.sellerId && detail.stock">
        <form @submit.prevent="checkout" class="stack">
          <label
            >购买数量<input
              v-model.number="quantity"
              type="number"
              required
              min="1"
              :max="Math.min(detail.stock, 99)"
              @input="changeQuantity"
          /></label>
          <small>
            校内面交。卖家接单后可选模拟钱包支付，或保留线下付款。
            <template v-if="expireMinutes"
              >卖家需在下单后 {{ expireMinutes }} 分钟内接单，逾期自动取消。</template
            >
          </small>
          <button class="primary" :disabled="busy">
            <ShoppingBag />{{
              user ? '确认下单 · ¥' + money(quantity * detail.price) : '登录后购买'
            }}
          </button>
        </form>
      </template>
      <button
        v-else-if="mode === 'market' && user?.id === detail.sellerId"
        class="primary"
        @click="emit('go', 'mine')"
      >
        管理我的发布
      </button>
    </div>
  </Modal>

  <Modal
    v-if="detail && extra"
    :title="extra === 'credit' ? '卖家信用' : '举报商品'"
    @close="extra = ''"
  >
    <Reputation v-if="extra === 'credit'" :id="detail.sellerId" />
    <form v-else class="stack" @submit.prevent="report">
      <strong>{{ detail.title }} · #{{ detail.id }}</strong>
      <label
        >举报原因<textarea
          v-model.trim="reason"
          required
          maxlength="500"
          rows="4"
          placeholder="请说明虚假描述或其他具体问题，勿填写个人隐私"
        ></textarea>
      </label>
      <small>管理员将审核当前商品的信息，卖家不会收到举报人身份。</small>
      <button class="primary" :disabled="reporting">提交举报</button>
    </form>
  </Modal>
</template>
