<script setup lang="ts">
import { defineAsyncComponent, ref, onMounted, onUnmounted, reactive, watch } from 'vue'
import {
  Bell,
  Heart,
  MessagesSquare,
  ClipboardList,
  Search,
  Store,
  ShieldCheck,
  RefreshCw,
  UserRound,
  Plus,
  X,
} from 'lucide-vue-next'
import { config, showWallet, type PublicConfig, api, user, toast, message, clearSession, type Account } from './api'
const Enrollment = defineAsyncComponent(() => import('./Enrollment.vue'))
const HelpDesk = defineAsyncComponent(() => import('./HelpDesk.vue'))
import Modal from './Modal.vue'
import { campuses } from './api'
import Market from './Market.vue'
const Editor = defineAsyncComponent(() => import('./Editor.vue'))
const Board = defineAsyncComponent(() => import('./Board.vue'))
const ChatPanel = defineAsyncComponent(() => import('./ChatPanel.vue'))
const WalletPanel = defineAsyncComponent(() => import('./WalletPanel.vue'))
const Reports = defineAsyncComponent(() => import('./Reports.vue'))
const Reputation = defineAsyncComponent(() => import('./Reputation.vue'))
import { useChat } from './useChat'

const view = ref('market')
const headings: Record<string, string> = {
  orders: '我的订单',
  favorites: '我的收藏',
  notices: '消息中心',
  chats: '消息中心',
  mine: '我的发布',
  admin: '管理工作台',
  wallet: '我的钱包',
  reputation: '我的信用',
  reports: '我的举报',
  enrollment: '校园认证',
  help: '校园助手',
}
const modal = ref('')
const suggestions = ref<string[]>([])
let debounce = 0
watch(
  () => query.value,
  (text) => {
    window.clearTimeout(debounce)
    suggestions.value = []
    if (text.trim() && text !== submitted.value)
      debounce = window.setTimeout(async () => {
        const result = await api<string[]>('/items/suggest?q=' + encodeURIComponent(text)).catch(() => [])
        if (query.value === text) suggestions.value = result
      }, 240)
  },
)
const avatar = ref('')
let avatarRevision = 0
async function refreshAvatar() {
  const id = ++avatarRevision
  URL.revokeObjectURL(avatar.value)
  avatar.value = ''
  if (!user.value) return
  const res = await fetch('/api/me/avatar', {
    headers: { Authorization: 'Bearer ' + sessionStorage.getItem('ct-token') },
    cache: 'no-store',
  })
  if (res.status === 200) {
    const blob = await res.blob()
    if (id === avatarRevision) avatar.value = URL.createObjectURL(blob)
  }
}
async function uploadAvatar(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  input.value = ''
  const data = new FormData()
  data.append('file', file)
  await api('/me/avatar', 'POST', data)
  await refreshAvatar()
  toast('头像已更新')
}
watch(() => user.value?.id, () => refreshAvatar().catch(() => { /* 网络失败时保留昵称首字 */ }))
const query = ref('')
const submitted = ref('')
const revision = ref(0)
const inviteCode = ref('')
const unread = ref(0)
const chatCount = ref(0)
const selected = ref<number>()
const { signal, online } = useChat()
let counterVersion = 0
watch(signal, refreshCount)

function chat(id: number) {
  go('chats')
  selected.value = id
}
const busy = ref(false)
const credentials = reactive({ username: '', password: '', nickname: '', campus: '' })
let timer: number

