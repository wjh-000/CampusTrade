<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { UploadCloud, X } from 'lucide-vue-next'
import { api, categories, qualities, type Item, toast, money } from './api'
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
  version: item?.version,
})

interface Suggestion {
  draft: string
  source: string
  tip: string
  estimate: number | null
  low: number
  high: number
  samples: number
  soldSamples: number
}
const suggestion = ref<Suggestion>()
const writing = ref(false)
let revision = 0
watch(
  () => [form.title, form.category, form.quality, form.location, form.description],
  () => {
    ++revision
    suggestion.value = undefined
  },
)
async function suggest() {
  if (writing.value) return
  if (!form.title) return toast('请先填商品名称')
  if (form.description.length > 300) return toast('生成文案前请把描述精简到 300 字以内')
  writing.value = true
  const id = ++revision
  try {
    const result = await api<Suggestion>('/assistant/listing', 'POST', {
      title: form.title,
      quality: form.quality,
      category: form.category,
      location: form.location,
      facts: form.description,
    })
    if (id === revision) suggestion.value = result
  } finally {
    writing.value = false
  }
}
const images = ref<string[]>(item ? [item.cover, ...(item.gallery || [])] : [])
function add(id: string) {
  if (images.value.includes(id)) return toast('这张图已添加')
  if (images.value.length >= 6) return toast('最多选择 6 张图片')
  images.value.push(id)
}
function pin(index: number) {
  const [picked] = images.value.splice(index, 1)
  images.value.unshift(picked)
}
async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  if (!files.length || busy.value) return
  if (files.length + images.value.length > 6) return toast('含封面最多 6 张，请减少选择')
  if (files.some((file) => file.size > 3 * 1024 * 1024)) return toast('请选择每张 3 MB 以内的图片')
  busy.value = true
  try {
    for (const file of files) {
      const data = new FormData()
      data.append('file', file)
      uploaded.value = await api<string>('/photos', 'POST', data)
      visual.value = undefined
      add(uploaded.value)
    }
  } finally {
    busy.value = false
  }
}
type Draft = { title: string; category: string; description: string; source: string }
const visual = ref<Draft>()
const uploaded = ref('')
async function recognize() {
  if (!uploaded.value || busy.value) return
  busy.value = true
  try {
    visual.value = await api<Draft>('/assistant/vision?photoId=' + uploaded.value, 'POST')
    if (!visual.value) toast('暂无相似实拍样本，请手动填写或配置本机视觉模型')
  } finally {
    busy.value = false
  }
}
function adopt() {
  if (!visual.value) return
  const { title, category, description } = visual.value
  Object.assign(form, { title, category, description })
  visual.value = undefined
}
async function submit() {
  if (busy.value) return
  busy.value = true
  try {
    await api(item ? '/items/' + item.id : '/items', item ? 'PUT' : 'POST', {
      ...form,
      cover: images.value[0] || '0',
      gallery: images.value.slice(1),
    })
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
      <div class="stack assistant">
        <button type="button" class="soft" :disabled="writing || busy" @click="suggest">
          {{ writing ? '正在整理…' : '发布助手 · 生成文案与估价' }}
        </button>
        <template v-if="suggestion">
          <strong>{{ suggestion.source === 'OLLAMA' ? '本机模型润色' : '本地模板草稿' }}</strong>
          <p style="white-space: pre-wrap">{{ suggestion.draft }}</p>
          <small>{{ suggestion.tip }}。请核对事实，采用后仍可编辑。</small>
          <template v-if="suggestion.estimate !== null">
            <b>参考价 ¥{{ money(suggestion.estimate) }}</b>
            <small
              >来自 {{ suggestion.samples }} 位其他卖家，其中 {{ suggestion.soldSamples }} 份为近 90
              天成交，其余为在售价，范围 ¥{{ money(suggestion.low) }} 至 ¥{{
                money(suggestion.high)
              }}。样本有限，不代表实际成交价。</small
            >
            <button type="button" class="link" @click="form.price = suggestion.estimate">
              使用参考价
            </button>
          </template>
          <small v-else>暂无可靠的相似商品样本，请自行定价。</small>
          <button type="button" class="link" @click="form.description = suggestion.draft">
            采用草稿
          </button>
        </template>
      </div>
      <div v-if="uploaded && images.includes(uploaded)" class="stack assistant">
        <button class="soft" type="button" :disabled="busy" @click="recognize">
          识别最近上传的照片
        </button>
        <template v-if="visual">
          <b>{{ visual.source }} · {{ categories[visual.category] }} · {{ visual.title }}</b>
          <p>{{ visual.description }}</p>
          <small>请核对物品名称与成色，采用后可编辑。</small>
          <button class="link" type="button" @click="adopt">采用图片建议</button>
        </template>
      </div>
      <div class="row">
        <label class="soft upload"
          ><UploadCloud />上传照片 {{ images.length }}/6<input
            type="file"
            multiple
            :disabled="busy || images.length === 6"
            accept="image/jpeg,image/png"
            @change="upload"
        /></label>
        <small>JPG / PNG · 每张 3 MB 内</small>
      </div>
      <div v-if="images.length" class="photos">
        <div v-for="(image, i) in images" :key="image">
          <Cover :cover="image" />
          <button
            type="button"
            class="remove"
            :aria-label="'移除第 ' + (i + 1) + ' 张图片'"
            :disabled="busy"
            @click="images.splice(i, 1)"
          >
            <X />
          </button>
          <button type="button" class="link" :disabled="!i || busy" @click="pin(i)">
            {{ i ? '设为封面' : '当前封面' }}
          </button>
        </div>
      </div>
      <small v-else>未选择图片时，使用默认示例图。</small>
      <details>
        <summary>使用示例图</summary>
        <div class="gallery">
          <button
            v-for="n in 12"
            type="button"
            :aria-label="'选择图 ' + n"
            :disabled="busy || images.includes(String(n - 1))"
            @click="add(String(n - 1))"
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

<style scoped>
.assistant {
  border: 1px solid var(--border);
  border-radius: 14px;
  padding: 12px;
}
.photos {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.photos > div {
  position: relative;
  text-align: center;
}
.photos .cover {
  border-radius: 8px;
}
.photos .link {
  padding: 4px;
}
.remove {
  position: absolute;
  right: 3px;
  top: 3px;
  background: #172036cc;
  color: white;
  border-radius: 50%;
  padding: 3px;
}
.remove svg {
  width: 16px;
  height: 16px;
}
</style>
