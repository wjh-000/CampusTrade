<script setup lang="ts">
defineProps<{ page: number; size: number; total: number }>()
defineEmits<{ change: [number] }>()
</script>
<template>
  <div class="pager row" v-if="total > size || page > 1">
    <button class="soft" :disabled="page === 1" @click="$emit('change', page - 1)">上一页</button>
    {{ page }} / {{ Math.max(1, Math.ceil(total / size)) }}
    <button class="soft" :disabled="page * size >= total" @click="$emit('change', page + 1)">
      下一页
    </button>
  </div>
</template>
