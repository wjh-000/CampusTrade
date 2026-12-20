<script setup lang="ts">
import { ref } from 'vue'
import { api } from './api'
import { Bot } from 'lucide-vue-next'
const text = ref('')
const turns = ref<{ text: string; topic: string; answer: string }[]>([])
const busy = ref(false)
async function ask(question: string) {
  if (busy.value || !question.trim()) return
  busy.value = true
  try {
    const value = await api<{ topic: string; answer: string }>('/assistant/help', 'POST', {
      question,
    })
    turns.value = [{ text: question, ...value }, ...turns.value].slice(0, 8)
    text.value = ''
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section class="stack help">
    <h2 class="row"><Bot />智能客服</h2>
    <p class="muted">
      从平台帮助库中查找答案，仅解释规则。请勿输入密码、学号等隐私信息。最近 8
      条问答仅保留在当前页面。
    </p>
    <div class="row topics">
      <button
        v-for="s in [
          '校园认证',
          '如何退款',
          '打包购买',
          '关注卖家',
          '领取优惠券',
          '发布求购',
          '取货码过期怎么办',
          '订单时间线',
          '按预算搜索',
        ]"
        class="soft"
        @click="ask(s)"
      >
        {{ s }}
      </button>
    </div>
    <form class="row" @submit.prevent="ask(text)">
      <input
        class="grow"
        aria-label="你的问题"
        v-model.trim="text"
        placeholder="比如，订单怎么取消？"
        maxlength="200"
        required
      /><button class="primary" :disabled="busy">提问</button>
    </form>
    <div class="stack" v-for="(turn, i) in turns" :key="i" aria-live="polite">
      <h3>{{ turn.text }}</h3>
      <p style="white-space: pre-line">
        <strong class="current">{{ turn.topic }} · </strong>{{ turn.answer }}
      </p>
    </div>
  </section>
</template>
<style scoped>
.help {
  margin: auto;
  max-width: 760px;
  padding: 24px;
  border: 1px solid var(--border);
  background: white;
  border-radius: 16px;
}
.topics {
  flex-wrap: wrap;
}
form input {
  min-width: 0;
  width: auto;
}
form button {
  flex: none;
}
.help > div.stack {
  padding-top: 16px;
  border-top: 1px solid var(--border);
}
</style>
