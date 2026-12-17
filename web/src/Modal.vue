<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import { message } from './api'
import { X } from 'lucide-vue-next'
defineProps<{ title: string }>()
defineEmits<{ close: [] }>()
const modal = ref<HTMLDialogElement>()
onMounted(() => modal.value?.showModal())
onUnmounted(() => modal.value?.close())
</script>
<template>
  <dialog ref="modal" :aria-label="title" @cancel.prevent="$emit('close')" @click.self="$emit('close')">
    <section class="dialog-body">
      <div class="row between">
        <h2>{{ title }}</h2>
        <button class="icon" aria-label="关闭" @click="$emit('close')"><X /></button>
      </div>
      <slot />
      <div v-if="message" class="alert" role="alert">{{ message }}</div>
    </section>
  </dialog>
</template>
