<script setup lang="ts">
import { showWallet } from './api'
import { newRequestId } from './requestId'
import { defineAsyncComponent, ref, reactive, onMounted, computed } from 'vue'
import {
  Heart,
  History,
  Sparkles,
  Ticket,
  Store,
  School,
  GraduationCap,
  UsersRound,
  Megaphone,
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
  type Offer,
  type Seller,
  type Item,
  type Page,
} from './api'
import ListState from './ListState.vue'
const Showcase = defineAsyncComponent(() => import('./Showcase.vue'))
const Community = defineAsyncComponent(() => import('./Community.vue'))
const Graduation = defineAsyncComponent(() => import('./Graduation.vue'))
const Offers = defineAsyncComponent(() => import('./Offers.vue'))
const OfferEditor = defineAsyncComponent(() => import('./OfferEditor.vue'))
import Cover from './Cover.vue'
import Carousel from './Carousel.vue'
import Modal from './Modal.vue'
const Editor = defineAsyncComponent(() => import('./Editor.vue'))
import Pager from './Pager.vue'
const Reputation = defineAsyncComponent(() => import('./Reputation.vue'))

const {
  mode,
  initialItem,
  q = '',
  expireMinutes,
} = defineProps<{ initialItem?: number; mode: string; q?: string; expireMinutes?: number }>()
const emit = defineEmits<{ go: [string]; chat: [number]; login: []; changed: [] }>()
const icons = [LayoutGrid, MonitorSmartphone, BookOpen, Coffee, Volleyball, Bike, Boxes]
const tabs = { '': '全部', ...categories }
const filters = reactive({ category: '', quality: '', min: '', max: '', sort: 'NEWEST' })
const priceLabels = { min: '最低价', max: '最高价' } as const
const expanded = ref(false)
const requestedPage = ref(1)
const priceError = computed(() => {
  if (Number(filters.min) < 0) return '最低价不能小于 0'
  if (Number(filters.max) < 0) return '最高价不能小于 0'
  if (filters.min !== '' && filters.max !== '' && Number(filters.min) > Number(filters.max)) {
    return '最低价不能高于最高价，请调整其中一项'
  }
  return ''
})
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
const promoting = ref<Item>()
const feeds = {
  market: ['逛市集', Store],
  recommendations: ['猜你喜欢', Sparkles],
  history: ['浏览足迹', History],
  deals: ['领券秒杀', Ticket],
  school: ['同校好物', School],
  wants: ['求购广场', Megaphone],
  following: ['关注动态', UsersRound],
  graduation: ['毕业季', GraduationCap],
  soldOut: ['售罄候补', PackageOpen],
} as const
const feed = ref<keyof typeof feeds>('market')
const seller = ref<Seller>()
const following = ref(false)
async function follow() {
  const profile = seller.value
  if (!profile || following.value) return
  following.value = true
  try {
    profile.following = await api<boolean>(
      '/community/follows/' + profile.id,
      profile.following ? 'DELETE' : 'PUT',
    )
    profile.followers += profile.following ? 1 : -1
    toast(profile.following ? '已关注，上新时会收到通知' : '已取消关注')
  } finally {
    following.value = false
  }
}
const community = computed(() =>
  feed.value === 'school' || feed.value === 'following' || feed.value === 'wants'
    ? feed.value
    : undefined,
)
const standalone = computed(
  () =>
    feed.value === 'soldOut' ||
    Boolean(community.value) ||
    feed.value === 'graduation' ||
    feed.value === 'deals',
)
function ordered() {
  emit('changed')
  emit('go', 'orders')
}
const offers = ref<Offer[]>([])
const chosen = ref<number>()
const selected = computed(() => offers.value.find((o) => o.id === chosen.value))
const subtotal = computed(() => Math.round((detail.value?.price ?? 0) * 100) * quantity.value)
const payable = computed(
  () => (subtotal.value - Math.round((selected.value?.discount ?? 0) * 100)) / 100,
)
const invalid = computed(
  () =>
    !!selected.value &&
    (subtotal.value < Math.round(selected.value.minSpend * 100) || payable.value <= 0),
)
const confirming = ref(false)
function switchFeed(next: keyof typeof feeds) {
  if (next !== 'market' && !user.value) return emit('login')
  feed.value = next
  confirming.value = false
  load()
}
async function clearHistory() {
  await api('/me/history', 'DELETE')
  confirming.value = false
  await load()
  toast('已清空自己的浏览足迹')
}
async function claim(o: Offer) {
  if (busy.value) return
  busy.value = true
  try {
    await api('/promotions/' + o.id + '/claim', 'PUT')
    if (offers.value.includes(o)) {
      o.held = true
      chosen.value = o.id
      changeOffer()
    }
    toast('已领券，已为本单选中')
  } finally {
    busy.value = false
  }
}
function changeOffer() {
  if (selected.value?.kind === 'FLASH') quantity.value = 1
  changeQuantity()
}
const quantity = ref(1)
const loading = ref(true)
const busy = ref(false)
const failed = ref(false)
let seq = 0
let requestId = ''

