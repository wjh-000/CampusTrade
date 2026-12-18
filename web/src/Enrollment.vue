<script setup lang="ts">
import { schools } from './api'
import { ref, onMounted } from 'vue'
import { api, user, date, toast, type Page } from './api'
import Pager from './Pager.vue'
import Modal from './Modal.vue'
import { School } from 'lucide-vue-next'

interface Application {
  userId: number
  username: string
  nickname: string
  school: string
  state: string
  version: number
  updatedAt: number
}
const { admin = false } = defineProps<{ admin?: boolean }>()
const emit = defineEmits<{ approved: [] }>()
const mine = ref<Application | null>()
const school = ref('')
const state = ref('PENDING')
const page = ref<Page<Application>>()
const labels: Record<string, string> = {
  VERIFIED: '已认证',
  PENDING: '待核验',
  REVOKED: '已撤销',
  REJECTED: '未通过',
}
const pending = ref<{ row: Application; action: string }>()
const busy = ref(false)
let seq = 0
async function load(n = 1) {
  if (admin) {
    const version = ++seq
    const result = await api<Page<Application>>(
      '/admin/enrollments?state=' + state.value + '&page=' + n,
    )
    if (version === seq) page.value = result
  } else {
    mine.value = await api<Application | null>('/me/enrollment')
    if (mine.value?.state === 'VERIFIED') emit('approved')
  }
}
function filter(next: string) {
  state.value = next
  load()
}
async function submit() {
  if (busy.value) return
  busy.value = true
  try {
    mine.value = await api<Application>('/me/enrollment', 'POST', { school: school.value })
    toast('申请已提交，请等待管理员核验')
  } finally {
    busy.value = false
  }
}
async function review() {
  if (!pending.value || busy.value) return
  const { row, action } = pending.value
  busy.value = true
  try {
    await api('/admin/enrollments/' + row.userId, 'PATCH', {
      decision: action,
      version: row.version,
    })
    pending.value = undefined
    toast('认证状态已更新')
    await load()
  } finally {
    busy.value = false
  }
}
onMounted(() => load())
</script>
<template>
  <div class="stack" v-if="admin">
    <div class="row tabs">
      <button @click="filter('PENDING')" :class="{ active: state === 'PENDING' }">待核验</button
      ><button @click="filter('VERIFIED')" :class="{ active: state === 'VERIFIED' }">已认证</button>
    </div>
    <p class="muted">请当面核对在读凭证、学校全称与当前登录账号，不留存证件照片。</p>
    <div v-if="page?.total === 0" class="empty">暂无{{ labels[state] }}记录</div>
    <div v-for="r in page?.rows" :key="r.userId" class="record">
      <div class="grow">
        <h3>{{ r.school }}</h3>
        <small
          >{{ r.nickname }} · {{ r.username }} · 用户 #{{ r.userId }} ·
          {{ date(r.updatedAt) }}</small
        >
      </div>
      <template v-if="r.state === 'PENDING'">
        <button class="soft" @click="pending = { row: r, action: 'REJECT' }">驳回申请</button>
        <button class="primary" @click="pending = { row: r, action: 'APPROVE' }">核验通过</button>
      </template>
      <button v-else class="link red" @click="pending = { row: r, action: 'REVOKE' }">
        撤销认证
      </button>
    </div>
    <Pager v-if="page" :total="page.total" :size="page.size" :page="page.page" @change="load" />
    <Modal v-if="pending" title="确认校园认证操作" @close="pending = undefined">
      <div class="stack">
        <strong>{{ pending.row.username }} · {{ pending.row.school }}</strong>
        <p>
          {{
            pending.action === 'APPROVE'
              ? '确认已线下核对该学生的在读身份和学校全称？'
              : pending.action === 'REJECT'
                ? '驳回后，学生可以更正学校名称再申请。'
                : '撤销后将立即失去同校筛选权限。'
          }}
        </p>
        <button class="primary" :disabled="busy" @click="review">确认操作</button>
      </div>
    </Modal>
  </div>
  <div v-else-if="user?.roleName === 'ADMIN'" class="record">
    请到「管理 → 校园认证」核验学生身份。
  </div>
  <div v-else-if="mine !== undefined" class="record">
    <div class="grow stack">
      <div class="row between">
        <h3 class="row"><School />{{ mine?.school || '校园认证' }}</h3>
        <span class="status">{{ mine ? labels[mine.state] : '未申请' }}</span>
      </div>
      <p v-if="mine?.state === 'VERIFIED'" class="muted">
        同校频道只展示其他已认证校友的在售商品。修改个人资料里的校区不会改变认证。
      </p>
      <template v-else-if="mine?.state === 'PENDING'">
        <p class="muted">请向管理员当面展示登录账号和在读凭证。审核完成后会收到站内通知。</p>
        <button class="link" @click="load()">刷新认证状态</button>
      </template>
      <form v-else class="stack" @submit.prevent="submit">
        <p class="muted">
          填写学校全称，通过线下核验后即可筛选同校商品。只填写校名，请勿输入姓名、学号或证件号。
        </p>
        <label
          >学校全称<input
            required
            minlength="2"
            maxlength="48"
            list="schools"
            v-model.trim="school"
            placeholder="例如 星河大学"
        /></label>
        <datalist id="schools"><option v-for="s in schools" :key="s" :value="s" /></datalist>
        <button class="primary" :disabled="busy">提交校园认证</button>
      </form>
    </div>
  </div>
</template>
