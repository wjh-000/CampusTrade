<script setup lang="ts">
import { ref } from 'vue'
import { ChevronLeft, ChevronRight } from 'lucide-vue-next'
import Cover from './Cover.vue'

const { images } = defineProps<{ images: string[] }>()
const index = ref(0)
let touch = 0
function move(delta: number) {
  index.value = (index.value + delta + images.length) % images.length
}
function swipe(event: TouchEvent) {
  const offset = event.changedTouches[0].clientX - touch
  if (Math.abs(offset) > 50) move(offset < 0 ? 1 : -1)
}
</script>

<template>
  <div
    class="carousel"
    role="group"
    aria-label="商品相册"
    @keydown.left.prevent="move(-1)"
    @keydown.right.prevent="move(1)"
  >
    <div
      class="slide"
      @touchstart.passive="touch = $event.touches[0].clientX"
      @touchend.passive="swipe"
    >
      <Cover :cover="images[index]" eager />
      <template v-if="images.length > 1">
        <button aria-label="上一张" @click="move(-1)"><ChevronLeft /></button>
        <button aria-label="下一张" @click="move(1)"><ChevronRight /></button>
        <span aria-live="polite">{{ index + 1 }} / {{ images.length }}</span>
      </template>
    </div>
    <div v-if="images.length > 1" class="previews">
      <button
        v-for="(image, i) in images"
        :key="image"
        :aria-label="'查看第 ' + (i + 1) + ' 张图片'"
        :aria-pressed="index === i"
        @click="index = i"
      >
        <Cover :cover="image" />
      </button>
    </div>
  </div>
</template>

<style scoped>
.slide {
  position: relative;
}
.slide img {
  object-fit: contain;
}
.slide button,
.slide span {
  position: absolute;
  color: white;
  background: #13213fb5;
  border-radius: 18px;
  padding: 6px;
}
.slide button {
  top: calc(50% - 16px);
  left: 8px;
}
.slide button + button {
  left: auto;
  right: 8px;
}
.slide span {
  right: 8px;
  bottom: 8px;
  padding: 2px 9px;
  font-size: 12px;
}
.previews {
  margin-top: 8px;
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 6px;
}
.previews button {
  border-radius: 8px;
  border: 2px solid transparent;
  padding: 1px;
}
.previews button[aria-pressed='true'] {
  border-color: var(--blue);
}
.carousel .previews .cover {
  border-radius: 5px;
}
</style>