// 带序号防止快速切分类时，上一页的慢响应覆盖当前结果。
async function load(n = 1) {
  if (mode === 'market' && feed.value === 'market' && priceError.value) {
    expanded.value = true
    return
  }
  requestedPage.value = n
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
    if (standalone.value) return
    if (feed.value !== 'market') {
      const rows = await api<Item[]>('/me/' + feed.value)
      result = { rows, total: rows.length, page: 1, size: 40 }
    } else if (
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
        ? q
          ? '/items/discover'
          : '/items'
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
let detailSeq = 0
async function inspect(row: Item | Offer | number, preferred?: number) {
  message.value = ''
  const version = ++detailSeq
  const id = typeof row === 'number' ? row : 'itemId' in row ? row.itemId : row.id
  // 收藏夹只返回列表摘要。按实际详情里的卖家编号查询名片，清仓包也只需读取一次详情。
  const item =
    browsing || typeof row === 'number' || 'itemId' in row ? await api<Item>('/items/' + id) : row
  if (version !== detailSeq) return
  const personalized = browsing && user.value && user.value.id !== item.sellerId
  // 名片不决定成交价。并行读取，响应慢时先展示商品和已核实的优惠。
  const profile = personalized
    ? api<Seller>('/community/sellers/' + item.sellerId).catch(() => undefined)
    : undefined
  const [favorite, promos, position] = await Promise.all([
    user.value && browsing ? api<boolean>('/favorites/' + id) : false,
    personalized ? api<Page<Offer>>('/promotions?itemId=' + id) : undefined,
    personalized ? api<number>('/waiting/' + id) : 0,
    // 足迹写入失败不阻塞看商品。等待响应可避免立即切到足迹页时读到旧列表。
    personalized ? api('/me/history/' + id, 'PUT').catch(() => undefined) : undefined,
  ])
  if (version !== detailSeq) return
  const now = Date.now()
  offers.value = (promos?.rows ?? []).filter(
    (o) => !o.used && (o.held || o.remaining > 0) && now >= o.startsAt && now < o.endsAt,
  )
  chosen.value = offers.value.find((o) => o.id === preferred && (o.held || o.kind === 'FLASH'))?.id
  if (preferred && !chosen.value && personalized) {
    toast('此优惠当前不可用，未选中优惠，请确认价格')
  }
  place.value = position
  bidAmount.value = undefined
  seller.value = undefined
  saved.value = favorite
  detail.value = item
  quantity.value = 1
  requestId = newRequestId()
  if (profile) {
    const result = await profile
    if (version === detailSeq && detail.value?.id === id) seller.value = result
  }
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
      promotionId: chosen.value,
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
  requestId = newRequestId()
}
async function change(row: Item) {
  const active = row.status !== 'ACTIVE'
  await api((mode === 'admin' ? '/admin' : '') + '/items/' + row.id + '?active=' + active, 'PATCH')
  await load(page.value.page)
  toast(active ? '商品已上架' : '商品已下架')
}
const place = ref(0)
const bidAmount = ref<number>()
async function join() {
  if (!detail.value || busy.value) return
  const item = detail.value.id
  busy.value = true
  try {
    const next = await api<number>('/waiting/' + item + '?join=' + !place.value, 'PUT')
    if (detail.value?.id === item) place.value = next
    toast(next ? '已加入候补，到货后站内通知' : '已退出候补')
  } finally {
    busy.value = false
  }
}
async function offerPrice() {
  if (!detail.value || busy.value) return
  busy.value = true
  try {
    await api('/bids', 'POST', { itemId: detail.value.id, amount: bidAmount.value })
    extra.value = ''
    toast('报价已发送，请到订单 → 我的议价查看')
  } finally {
    busy.value = false
  }
}
onMounted(() => {
  load()
  if (initialItem) inspect(initialItem)
})
</script>
<template>
  <div v-if="mode === 'market' && !q" class="feeds" aria-label="市集频道">
    <button
      v-for="([label, icon], key) in feeds"
      :key="key"
      :aria-pressed="feed === key"
      @click="switchFeed(key)"
    >
      <component :is="icon" />{{ label }}
    </button>
  </div>
  <div v-if="feed === 'history'" class="row between section">
    <span class="muted">仅自己可见 · 最近浏览的 40 件在售商品</span>
    <button v-if="page.rows.length" class="link red" @click="confirming = true">清空足迹</button>
  </div>
  <Modal v-if="confirming" title="清空浏览足迹" @close="confirming = false">
    <div class="stack">
      将删除你的全部浏览记录，保留收藏和订单。<button class="primary" @click="clearHistory">
        确认清空
      </button>
    </div>
  </Modal>
  <p class="section muted" v-if="feed === 'recommendations'">
    参考你近 30 天浏览的品类、收藏、相似用户的共同收藏和已完成订单。暂无偏好时，优先展示热门商品。
  </p>
  <Showcase v-if="feed === 'soldOut'" @inspect="inspect" />
  <Community v-if="community" :key="community" :mode="community" @inspect="inspect" />
  <Graduation v-if="feed === 'graduation'" @ordered="ordered" @inspect="inspect" />
  <Offers v-if="feed === 'deals'" @show="(o) => inspect(o, o.id)" />
  <template v-if="mode === 'market' && feed === 'market'">
    <div class="toolbar row between">
      <div class="row tabs">
        <button
          v-for="(name, key, index) in tabs"
          :class="{ active: filters.category === key }"
          :aria-pressed="filters.category === key"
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
            <option value="NEWEST">{{ q ? '综合排序' : '最新发布' }}</option>
            <option value="HOT">热门优先</option>
            <option value="LOW">价格升序</option>
            <option value="HIGH">价格降序</option>
          </select>
        </label>
        <button
          :aria-expanded="expanded"
          :class="{ current: expanded || filters.quality || filters.min !== '' || filters.max !== '' }"
          @click="expanded = !expanded"
        >
          <SlidersHorizontal />筛选
        </button>
      </div>
    </div>
    <form v-if="expanded" class="row filters" @submit.prevent="load()">
      <label>成色
        <select aria-label="成色" v-model="filters.quality">
          <option value="">全部成色</option>
          <option v-for="(v, k) in qualities" :value="k">{{ v }}</option>
        </select>
      </label>
      <label v-for="(label, key) in priceLabels" :key="key">{{ label }}（元）
        <input
          v-model="filters[key]"
          :aria-invalid="!!priceError"
          :aria-describedby="priceError ? 'price-error' : undefined"
          type="number"
          inputmode="decimal"
          min="0"
          step=".01"
          placeholder="不限"
          :aria-label="label"
        />
      </label>
      <button class="primary">应用筛选</button><button type="button" @click="reset">重置</button>
      <span v-if="priceError" id="price-error" class="alert" role="alert">{{ priceError }}</span>
    </form>
    <p class="muted" v-if="filters.sort === 'HOT'">按成交件数排序，未设置筛选时展示前 6 件。</p>
  </template>
  <p v-if="mode === 'favorites'" class="section muted">
    收藏不占库存。在售商品降价时，你会收到站内通知。
  </p>
  <template v-if="!standalone">
    <div class="cards skeleton" v-if="loading" role="status" aria-label="正在加载商品">
      <article v-for="n in 6" :key="n" aria-hidden="true"><div class="cover"></div><div class="copy"><i></i><i></i></div></article>
    </div>
    <ListState
      v-else-if="failed || !page.rows.length"
      :loading="loading"
      :failed="failed"
      :empty="
        mode === 'favorites'
          ? '还没有收藏，在商品详情点一下爱心吧'
          : feed === 'history'
            ? '还没有浏览足迹'
            : '暂无符合条件的商品'
      "
      @retry="load(requestedPage)"
      ><PackageOpen
    /></ListState>
    <div class="cards" v-else>
      <article v-for="(row, index) in page.rows" :key="row.id">
        <div class="empty" v-if="mode === 'favorites' && row.status !== 'ACTIVE'">
          <PackageOpen />{{ row.title }} · #{{ row.id }}
        </div>
        <button v-else class="product" @click="inspect(row)">
          <div class="image">
            <Cover :cover="row.cover" :eager="index < 2" /><span class="tag">{{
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
            v-if="mode === 'mine' && row.status === 'ACTIVE' && row.stock && row.price > 0.01"
            @click="promoting = row"
          >
            设置优惠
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
  </template>
  <OfferEditor v-if="promoting" :item="promoting" @close="promoting = undefined" />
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
      <div v-if="seller" class="row between">
        <span
          >{{ seller.nickname }}
          <small v-if="seller.verified" class="current">校园已认证</small></span
        >
        <button class="link" :disabled="following" @click="follow">
          {{ seller.following ? '取消关注' : '关注卖家' }}
        </button>
      </div>
      <div v-if="browsing && user && user.id !== detail.sellerId" class="row between">
        <button class="link" v-if="seller" @click="extra = 'profile'">卖家主页</button>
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
      <div class="row between" v-if="seller && (!detail.stock || place)">
        <small>{{ place ? '候补第 ' + place + ' 位' : '到货按顺序通知，不预留库存' }}</small>
        <button class="soft" :disabled="busy" @click="join">
          {{ place ? '退出候补' : '加入候补' }}
        </button>
      </div>
      <button
        v-if="seller && detail.stock && detail.price > 0.01"
        class="soft"
        @click="extra = 'bid'"
      >
        我要议价
      </button>
      <template v-if="browsing && user?.id !== detail.sellerId && detail.stock">
        <form @submit.prevent="checkout" class="stack">
          <div class="stack savings" v-if="offers.length">
            <label
              >本单优惠<select v-model="chosen" @change="changeOffer" :disabled="busy">
                <option :value="undefined">不使用优惠</option>
                <option
                  v-for="o in offers.filter((x) => x.kind === 'FLASH' || x.held)"
                  :key="o.id"
                  :value="o.id"
                >
                  {{ o.kind === 'FLASH' ? '秒杀 · 限一件' : '优惠券'
                  }}{{ o.minSpend ? ' · 满 ¥' + money(o.minSpend) : '' }} · 减 ¥{{
                    money(o.discount)
                  }}
                </option>
              </select></label
            >
            <button
              v-for="o in offers.filter((x) => x.kind === 'COUPON' && !x.held)"
              :key="o.id"
              :disabled="busy"
              type="button"
              class="link"
              @click="claim(o)"
            >
              领取{{ o.minSpend ? '满 ¥' + money(o.minSpend) : '' }}减 ¥{{ money(o.discount) }} 券
            </button>
            <small v-if="selected"
              >已减 ¥{{ money(selected.discount) }} · {{ date(selected.endsAt) }} 结束 ·
              每单限一种优惠</small
            >
            <small v-if="invalid" class="red">未达到优惠条件，请调整数量或取消使用优惠。</small>
          </div>
          <label
            >购买数量<input
              v-model.number="quantity"
              type="number"
              required
              min="1"
              :max="Math.min(detail.stock, 99)"
              :disabled="busy || selected?.kind === 'FLASH'"
              @input="changeQuantity"
          /></label>
          <small>
            校内面交。{{ showWallet ? '卖家接单后可选模拟钱包支付，或保留线下付款。' : '请当面验货，平台不收款，请勿提前转账。' }}
            <template v-if="expireMinutes"
              >卖家需在下单后 {{ expireMinutes }} 分钟内接单，逾期自动取消。</template
            >
          </small>
          <button class="primary checkout" :disabled="busy || invalid">
            <ShoppingBag />{{
              invalid ? '暂不可用此优惠' : user ? '确认下单 · ¥' + money(payable) : '登录后购买'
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
    :title="
      extra === 'bid'
        ? '单件议价'
        : extra === 'profile'
          ? '卖家主页'
          : extra === 'credit'
            ? '卖家信用'
            : '举报商品'
    "
    @close="extra = ''"
  >
    <Reputation v-if="extra === 'credit'" :id="detail.sellerId" />
    <div v-else-if="extra === 'profile' && seller" class="stack">
      <div class="row between">
        <strong>{{ seller.nickname }} · {{ seller.followers }} 人关注</strong>
        <button class="link" :disabled="following" @click="follow">
          {{ seller.following ? '取消关注' : '关注卖家' }}
        </button>
      </div>
      <Showcase
        :seller="seller.id"
        @inspect="
          (id) => {
            extra = ''
            inspect(id)
          }
        "
      />
      <Reputation :id="seller.id" />
    </div>
    <form v-else-if="extra === 'bid'" class="stack" @submit.prevent="offerPrice">
      <strong>{{ detail.title }} · 标价 ¥{{ money(detail.price) }}</strong>
      <label
        >我的报价（元）<input
          type="number"
          required
          min="0.01"
          :max="(detail.price - 0.01).toFixed(2)"
          step="0.01"
          v-model.number="bidAmount"
      /></label>
      <small>24 小时内有效，限一件，不锁库存，不能叠加优惠。进度在订单 → 我的议价。</small>
      <button class="primary" :disabled="busy">发送报价</button>
    </form>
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

<style scoped>
.feeds {
  display: grid;
  grid-template-columns: repeat(9, minmax(0, 1fr));
  gap: 6px;
  margin: 22px 0;
  padding: 5px;
  background: white;
  border: 1px solid var(--border);
  border-radius: 16px;
  width: 100%;
  max-width: 100%;
}
.feeds button {
  padding: 12px 2px;
  white-space: nowrap;
  border-radius: 11px;
  font-weight: 600;
}
.feeds button[aria-pressed='true'] {
  color: white;
  background: var(--blue);
}
.checkout {
  position: sticky;
  bottom: 10px;
  box-shadow: 0 0 0 10px white;
}
.savings {
  padding: 14px;
  background: var(--light);
  border-radius: 14px;
}
@media (max-width: 980px) {
  .feeds {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 620px) {
  .feeds {
    width: 100%;
    gap: 0;
  }
  .feeds button {
    flex: 1;
    padding: 9px 1px;
    font-size: 13px;
    flex-direction: column;
  }
}
</style>