const initialItem = ref<number>()
function visitItem(id: number) {
  go('market')
  initialItem.value = id
}
function go(target: string) {
  initialItem.value = undefined
  message.value = ''
  modal.value = ''
  if (!user.value && target !== 'market') return openAccount()
  if (target === 'publish') {
    modal.value = 'publish'
    return
  }
  if (target !== 'market') submitted.value = query.value = ''
  if (target !== 'chats' || view.value !== 'chats') selected.value = undefined
  view.value = target
  revision.value++
  window.scrollTo(0, 0)
}
function search() {
  window.clearTimeout(debounce)
  submitted.value = query.value.trim()
  go('market')
}
function home() {
  submitted.value = query.value = ''
  go('market')
}
function openAccount() {
  inviteCode.value = ''
  message.value = ''
  Object.assign(credentials, {
    username: '',
    password: '',
    nickname: user.value?.nickname || '',
    campus: user.value?.campus || '',
  })
  modal.value = user.value ? 'profile' : 'login'
}
function openRegistration() {
  openAccount()
  modal.value = 'register'
}
async function authenticate(name?: string) {
  if (busy.value) return
  busy.value = true
  let registered = false
  try {
    const { nickname, campus, username, password } = credentials
    if (modal.value === 'profile' && !name) {
      user.value = await api<Account>('/me', 'PUT', { nickname, campus })
      modal.value = ''
      toast('个人信息已更新')
      return
    }
    if (modal.value === 'register' && !name) {
      const input = config.value?.inviteRequired ? { ...credentials, inviteCode: inviteCode.value } : credentials
      await api('/auth/register', 'POST', input)
      // 注册和登录是两次独立提交。只对已确认的注册切换到登录，避免重复创建账号。
      registered = true
      inviteCode.value = ''
      if (modal.value === 'register') modal.value = 'login'
    }
    const session = await api<{ token: string; user: Account }>(
      '/auth/login',
      'POST',
      name ? { username: name, password: 'Campus@123' } : { username, password },
    )
    sessionStorage.setItem('ct-token', session.token)
    user.value = session.user
    credentials.password = ''
    home()
    toast('欢迎，' + user.value.nickname)
    refreshCount()
  } catch {
    // 其他接口错误已由 api 展示。自动登录异常时补充明确的下一步。
    if (registered) {
      credentials.password = ''
      toast('注册成功，自动登录未完成。请重新输入密码登录')
    }
  } finally {
    busy.value = false
  }
}
async function logout() {
  try {
    await api('/me/logout', 'POST')
  } finally {
    clearSession()
    home()
  }
}
async function refreshCount() {
  const id = user.value?.id
  if (!id) return
  const version = ++counterVersion
  const [count, chats] = await Promise.allSettled([
    api<number>('/notices/unread'),
    api<number>('/chats/unread'),
  ])
  if (id === user.value?.id && version === counterVersion) {
    if (count.status === 'fulfilled') unread.value = count.value
    if (chats.status === 'fulfilled') chatCount.value = chats.value
  }
}
watch(user, (value) => {
  if (!value) {
    unread.value = chatCount.value = 0
    selected.value = undefined
    view.value = 'market'
    modal.value = ''
    revision.value++
  }
})
onMounted(async () => {
  void api<PublicConfig>('/config').then(value => { config.value = value }).catch(() => {})
  const token = sessionStorage.getItem('ct-token')
  if (token) {
    const account = await api<Account>('/me').catch(() => undefined)
    // 旧会话恢复期间用户可能已经重新登录。
    if (account && token === sessionStorage.getItem('ct-token')) user.value = account
  }
  timer = window.setInterval(() => {
    if (!document.hidden && user.value) refreshCount()
  }, 15000)
  refreshCount()
})
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <header>
    <div class="wrap topbar">
      <button class="brand" @click="home">
        <img src="./mark.svg" alt="" />Campus<span>Trade</span>
      </button>
      <form role="search" class="search" @submit.prevent="search">
        <Search /><input
          v-model="query"
          list="suggestions"
          placeholder="试试 300 元以内的耳机"
          maxlength="64"
          aria-label="搜索商品"
        />
        <datalist id="suggestions">
          <option v-for="s in suggestions" :key="s" :value="s" />
        </datalist>
        <button v-if="query" class="icon" type="button" @click="home" aria-label="清除搜索">
          <X />
        </button>
        <button class="search-button">搜索</button>
      </form>
      <nav>
        <button :class="{ current: view === 'market' }" @click="home"><Store />市集</button>
        <button :class="{ current: view === 'favorites' }" @click="go('favorites')">
          <Heart />收藏
        </button>
        <button :class="{ current: view === 'orders' }" @click="go('orders')">
          <ClipboardList />订单
        </button>
        <button
          :class="{ current: view === 'notices' || view === 'chats' }"
          @click="go(chatCount ? 'chats' : 'notices')"
        >
          <Bell />消息<b v-if="unread + chatCount">{{ unread + chatCount }}</b>
        </button>
        <button v-if="user?.roleName === 'ADMIN'" @click="go('admin')"><ShieldCheck />管理</button>
        <button class="account" @click="openAccount">
          <i v-if="user"
            ><img
              v-if="avatar"
              :src="avatar"
              alt="我的头像"
              style="width: 100%; height: 100%; border-radius: 50%; object-fit: cover"
            /><template v-else>{{ user.nickname[0] }}</template></i
          ><UserRound v-else /> <span>{{ user?.nickname || '登录' }}</span>
        </button>
      </nav>
    </div>
  </header>
  <main class="wrap">
    <section v-if="view === 'market' && !submitted" class="hero">
      <div>
        <h1>校园闲置<span>市集</span></h1>
        <p>让闲置找到新主人，好物就在同学身边。</p>
        <div class="row">
          <button class="primary" @click="go('publish')"><Plus />发布闲置</button>
          <button
            v-if="!user && config?.pilot && !config.inviteRequired"
            class="soft"
            @click="openRegistration"
          >立即注册</button>
          <button v-else class="soft" @click="go('mine')">我的发布</button>
        </div>
      </div>
    </section>
    <div v-if="view !== 'market' || submitted" class="page-head row between">
      <h1>{{ headings[view] || '搜索结果 · ' + submitted }}</h1>
      <button v-if="view === 'mine'" class="primary" @click="go('publish')">
        <Plus />发布闲置
      </button>
      <button v-else class="soft" @click="go(view)"><RefreshCw />刷新</button>
    </div>
    <div class="row tabs section" v-if="view === 'notices' || view === 'chats'">
      <button :class="{ active: view === 'notices' }" @click="go('notices')">
        <Bell />交易通知 {{ unread || '' }}
      </button>
      <button :class="{ active: view === 'chats' }" @click="go('chats')">
        <MessagesSquare />私信 {{ chatCount || '' }}
      </button>
    </div>
    <Market
      v-if="view === 'market' || view === 'mine' || view === 'favorites'"
      :key="revision"
      :mode="view"
      :initial-item="initialItem"
      :expire-minutes="config?.expireMinutes"
      :q="submitted"
      @go="go"
      @chat="chat"
      @login="openAccount"
      @changed="refreshCount"
    />
    <ChatPanel
      v-else-if="view === 'chats'"
      :key="revision"
      v-model:selected="selected"
      :signal="signal"
      :online="online"
      @changed="refreshCount"
    />
    <Enrollment v-else-if="view === 'enrollment'" :key="revision" />
    <HelpDesk v-else-if="view === 'help'" :key="revision" />
    <WalletPanel v-else-if="showWallet && view === 'wallet'" :key="revision" />
    <Reports v-else-if="view === 'reports'" :key="revision" :admin="false" />
    <Reputation v-else-if="view === 'reputation' && user" :key="revision" :id="user.id" />
    <Board
      v-else
      :key="view"
      :refresh="revision"
      :view="view"
      @item="visitItem"
      @changed="refreshCount"
      @chat="chat"
      @wallet="go('wallet')"
    />
  </main>
  <footer class="wrap row between">
    <span>CampusTrade · 校园二手交易平台</span>
    <button class="link" @click="go('help')">校园助手</button>
    <a v-if="config && !config.pilot" href="/docs" target="_blank" rel="noopener">接口文档 ↗</a>
  </footer>

  <Editor
    v-if="modal === 'publish'"
    @close="modal = ''"
    @saved="
      () => {
        go('mine')
        toast('发布成功')
      }
    "
  />
  <Modal
    v-else-if="modal"
    :title="
      modal === 'profile' ? '个人信息' : modal === 'login' ? '登录 CampusTrade' : '注册新账号'
    "
    @close="modal = ''"
  >
    <form class="stack" @submit.prevent="authenticate()">
      <template v-if="modal !== 'profile'">
        <label
          >账号<input
            v-model.trim="credentials.username"
            required
            pattern="[A-Za-z0-9_]{3,24}"
            placeholder="3–24 位英文字母、数字或下划线"
            autocomplete="username"
        /></label>
        <label
          >密码<input
            v-model="credentials.password"
            type="password"
            required
            minlength="8"
            maxlength="64"
            placeholder="至少 8 位"
            :autocomplete="modal === 'login' ? 'current-password' : 'new-password'"
        /></label>
      </template>
      <label v-if="modal === 'profile'"
        >更新头像（选图后自动保存）<input
          type="file"
          accept="image/jpeg,image/png"
          @change="uploadAvatar"
      /></label>
      <template v-if="modal !== 'login'">
        <label v-if="modal === 'register' && config?.inviteRequired">
          注册邀请码
          <input v-model.trim="inviteCode" type="password" autocomplete="off"
            placeholder="请向邀请你试用的同学索取" required maxlength="64" />
        </label>
        <label>昵称<input v-model.trim="credentials.nickname" maxlength="32" required /></label>
        <label
          >学校或校区<input
            list="campuses"
            placeholder="输入名称搜索或自行填写"
            v-model.trim="credentials.campus"
            maxlength="48"
            required
        /></label>
        <datalist id="campuses"><option v-for="c in campuses" :key="c" :value="c" /></datalist>
      </template>
      <button class="primary" :disabled="busy">
        {{ modal === 'profile' ? '保存修改' : modal === 'login' ? '登录' : '注册并登录' }}
      </button>
    </form>
    <button
      v-if="modal !== 'profile'"
      class="link wide"
      :disabled="busy"
      @click="
        () => {
          modal = modal === 'login' ? 'register' : 'login'
          message = ''
        }
      "
    >
      {{ modal === 'login' ? '没有账号？立即注册' : '已有账号？返回登录' }}
    </button>
    <div v-else class="profile-links">
      <button v-if="showWallet" class="soft" @click="go('wallet')">我的钱包</button>
      <button v-if="user?.roleName === 'USER'" class="soft" @click="go('enrollment')">
        校园认证
      </button>
      <button class="soft" @click="go('help')">智能客服</button>
      <button class="soft" @click="go('reputation')">我的信用</button>
      <button class="soft" @click="go('reports')">我的举报</button>
      <button class="link" @click="go('mine')">我的发布</button>
      <button class="link red" @click="logout">退出登录</button>
    </div>
    <section v-if="config?.demo && modal !== 'register'" class="demo">
      <h4>本地演示 · 快速切换身份</h4>
      <div class="row">
        <button
          v-for="(label, name) in { buyer: '买家', seller: '卖家', admin: '管理员' }"
          :key="name"
          :disabled="busy"
          class="soft"
          @click="authenticate(name)"
        >
          {{ label }}
        </button>
      </div>
    </section>
  </Modal>
  <div v-if="message" class="toast" role="status">{{ message }}</div>
</template>
