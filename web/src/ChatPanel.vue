<script setup lang="ts">
import { newRequestId } from './requestId'
import { nextTick, ref, watch } from 'vue'
import { ArrowLeft, MessagesSquare, Send } from 'lucide-vue-next'
import { api, date, user, type Page } from './api'
import Cover from './Cover.vue'
import Pager from './Pager.vue'

import Timeline from './Timeline.vue'
const order = ref<number>()
interface Room {
  contextOrder: number
  id: number
  title: string
  cover: string
  peer: string
  preview: string | null
  sentAt: number | null
  unread: number
}
interface Line {
  id: number
  senderId: number
  body: string
  createdAt: number
  seen: boolean
}
interface History {
  room: Room
  messages: Line[]
  hasMore: boolean
}
const props = defineProps<{ signal: number; online: boolean }>()
const selected = defineModel<number>('selected')
const emit = defineEmits<{ changed: [] }>()
const rooms = ref<Page<Room>>()
const room = ref<Room>()
const history = ref<Line[]>([])
const more = ref(false)
const draft = ref('')
const sending = ref(false)
const loadingOlder = ref(false)
const log = ref<HTMLElement>()
let page = 1
let listVersion = 0
let latest = 0
let requestId = ''

async function list(n = page) {
  page = n
  const current = ++listVersion
  const result = await api<Page<Room>>('/chats?page=' + n)
  if (current === listVersion) rooms.value = result
}

async function refresh() {
  const id = selected.value
  const version = ++latest
  if (!id) return
  const result = await api<History>('/chats/' + id)
  if (version !== latest || selected.value !== id) return
  room.value = result.room
  const first = result.messages[0]
  // 断线太久时，新旧窗口可能完全不相交，此时重新提供“更早消息”入口。
  const overlap = first && history.value.some((line) => line.id === first.id)
  const keep = overlap ? history.value.filter((line) => line.id < first.id) : []
  const last = result.messages.at(-1)
  const changed = history.value.at(-1)?.id !== last?.id
  history.value = [...keep, ...result.messages]
  if (!keep.length) more.value = result.hasMore
  await nextTick()
  if (changed && log.value) log.value.scrollTop = log.value.scrollHeight
  if (!document.hidden && last && result.room.unread && selected.value === id) {
    await api('/chats/' + id + '/read?through=' + last.id, 'PATCH')
    emit('changed')
    await list()
  }
}
async function earlier() {
  const id = selected.value
  const before = history.value[0]?.id
  if (!id || !before || loadingOlder.value) return
  loadingOlder.value = true
  try {
    const result = await api<History>('/chats/' + id + '?before=' + before)
    if (selected.value !== id || before !== history.value[0]?.id) return
    const height = log.value?.scrollHeight || 0
    history.value = [...result.messages, ...history.value]
    more.value = result.hasMore
    await nextTick()
    if (log.value) log.value.scrollTop += log.value.scrollHeight - height
  } finally {
    loadingOlder.value = false
  }
}
async function send() {
  const id = selected.value
  const body = draft.value.trim()
  if (!id || !body || sending.value) return
  sending.value = true
  requestId ||= newRequestId()
  try {
    await api('/chats/' + id, 'POST', { body, requestId })
    if (selected.value === id) {
      draft.value = ''
      requestId = ''
    }
    await Promise.all([list(1), refresh()])
  } finally {
    sending.value = false
  }
}
watch(
  selected,
  () => {
    history.value = []
    room.value = undefined
    draft.value = requestId = ''
    more.value = false
    refresh()
  },
  { immediate: true },
)
watch(
  () => props.signal,
  () => {
    list()
    refresh()
  },
)
list()
</script>

