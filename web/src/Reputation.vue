<script setup lang="ts">
import { ref } from 'vue'
import { api, date, type Page } from './api'
import Pager from './Pager.vue'
const { id } = defineProps<{ id: number }>()
type Rating = { stars: number; body: string; asSeller: boolean; createdAt: number }
type Profile = { nickname: string; credit: number; average: number | null; reviews: Page<Rating> }
const profile = ref<Profile>()
let version = 0
async function load(n = 1) {
  const current = ++version
  const data = await api<Profile>('/reputation/' + id + '?page=' + n)
  if (current === version) profile.value = data
}
load()
</script>
<template>
  <section v-if="profile" class="stack">
    <div class="credit">
      <h2>{{ profile.nickname }} · 信用 {{ profile.credit }} 分</h2>
      <p>
        {{ profile.average ? profile.average.toFixed(1) + ' / 5 星' : '暂无评分' }} ·
        {{ profile.reviews.total }} 条交易评价
      </p>
    </div>
    <details>
      <summary>信用分怎样计算？</summary>
      <small
        >起始 80 分，收到 5、4、3、2、1 星分别加 2、加 1、不变、减 2、减 4。总分限制在 0 到
        100。综合买卖双方收到的评价。</small
      >
    </details>
    <div class="record" v-for="(rating, i) in profile.reviews.rows" :key="i">
      <div class="grow">
        <strong class="stars"
          >{{ '★'.repeat(rating.stars) }}{{ '☆'.repeat(5 - rating.stars) }}</strong
        >
        <p>{{ rating.body }}</p>
        <small
          >作为{{ rating.asSeller ? '卖家' : '买家' }}收到 · {{ date(rating.createdAt) }}</small
        >
      </div>
    </div>
    <Pager
      :page="profile.reviews.page"
      :size="profile.reviews.size"
      :total="profile.reviews.total"
      @change="load"
    />
  </section>
</template>
<style scoped>
.credit {
  border-radius: 14px;
  background: #eef3ff;
  padding: 20px;
  color: #2545bb;
}
.credit p {
  margin-top: 6px;
}
.stars {
  color: #ae6204;
  letter-spacing: 3px;
}
</style>
