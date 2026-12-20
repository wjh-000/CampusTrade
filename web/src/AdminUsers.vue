<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, toast, type Page, type Account } from './api'
import Pager from './Pager.vue'
import ListState from './ListState.vue'
import Modal from './Modal.vue'

const page = ref<Page<Account>>()
const query = ref('')
const enabled = ref('')
const selected = ref<number[]>([])
const pending = ref<{ ids: number[]; enabled: boolean }>()
const busy = ref(false)
const failed = ref(false)
async function load(n = 1) {
  busy.value = true
  failed.value = false
  selected.value = []
  try {
    const params = new URLSearchParams({ q: query.value, page: String(n) })
    if (enabled.value !== '') params.set('enabled', enabled.value)
    page.value = await api<Page<Account>>('/admin/users?' + params)
  } catch {
    failed.value = true
  } finally {
    busy.value = false
  }
}
async function apply() {
  if (!pending.value || busy.value) return
  busy.value = true
  try {
    await api('/admin/users/batch', 'POST', pending.value)
    pending.value = undefined
    toast('账号状态已更新')
    await load(page.value?.page)
  } finally {
    busy.value = false
  }
}
onMounted(() => load())
</script>
<template>
  <section class="list">
    <form class="row tool" @submit.prevent="load()">
      <input
        class="grow"
        maxlength="48"
        aria-label="搜索用户"
        v-model.trim="query"
        placeholder="账号或昵称"
      />
      <select v-model="enabled" aria-label="账号状态">
        <option value="">全部状态</option>
        <option value="true">正常</option>
        <option value="false">已停用</option>
      </select>
      <button class="primary" :disabled="busy">筛选用户</button>
    </form>
    <div class="row tool" v-if="selected.length">
      <span>已选 {{ selected.length }} 人</span>
      <button class="soft" @click="pending = { ids: selected, enabled: true }">批量启用</button>
      <button class="soft red" @click="pending = { ids: selected, enabled: false }">
        批量停用
      </button>
    </div>
    <ListState
      v-if="busy || failed || !page?.total"
      :loading="busy"
      :failed="failed"
      @retry="load()"
    />
    <template v-else>
      <div class="record" v-for="a in page.rows" :key="a.id">
        <input
          v-if="a.roleName !== 'ADMIN'"
          type="checkbox"
          :aria-label="'选择 ' + a.username"
          v-model="selected"
          :value="a.id"
        />
        <div class="grow">
          <h3>#{{ a.id }} · {{ a.nickname }}（{{ a.username }}）</h3>
          <small
            >{{ a.campus }} · {{ a.roleName === 'ADMIN' ? '管理员' : '普通用户' }} ·
            {{ a.enabled ? '正常' : '已停用' }}</small
          >
        </div>
        <button
          v-if="a.roleName !== 'ADMIN'"
          class="soft"
          @click="pending = { ids: [a.id], enabled: !a.enabled }"
        >
          {{ a.enabled ? '停用' : '启用' }}
        </button>
      </div>
      <Pager :total="page.total" :size="page.size" :page="page.page" @change="load" />
    </template>
    <Modal title="确认操作" v-if="pending" @close="pending = undefined">
      <p>
        确定{{ pending.enabled ? '启用' : '停用' }}
        {{ pending.ids.length }} 个账号？这些用户需要重新登录。
      </p>
      <button class="primary" :disabled="busy" @click="apply">确认</button>
    </Modal>
  </section>
</template>
<style scoped>
.tool {
  flex-wrap: wrap;
}
.tool input {
  min-width: 100px;
  max-width: 100%;
}
.tool select {
  width: auto;
}
input[type='checkbox'] {
  width: 18px;
  height: 18px;
  accent-color: var(--blue);
}
</style>
