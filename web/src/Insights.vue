<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { api, categories, money } from './api'
import { ChartNoAxesCombined, Users, PackageCheck } from 'lucide-vue-next'

type Metric = 'amount' | 'registrations' | 'orders'
interface Dashboard {
  days: ({ date: string } & Record<Metric, number>)[]
  categories: { category: string; listings: number }[]
}
const data = ref<Dashboard>()
const metrics = {
  amount: ['成交金额', ChartNoAxesCombined],
  orders: ['成交订单', PackageCheck],
  registrations: ['新增用户', Users],
} as const
const selected = ref<Metric>('amount')
const maximum = computed(() =>
  Math.max(1, ...(data.value?.days ?? []).map((d) => d[selected.value])),
)
const listings = computed(() => data.value?.categories.reduce((sum, d) => sum + d.listings, 0) ?? 0)
function format(key: Metric, n: number) {
  return key === 'amount' ? '¥' + money(n) : money(n)
}
function sum(key: Metric) {
  return data.value?.days.reduce((sum, d) => sum + d[key], 0) ?? 0
}
const failed = ref(false)
async function load() {
  failed.value = false
  try {
    data.value = await api<Dashboard>('/admin/insights')
  } catch {
    failed.value = true
  }
}
onMounted(load)
</script>
<template>
  <section class="stack" v-if="data">
    <div class="row between">
      <h2>最近 7 天</h2>
      <span class="muted">{{ data.days[0].date }} 至 {{ data.days[6].date }} · 北京时间</span>
    </div>
    <div class="metrics">
      <button
        v-for="([label, icon], key) in metrics"
        :key="key"
        :aria-pressed="selected === key"
        @click="selected = key"
      >
        <span class="row"><component :is="icon" />{{ label }}</span>
        <strong>{{ format(key, sum(key)) }}</strong>
      </button>
    </div>
    <div class="charts">
      <section class="stack chart">
        <h3>{{ metrics[selected][0] }}趋势</h3>
        <div v-for="d in data.days" :key="d.date" class="bar">
          <span>{{ d.date.slice(5).replace('-', '/') }}</span>
          <div><i :style="{ width: (100 * d[selected]) / maximum + '%' }" /></div>
          <b>{{ format(selected, d[selected]) }}</b>
        </div>
      </section>
      <section class="stack chart">
        <h3>在售商品分类 · {{ listings }} 款</h3>
        <div v-for="c in data.categories" :key="c.category" class="bar kind">
          <span>{{ categories[c.category] }}</span>
          <div><i :style="{ width: (100 * c.listings) / listings + '%' }" /></div>
          <b>{{ c.listings }}</b>
        </div>
        <p v-if="!listings" class="muted">目前没有可购买的商品。</p>
      </section>
    </div>
    <small
      >按确认收货当天的折后订单金额统计，包含线下面交，不扣除后续退款。新增用户只计普通账号。分类统计当前有库存的在售商品款数。</small
    >
  </section>
  <div v-else class="empty">
    <button v-if="failed" class="link" @click="load">重新读取看板</button
    ><template v-else>正在汇总数据…</template>
  </div>
</template>
<style scoped>
.metrics,
.charts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.metrics button,
.chart {
  border-radius: 16px;
  background: white;
  padding: 22px;
  border: 1px solid var(--border);
}
.metrics button {
  flex-direction: column;
  align-items: flex-start;
}
.metrics button[aria-pressed='true'] {
  background: var(--blue);
  color: white;
}
.metrics strong {
  font-size: clamp(17px, 2.4vw, 28px);
  overflow-wrap: anywhere;
  max-width: 100%;
}
.charts {
  grid-template-columns: 1.35fr 1fr;
}
.chart {
  align-content: start;
}
.bar {
  display: grid;
  grid-template-columns: 56px 1fr minmax(58px, auto);
  gap: 8px;
  align-items: center;
  font-variant-numeric: tabular-nums;
  font-size: 14px;
}
.bar b {
  text-align: right;
}
.bar div,
.bar i {
  height: 10px;
  border-radius: 8px;
  background: var(--light);
  display: block;
}
.bar i {
  background: var(--blue);
}
.kind i {
  background: #148570;
}
.kind {
  grid-template-columns: 66px 1fr 40px;
}
@media (max-width: 760px) {
  .charts {
    grid-template-columns: 100%;
  }
  .metrics {
    gap: 5px;
  }
  .metrics button {
    padding: 12px 7px;
  }
  .metrics span {
    font-size: 13px;
  }
  .metrics svg {
    display: none;
  }
  .chart {
    padding: 16px;
  }
}
</style>