<template>
  <Timeline v-if="order" :id="order" @close="order = undefined" />
  <div class="conversations" :class="{ chosen: selected }">
    <aside>
      <div v-if="!rooms?.total" class="empty">
        <MessagesSquare />{{ rooms ? '从商品详情发起私聊' : '加载中…' }}
      </div>
      <button
        v-for="r in rooms?.rows"
        :key="r.id"
        class="thread"
        :class="{ current: r.id === selected }"
        @click="selected = r.id"
      >
        <Cover :cover="r.cover" />
        <span class="grow"
          ><strong>{{ r.peer }} · {{ r.title }}</strong
          ><small>{{ r.preview }}</small></span
        >
        <b v-if="r.unread">{{ r.unread }}</b>
      </button>
      <Pager
        v-if="rooms"
        :total="rooms.total"
        :size="rooms.size"
        :page="rooms.page"
        @change="list"
      />
    </aside>
    <section v-if="selected" class="talk">
      <div class="row">
        <button class="icon" aria-label="返回会话列表" @click="selected = undefined">
          <ArrowLeft />
        </button>
        <div class="grow">
          <h3>{{ room?.peer }}</h3>
          <small>{{ room?.title }}</small>
          <button class="link" v-if="room?.contextOrder" @click="order = room.contextOrder">
            整包明细 #{{ room.contextOrder }}
          </button>
        </div>
        <small>{{ online ? '已连接' : '重连中' }}</small>
      </div>
      <div class="messages" role="log" ref="log">
        <button class="link wide" v-if="more" :disabled="loadingOlder" @click="earlier">
          查看更早消息
        </button>
        <div class="empty" v-if="!history.length">
          {{ room ? '还没有消息，聊聊商品成色或面交安排吧' : '正在打开会话…' }}
        </div>
        <div
          v-for="m in history"
          :key="m.id"
          class="line"
          :class="{ own: m.senderId === user?.id }"
        >
          <p>{{ m.body }}</p>
          <time
            >{{ date(m.createdAt) }}
            {{ m.senderId === user?.id ? (m.seen ? '已读' : '未读') : '' }}</time
          >
        </div>
      </div>
      <form class="row" @submit.prevent="send">
        <input
          class="grow"
          v-model="draft"
          :disabled="sending || !room"
          @input="requestId = ''"
          maxlength="500"
          placeholder="输入私信，回车发送"
          aria-label="私信内容"
        />
        <button class="primary" :disabled="sending || !draft.trim()"><Send />发送</button>
      </form>
    </section>
    <div v-else class="empty"><MessagesSquare />选择会话查看聊天记录</div>
  </div>
</template>

<style scoped>
.conversations {
  display: grid;
  grid-template-columns: minmax(260px, 32%) minmax(0, 1fr);
  border: 1px solid var(--border);
  border-radius: 16px;
  background: white;
  overflow: hidden;
}
aside {
  border-right: 1px solid var(--border);
  min-width: 0;
  max-height: 70dvh;
  overflow: auto;
}
.thread {
  width: 100%;
  text-align: left;
  padding: 16px;
  gap: 12px;
  border-bottom: 1px solid var(--border);
}
.thread:hover,
.thread.current {
  background: var(--light);
}
.thread .cover {
  width: 54px;
  aspect-ratio: 1.4;
  border-radius: 7px;
}
.thread strong,
.thread small {
  display: block;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.thread b {
  background: #d34424;
  color: white;
  padding: 2px 7px;
  font-size: 12px;
  border-radius: 12px;
}
.talk {
  display: grid;
  grid-template-rows: auto 1fr auto;
  min-height: 350px;
  height: clamp(360px, 64dvh, 690px);
}
.talk > .row {
  padding: 14px 18px;
}
.messages {
  overflow-y: auto;
  background: #f6f8fc;
  padding: 10px 20px;
  overflow-anchor: none;
}
.line {
  margin: 10px 0;
  display: grid;
  justify-items: start;
  gap: 4px;
}
.line p {
  background: white;
  padding: 10px 14px;
  border-radius: 14px 14px 14px 2px;
  max-width: 80%;
  white-space: pre-wrap;
}
.own {
  justify-items: end;
}
.own p {
  background: var(--blue);
  color: white;
  border-radius: 14px 14px 2px 14px;
}
@media (max-width: 710px) {
  .conversations {
    display: block;
  }
  .chosen aside,
  .conversations > .empty {
    display: none;
  }
  .talk > .row {
    padding: 10px;
  }
}
</style>
