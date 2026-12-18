<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { api, money, type Page, type Item } from './api'
import Cover from './Cover.vue'
import Pager from './Pager.vue'
const { seller } = defineProps<{ seller?: number }>()
defineEmits<{ inspect: [number] }>()
const page = ref<Page<Item>>()
async function load(n = 1) {
  page.value = await api<Page<Item>>('/showcase?page=' + n + (seller ? '&seller=' + seller : ''))
}
onMounted(() => load())
</script>
<template>
  <section v-if="page" class="stack">
    <h3>{{ seller ? '在售商品' : '售罄候补' }} · {{ page.total }}</h3>
    <p class="muted" v-if="!seller">
      点开商品加入候补。取消订单或补货时按顺序提醒，收到通知后仍需下单。
    </p>
    <p v-if="!page.total" class="muted">这里暂时没有商品</p>
    <button
      class="record"
      v-for="item in page.rows"
      :key="item.id"
      @click="$emit('inspect', item.id)"
    >
      <Cover class="thumb" :cover="item.cover" /><strong class="grow">{{ item.title }}</strong>
      <span class="current">¥{{ money(item.price) }} · {{ seller ? '查看商品' : '查看候补' }}</span>
    </button>
    <Pager :total="page.total" :page="page.page" :size="page.size" @change="load" />
  </section>
</template>
