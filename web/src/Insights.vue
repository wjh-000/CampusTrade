<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { api, categories, money } from './api'
import { ChartNoAxesCombined, Users, PackageCheck } from 'lucide-vue-next'

type Metric = 'refunds' | 'amount' | 'registrations' | 'orders'
interface Dashboard {
  days: ({ date: string; refundCount: number } & Record<Metric, number>)[]
  categories: { category: string; listings: number }[]
}
const data = ref<Dashboard>()
const metrics = {
  amount: ['成交金额', ChartNoAxesCombined],
  orders: ['成交订单', PackageCheck],
  refunds: ['模拟退款', ChartNoAxesCombined],
  registrations: ['新增用户', Users],
} as const
const selected = ref<Metric>('amount')
const maximum = computed(() =>
  Math.max(1, ...(data.value?.days ?? []).map((d) => d[selected.value])),
)
const listings = computed(() => data.value?.categories.reduce((sum, d) => sum + d.listings, 0) ?? 0)
function format(key: Metric, n: number) {
  return key === 'amount' || key === 'refunds' ? '¥' + money(n) : money(n)
}
function sum(key: Metric) {
  return data.value?.days.reduce((sum, d) => sum + d[key], 0) ?? 0
}
const from = ref('')
const to = ref('')
const failed = ref(false)
const busy = ref(false)
function exportCsv() {
  if (!data.value) return
  const lines = data.value.days.map((d) =>
    [d.date, d.registrations, d.orders, d.amount, d.refundCount, d.refunds].join(','),
  )
  const blob = new Blob(
    ['\ufeff日期,新增用户,成交订单,成交额,退款笔数,模拟退款额\r\n' + lines.join('\r\n')],
    { type: 'text/csv;charset=utf-8' },
  )
  const anchor = document.createElement('a')
  anchor.href = URL.createObjectURL(blob)
  anchor.download = 'campus-' + data.value.days[0].date + '.csv'
  anchor.click()
  setTimeout(() => URL.revokeObjectURL(anchor.href), 1000)
}
async function load() {
  if (busy.value) return
  busy.value = true
  failed.value = false
  try {
    data.value = await api<Dashboard>(
      '/admin/insights' + (from.value && to.value ? '?from=' + from.value + '&to=' + to.value : ''),
    )
  } catch {
    failed.value = true
  } finally {
    busy.value = false
  }
}
onMounted(load)
</script>
<template>
  <section class="stack" v-if="data">
    <form class="row period" @submit.prevent="load">
      <label>起始日期<input type="date" v-model="from" required /></label>
      <label>结束日期<input type="date" v-model="to" required /></label>
      <button class="primary" :disabled="busy">查询统计</button>
      <button class="soft" type="button" @click="exportCsv">导出 CSV</button>
    </form>
    <div class="row between" style="flex-wrap: wrap">
      <h2>{{ data.days.length }} 天汇总</h2>
      <span class="muted"
        >{{ data.days[0].date }} 至 {{ data.days[data.days.length - 1].date }} · 北京时间</span
      >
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
      >退款共
      {{ data.days.reduce((n, d) => n + d.refundCount, 0) }}
      笔，按钱包退款日统计。按确认收货当天的折后订单金额统计，包含线下面交，不扣除后续退款。新增用户只计普通账号。分类统计当前有库存的在售商品款数。</small
    >
  </section>
  <div v-else class="empty">
    <button v-if="failed" class="link" @click="load">重新读取看板</button
    ><template v-else>正在汇总数据…</template>
  </div>
</template>
<style scoped>
.period {
  flex-wrap: wrap;
  align-items: end;
}
.period label {
  min-width: 0;
}
.metrics {
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 165px), 1fr)) !important;
}
.chart {
  max-height: 520px;
  overflow: auto;
  min-width: 0;
}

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
