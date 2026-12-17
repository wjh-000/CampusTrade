<script setup lang="ts">
defineProps<{ cover: string }>()
// 同一张图集中的 12 个封面共享一次请求。用户照片单独读取。
function position(value: string) {
  const index = Number(value)
  return { backgroundPosition: (index % 3) * 50 + '% ' + (Math.floor(index / 3) * 100) / 3 + '%' }
}
</script>
<template>
  <img v-if="cover.length === 36" class="cover" :src="'/api/photos/' + cover" alt="商品照片" />
  <div v-else class="cover preset" :style="position(cover)" role="img" aria-label="示例商品图片"></div>
</template>
