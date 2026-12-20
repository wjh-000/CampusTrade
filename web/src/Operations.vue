<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { api, date, type Page, type Item } from './api'
import ListState from './ListState.vue'
import Pager from './Pager.vue'
import Modal from './Modal.vue'
import Cover from './Cover.vue'
const { tab } = defineProps<{ tab: number }>()
const report = ref<{
  checkedAt: number
  issues: Record<string, number>
  tasks: number
  retried: number
}>()
const audit = ref<Page<{ actor: number; operation: string; createdAt: number }>>()
const hints = ref<{ id: number; title: string; reason: string }[]>([])
const item = ref<Item>()
const loading = ref(false)
const failed = ref(false)
async function load(n = 1) {
  loading.value = true
  failed.value = false
  try {
    if (tab === 8) report.value = await api('/admin/checks?refresh=true')
    if (tab === 9) audit.value = await api('/admin/audit?page=' + n)
    if (tab === 10) hints.value = await api('/admin/hints')
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}
async function inspect(id: number) {
  item.value = await api<Item>('/items/' + id)
}
async function block() {
  if (!item.value) return
  await api('/admin/items/' + item.value.id + '?active=false', 'PATCH')
  item.value = undefined
  await load()
}
onMounted(() => load())
</script>
<template>
  <section class="list">
    <ListState v-if="loading || failed" :loading="loading" :failed="failed" @retry="load()" />
    <template v-else-if="report">
      <div class="row between">
        <small>核对时间 {{ date(report.checkedAt) }}</small
        ><button class="link" @click="load()">重新核对</button>
      </div>
      <div v-for="(count, name) in report.issues" :key="name" class="record">
        <strong class="grow">{{ name }}</strong
        ><span class="status" :class="{ red: count }">{{
          count ? count + ' 处异常' : '核对正常'
        }}</span>
      </div>
      <small
        >待处理任务 {{ report.tasks }}（含未到期订单），其中重试
        {{ report.retried }}。核对只读，不自动调账。</small
      >
    </template>
    <template v-else-if="audit?.total">
      <div class="record" v-for="(row, i) in audit.rows" :key="i">
        <small>管理员 #{{ row.actor }}</small
        ><b class="grow">{{ row.operation }}</b
        ><small>{{ date(row.createdAt) }}</small>
      </div>
      <Pager :total="audit.total" :size="audit.size" :page="audit.page" @change="load" />
    </template>
    <template v-else-if="hints.length">
      <p class="muted">命中规则只作风险提示，人工核实后再处理。最多展示最近 100 件。</p>
      <div class="record" v-for="h in hints" :key="h.id">
        <b class="grow">{{ h.title }}</b
        ><small>{{ h.reason }}</small
        ><button class="soft" @click="inspect(h.id)">人工复核</button>
      </div>
    </template>
    <ListState v-else :loading="false" @retry="load()" />
    <Modal v-if="item" title="商品复核" @close="item = undefined"
      ><div class="stack">
        <Cover :cover="item.cover" class="thumb" /><b>{{ item.title }}</b>
        <p>{{ item.description }}</p>
        <button class="soft red" @click="block">确认违规并封禁</button>
      </div></Modal
    >
  </section>
</template>
