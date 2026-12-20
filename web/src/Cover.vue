<script setup lang="ts">
import { computed } from 'vue'
const { cover, eager = false } = defineProps<{ cover: string; eager?: boolean }>()
// Vite 只把文件地址放入脚本。浏览器根据视口决定何时下载每张图片。
const presets = import.meta.glob<string>('./presets/*.webp', {
  eager: true, import: 'default', query: '?url',
})
const src = computed(() => cover.length === 36 ? '/api/photos/' + cover
  : presets['./presets/' + cover + '.webp'] ?? presets['./presets/0.webp'])
</script>
<template>
  <img class="cover" :src="src" :loading="eager ? 'eager' : 'lazy'" decoding="async"
    :alt="cover.length === 36 ? '商品照片' : '示例商品图片'" />
</template>
