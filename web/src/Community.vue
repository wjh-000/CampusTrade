<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, toast, money, categories, type Page, type Item, type Seller } from './api'
import Enrollment from './Enrollment.vue'
import Wanted from './Wanted.vue'
import Pager from './Pager.vue'
import Cover from './Cover.vue'
import Modal from './Modal.vue'
const { mode } = defineProps<{ mode: 'school' | 'following' | 'wants' }>()
const emit = defineEmits<{ inspect: [Item] }>()
const page = ref<Page<Item>>()
const match = ref<{ id: number; keyword: string }>()
const follows = ref<Page<Seller>>()
const ready = ref(mode === 'following')
const q = ref('')
const loading = ref(false)
const failed = ref(false)
let seq = 0
async function load(n = 1) {
  const id = ++seq
  loading.value = true
  failed.value = false
  ready.value = true
  const params = new URLSearchParams({
    feed: mode === 'school' ? 'SCHOOL' : mode === 'following' ? 'FOLLOWING' : 'MATCHES',
    page: String(n),
    q: q.value,
  })
  if (match.value) params.set('wantedId', String(match.value.id))
  try {
    const res = await api<Page<Item>>('/community/items?' + params)
    if (id === seq) page.value = res
  } catch {
    if (id === seq) {
      failed.value = true
      page.value = undefined
    }
  } finally {
    if (id === seq) loading.value = false
  }
}
function matches(id: number, keyword: string) {
  match.value = { id, keyword }
  load()
}
function back() {
  ++seq
  match.value = undefined
  page.value = undefined
  ready.value = false
}
async function manage(n = 1) {
  follows.value = await api<Page<Seller>>('/community/follows?page=' + n)
}
async function remove(s: Seller) {
  await api('/community/follows/' + s.id, 'DELETE')
  toast('已取消关注')
  await manage()
  await load()
}
onMounted(() => {
  if (mode === 'following') load()
})
</script>
<template>
  <div class="stack">
    <Enrollment v-if="mode === 'school'" @approved="load()" />
    <div v-if="mode === 'following'" class="row between">
      <h3>关注的卖家最近发布</h3>
      <button class="soft" @click="manage()">管理关注</button>
    </div>
    <Wanted v-if="mode === 'wants' && !match" @matches="matches" />
    <div v-if="match" class="row between">
      <h3 class="grow">匹配「{{ match.keyword }}」</h3>
      <button class="link" @click="back">返回求购广场</button>
    </div>
    <template v-if="ready">
      <form v-if="!match" class="row" @submit.prevent="load()">
        <input
          class="grow"
          v-model.trim="q"
          type="search"
          aria-label="频道关键词"
          placeholder="按商品名称筛选"
          maxlength="64"
        />
        <button class="soft">筛选商品</button>
      </form>
      <div v-if="failed" class="empty"><button class="link" @click="load()">重新加载</button></div>
      <div v-else-if="loading" class="empty">正在查找商品…</div>
      <div v-else-if="!page?.total" class="empty">
        {{
          mode === 'following'
            ? '还没有符合条件的商品，打开商品详情就能关注卖家。'
            : match
              ? '暂时没有符合预算的商品，新品匹配后会通知求购者。'
              : '目前没有匹配的同校商品。'
        }}
      </div>
      <div class="cards" v-else>
        <article v-for="i in page.rows" :key="i.id">
          <button class="product" @click="emit('inspect', i)">
            <div class="image">
              <Cover :cover="i.cover" /><span class="tag">{{ categories[i.category] }}</span>
            </div>
            <div class="copy">
              <h3>{{ i.title }}</h3>
              <div class="row between">
                <strong class="price">¥{{ money(i.price) }}</strong
                ><small>{{ i.location }}</small>
              </div>
            </div>
          </button>
        </article>
      </div>
      <Pager v-if="page" :page="page.page" :size="page.size" :total="page.total" @change="load" />
    </template>
  </div>
  <Modal v-if="follows" title="管理关注" @close="follows = undefined">
    <div class="stack">
      <p v-if="!follows.total">还没有关注卖家。</p>
      <div v-for="s in follows.rows" :key="s.id" class="row between">
        <div class="grow">
          {{ s.nickname }} · #{{ s.id }} <small v-if="s.verified">校园已认证</small>
        </div>
        <button class="link" @click="remove(s)">取消关注</button>
      </div>
      <Pager :page="follows.page" :size="follows.size" :total="follows.total" @change="manage" />
    </div>
  </Modal>
</template>
<style scoped>
input {
  min-width: 0;
  width: auto;
}
.soft {
  flex-shrink: 0;
}
</style>
