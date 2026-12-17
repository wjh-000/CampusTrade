<script setup lang="ts">
import { ref } from 'vue'
import { api, date, states, toast, user, type Page } from './api'
import Pager from './Pager.vue'
import Modal from './Modal.vue'
import Cover from './Cover.vue'

const { admin } = defineProps<{ admin: boolean }>()
type Report = {
  id: number
  itemId: number
  reporterId: number
  title: string
  cover: string
  description: string
  state: string
  reason: string
  verdict?: string
  createdAt: number
  updatedAt: number
}
const result = ref<Page<Report>>()
const pending = ref<Report>()
const busy = ref(false)
const resolved = ref(false)
const reason = ref('')
const action = ref('DISMISS')
let version = 0
async function load(n = 1) {
  const current = ++version
  const path = admin ? '/admin/reports?resolved=' + resolved.value + '&' : '/reports?'
  const data = await api<Page<Report>>(path + 'page=' + n)
  if (version === current) result.value = data
}
function review(r: Report) {
  pending.value = r
  action.value = 'DISMISS'
  reason.value = ''
}
async function decide() {
  if (!pending.value || busy.value) return
  busy.value = true
  try {
    await api('/admin/reports/' + pending.value.id, 'PATCH', {
      action: action.value,
      reason: reason.value,
    })
    pending.value = undefined
    await load()
    toast('已保存审核结果并通知举报人')
  } finally {
    busy.value = false
  }
}
load()
</script>
<template>
  <section class="stack">
    <div v-if="admin" class="row between">
      <strong>{{ resolved ? '已处理' : '待审核' }} · {{ result?.total || 0 }} 件</strong>
      <button
        class="link"
        @click="
          () => {
            resolved = !resolved
            load()
          }
        "
      >
        {{ resolved ? '查看待审核' : '查看处理记录' }}
      </button>
    </div>
    <div class="empty" v-if="!result?.total">{{ result ? '暂无举报记录' : '加载中…' }}</div>
    <div class="record" v-for="r in result?.rows" :key="r.id">
      <Cover class="thumb" :cover="r.cover" />
      <div class="grow">
        <small>举报 #{{ r.id }} · {{ date(r.createdAt) }} · 商品 #{{ r.itemId }}</small>
        <h3>{{ r.title }}</h3>
        <p>{{ r.reason }}</p>
        <details>
          <summary>举报时的商品描述</summary>
          <p>{{ r.description }}</p>
        </details>
        <p v-if="r.verdict" class="current">处理意见 · {{ r.verdict }}</p>
      </div>
      <span class="status">{{ states[r.state] }}</span>
      <button
        class="soft"
        v-if="admin && r.state === 'OPEN'"
        :disabled="user?.id === r.reporterId"
        @click="review(r)"
      >
        审核举报
      </button>
    </div>
    <Pager
      v-if="result"
      :total="result.total"
      :page="result.page"
      :size="result.size"
      @change="load"
    />
  </section>
  <Modal v-if="pending" title="审核举报" @close="pending = undefined">
    <form class="stack" @submit.prevent="decide">
      <strong>商品 #{{ pending.itemId }} · {{ pending.title }}</strong>
      <p>{{ pending.description }}</p>
      <p>举报内容 · {{ pending.reason }}</p>
      <label
        >处理方式<select v-model="action">
          <option value="DISMISS">驳回举报</option>
          <option value="BLOCK">封禁商品</option>
          <option value="SUSPEND">封禁商品并停用卖家账号</option>
        </select></label
      >
      <small v-if="action === 'SUSPEND'" class="red"
        >该卖家将无法登录，已有登录也会失效。请核对违规事实。</small
      >
      <label
        >处理意见<textarea
          required
          rows="3"
          maxlength="500"
          v-model.trim="reason"
          placeholder="意见将反馈给举报人"
        ></textarea>
      </label>
      <button class="primary" :disabled="busy">确认审核</button>
    </form>
  </Modal>
</template>
