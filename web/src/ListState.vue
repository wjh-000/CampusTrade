<script setup lang="ts">
defineProps<{ loading: boolean; failed?: boolean; empty?: string }>()
defineEmits<{ retry: [] }>()
</script>
<template>
  <div class="empty" role="status" aria-live="polite">
    <slot />
    <span>{{
      loading ? '加载中…' : failed ? '暂时无法读取，请稍后重试' : empty || '这里还没有记录'
    }}</span>
    <button v-if="!loading" class="link" @click="$emit('retry')">
      {{ failed ? '重试' : '重新加载' }}
    </button>
  </div>
</template>
