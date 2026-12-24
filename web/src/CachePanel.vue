<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Activity, Database, RefreshCw, TrendingUp } from 'lucide-vue-next'
import { api } from './api'
import ListState from './ListState.vue'

interface Reads {
  hits: number
  negativeHits: number
  loads: number
  discarded: number
  errors: number
}
interface Snapshot {
  backend: string
  startedAt: number
  sampledAt: number
  detail: Reads
  hot: Reads
  evictionFailures: number
  pendingEvictions: number
  recoveredEvictions: number
}

const sample = ref<Snapshot>()
const busy = ref(false)
const failed = ref(false)
const number = new Intl.NumberFormat('zh-CN')
const timestamp = new Intl.DateTimeFormat('zh-CN', {
  month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
})
const series = [
  { id: 'detail', title: '商品详情', icon: Database },
  { id: 'hot', title: '热门榜单', icon: TrendingUp },
] as const

const charts = computed(() => {
  const data = sample.value
  if (!data) return []
  return series.map(group => {
    const r = data[group.id]
    const count = r.hits + r.negativeHits + r.loads
    const rate = count ? ((100 * (r.hits + r.negativeHits)) / count).toFixed(1) + '%' : '暂无读取'
    return {
      ...group, ...r, rate, count,
      parts: [
        { name: '内容命中', value: r.hits, color: '#3459ed' },
        { name: '空值命中', value: r.negativeHits, color: '#158379' },
        { name: '回源查询', value: r.loads, color: '#cf7715' },
      ],
    }
  })
})

// 人工刷新只取进程内计数，不触发商品查询，不把监测请求计入命中率。
async function refresh() {
  if (busy.value) return
  busy.value = true
  failed.value = false
  try {
    sample.value = await api<Snapshot>('/admin/cache')
  } catch {
    failed.value = true
  } finally {
    busy.value = false
  }
}
onMounted(refresh)
</script>

<template>
  <section aria-label="商品缓存监测" class="cache">
    <ListState v-if="!sample" :loading="busy" :failed="failed" @retry="refresh" />
    <template v-else>
      <div class="row between heading">
        <div class="row"><Activity /><h2>缓存监测</h2><span class="status">{{ sample.backend }}</span></div>
        <button class="soft" :disabled="busy" @click="refresh"><RefreshCw />刷新统计</button>
      </div>
      <p class="stamp" role="status">
        <span v-if="failed" class="red">刷新失败，保留上次统计。</span>
        本实例自 {{ timestamp.format(sample.startedAt) }} 累计 · 更新于 {{ timestamp.format(sample.sampledAt) }}
      </p>
      <div class="charts">
        <section v-for="chart in charts" :key="chart.id" class="tile" :aria-label="chart.title">
          <h3><component :is="chart.icon" />{{ chart.title }}</h3>
          <div class="row between rate">
            <div class="rate-label"><strong>{{ chart.rate }}</strong><span v-if="chart.count">命中率</span></div>
            <span>共 {{ number.format(chart.count) }} 次读取</span>
          </div>
          <div class="bar" aria-hidden="true">
            <i v-for="part in chart.parts" :key="part.name"
               :style="{ flexGrow: part.value, background: part.color }"></i>
          </div>
          <dl>
            <div v-for="part in chart.parts" :key="part.name">
              <dt><i :style="{ background: part.color }"></i>{{ part.name }}</dt>
              <dd>{{ number.format(part.value) }}</dd>
            </div>
          </dl>
          <p class="foot">拦截过期回填 {{ number.format(chart.discarded) }} 次 · 缓存读写异常 {{ number.format(chart.errors) }} 次</p>
        </section>
      </div>
      <section class="tile">
        <h3>缓存清理补偿</h3>
        <dl>
          <div><dt>清理失败</dt><dd>{{ number.format(sample.evictionFailures) }}</dd></div>
          <div><dt>补偿成功</dt><dd>{{ number.format(sample.recoveredEvictions) }}</dd></div>
          <div><dt>待重试商品</dt><dd :class="{ red: sample.pendingEvictions }">{{ number.format(sample.pendingEvictions) }}</dd></div>
        </dl>
        <p class="foot">清理失败后按商品合并重试，待重试数按商品去重。重启后本机统计清零。</p>
      </section>
      <details>
        <summary>如何理解这些数字？</summary>
        <p>命中率 =（内容命中 + 空值命中）÷ 总读取次数。空值命中表示短期内已查过该商品不存在或未上架。</p>
        <p>回源查询表示需要从数据库重新加载商品或榜单。卖家状态仍会单独检查，回源次数与数据库语句条数不同。</p>
        <p>查询期间发生改价、下架或标记超时，旧结果会被拦截，避免写回缓存。成交价和库存以下单时的数据库校验为准。</p>
      </details>
    </template>
  </section>
</template>

<style scoped>
.cache { display: grid; gap: 16px; font-variant-numeric: tabular-nums; min-width: 0; }
.heading, .rate { flex-wrap: wrap; gap: 8px; }
.heading .row, h3 { gap: 8px; display: flex; align-items: center; }
svg { color: var(--blue); }
h2 { font-size: 20px; }
h3 { font-size: 16px; }
.stamp, .foot, dt, .rate span, details { color: #53627c; font-size: 13px; }
.stamp { margin-top: -8px; }
.charts { display: grid; gap: 16px; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.tile { background: white; border: 1px solid var(--border); border-radius: 16px; padding: 20px; min-width: 0; }
.rate { align-items: baseline; margin: 12px 0 6px; }
.rate-label { display: flex; align-items: baseline; gap: 6px; }
.rate strong { font-size: 28px; letter-spacing: -.5px; }
.bar { display: flex; background: #eff2f8; height: 9px; border-radius: 5px; overflow: hidden; }
dl { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 6px; margin: 17px 0; }
dt i { display: inline-block; width: 8px; height: 8px; margin-right: 6px; border-radius: 50%; }
dd { font-size: 19px; font-weight: 650; margin: 2px 0 0; overflow-wrap: anywhere; }
.foot { border-top: 1px solid var(--border); padding-top: 12px; }
summary { cursor: pointer; color: var(--blue); font-size: 14px; }
details p { margin-top: 8px; }
@media (max-width: 760px) {
  .charts { grid-template-columns: minmax(0, 1fr); }
  .tile { padding: 15px; }
}
@media (max-width: 400px) {
  .heading button { padding: 8px 10px; font-size: 13px; }
  .heading .status { font-size: 11px; }
  dt { font-size: 12px; }
  dt i { margin-right: 4px; width: 6px; height: 6px; }
}
</style>
