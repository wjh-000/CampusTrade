<script setup lang="ts">
import { reactive, ref } from 'vue'
import { UploadCloud } from 'lucide-vue-next'
import { api, categories, qualities, type Item, toast } from './api'
import Cover from './Cover.vue'
import Modal from './Modal.vue'

const { item } = defineProps<{ item?: Item }>()
const emit = defineEmits<{ saved: []; close: [] }>()
const busy = ref(false)
const form = reactive({
  title: item?.title || '',
  description: item?.description || '',
  category: item?.category || 'DIGITAL',
  quality: item?.quality || 'GOOD',
  price: item?.price,
  stock: item?.stock ?? 1,
  location: item?.location || '',
  cover: item?.cover || '0',
  version: item?.version,
})
async function upload(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  if (file.size > 3 * 1024 * 1024) return toast('请选择 3 MB 以内的图片')
  const data = new FormData()
  data.append('file', file)
  busy.value = true
  try {
    form.cover = await api<string>('/photos', 'POST', data)
  } finally {
    busy.value = false
  }
}
async function submit() {
  busy.value = true
  try {
    await api(item ? '/items/' + item.id : '/items', item ? 'PUT' : 'POST', form)
    emit('saved')
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <Modal :title="item ? '编辑商品' : '发布闲置'" @close="emit('close')">
    <form @submit.prevent="submit" class="stack">
      <label
        >商品名称<input
          v-model.trim="form.title"
          placeholder="比如，九成新的微单相机"
          required
          maxlength="64"
      /></label>
      <div class="pair">
        <label
          >分类<select v-model="form.category">
            <option v-for="(v, k) in categories" :value="k">{{ v }}</option>
          </select></label
        >
        <label
          >成色<select v-model="form.quality">
            <option v-for="(v, k) in qualities" :value="k">{{ v }}</option>
          </select></label
        >
        <label
          >售价（元）<input
            type="number"
            v-model.number="form.price"
            step=".01"
            min=".01"
            max="9999999.99"
            placeholder="0.00"
            required
        /></label>
        <label
          >可售库存<input
            type="number"
            v-model.number="form.stock"
            :min="item ? 0 : 1"
            max="9999"
            required
        /></label>
      </div>
      <label
        >面交地点<input
          v-model.trim="form.location"
          required
          maxlength="48"
          placeholder="建议选择校内公共场所"
      /></label>
      <label
        >商品描述<textarea
          v-model.trim="form.description"
          required
          maxlength="600"
          placeholder="说明使用时间、配件和瑕疵"
          rows="3"
        ></textarea>
      </label>
      <div class="row">
        <Cover class="thumb" :cover="form.cover" />
        <label class="soft upload"
          ><UploadCloud />上传照片<input type="file" accept="image/jpeg,image/png" @change="upload"
        /></label>
        <small>JPG / PNG · 3 MB 内</small>
      </div>
      <details>
        <summary>使用示例图</summary>
        <div class="gallery">
          <button
            v-for="n in 12"
            type="button"
            :aria-label="'选择图 ' + n"
            @click="form.cover = String(n - 1)"
          >
            <Cover :cover="String(n - 1)" />
          </button>
        </div>
      </details>
      <button class="primary" :disabled="busy">
        {{ busy ? '处理中…' : item ? '保存修改' : '确认发布' }}
      </button>
    </form>
  </Modal>
</template>
