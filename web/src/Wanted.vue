<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { api, user, toast, categories, money, date, type Page } from './api'
import Pager from './Pager.vue'
import Modal from './Modal.vue'
interface Want {
  id: number
  buyerId: number
  nickname: string
  keyword: string
  category: string
  budget: number
  active: boolean
  createdAt: number
}
const emit = defineEmits<{ matches: [number, string] }>()
const mine = ref(false)
const page = ref<Page<Want>>()
const show = ref(false)
const category = ref('DIGITAL')
const keyword = ref('')
const budget = ref<number>()
const busy = ref(false)
const closing = ref<Want>()
let version = 0
async function load(n = 1) {
  const id = ++version
  const res = await api<Page<Want>>('/community/wants?mine=' + mine.value + '&page=' + n)
  if (id === version) page.value = res
}
function filter(own: boolean) {
  mine.value = own
  load()
}
async function publish() {
  if (busy.value) return
  busy.value = true
  try {
    await api('/community/wants', 'POST', {
      keyword: keyword.value,
      category: category.value,
      budget: budget.value,
    })
    show.value = false
    keyword.value = ''
    budget.value = undefined
    filter(true)
    toast('已发布，匹配的新品会发来通知')
  } finally {
    busy.value = false
  }
}
async function close() {
  if (!closing.value || busy.value) return
  busy.value = true
  try {
    await api('/community/wants/' + closing.value.id, 'DELETE')
    closing.value = undefined
    await load()
  } finally {
    busy.value = false
  }
}
onMounted(() => load())
</script>
<template>
  <div class="stack">
    <div class="row between bar">
      <div class="row tabs">
        <button :class="{ active: !mine }" @click="filter(false)">全部求购</button
        ><button :class="{ active: mine }" @click="filter(true)">我的求购</button>
      </div>
      <button class="primary" @click="show = true">发布求购</button>
    </div>
    <small>匹配同一分类中标题含关键词、单价不高于预算的在售商品。发布后还可收到上新提醒。</small>
    <div v-if="page?.total === 0" class="empty">暂无求购，写下你想找的东西吧。</div>
    <article class="record" v-for="r in page?.rows" :key="r.id">
      <div class="grow">
        <small>{{ r.nickname }} · {{ date(r.createdAt) }} · {{ categories[r.category] }}</small>
        <h3>求购 {{ r.keyword }}</h3>
      </div>
      <strong class="price">预算 ¥{{ money(r.budget) }}</strong>
      <template v-if="r.active">
        <button
          class="link red"
          v-if="user?.id === r.buyerId || user?.roleName === 'ADMIN'"
          @click="closing = r"
        >
          {{ user?.id === r.buyerId ? '结束求购' : '下架需求' }}
        </button>
        <button class="soft" @click="emit('matches', r.id, r.keyword)">匹配商品</button> </template
      ><small v-else>已结束</small>
    </article>
    <Pager v-if="page" :page="page.page" :size="page.size" :total="page.total" @change="load" />
  </div>
  <Modal v-if="show" title="发布求购" @close="show = false">
    <form class="stack" @submit.prevent="publish">
      <label
        >商品关键词<input
          v-model.trim="keyword"
          required
          maxlength="40"
          placeholder="如 耳机，建议用简短的品名"
      /></label>
      <label
        >求购分类<select v-model="category">
          <option v-for="(v, k) in categories" :value="k">{{ v }}</option>
        </select></label
      >
      <label
        >最高预算（元）<input
          v-model.number="budget"
          type="number"
          step=".01"
          min=".01"
          max="9999999.99"
          required
      /></label>
      <small>求购会向登录用户展示，请勿填写电话、住址等隐私信息。</small>
      <button class="primary" :disabled="busy">确认发布求购</button>
    </form></Modal
  >
  <Modal v-if="closing" title="结束这条求购？" @close="closing = undefined">
    <div class="stack">
      <p>「{{ closing.keyword }}」将从广场移除，新的匹配商品不再提醒。</p>
      <button class="primary" :disabled="busy" @click="close">确认结束</button>
    </div>
  </Modal>
</template>
<style scoped>
.bar {
  flex-wrap: wrap;
}
.price {
  font-size: 17px;
}
</style>
