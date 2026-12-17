import { ref } from 'vue'

export interface Account {
  id: number
  username: string
  nickname: string
  campus: string
  roleName: string
  enabled: boolean
}
export interface Item {
  gallery?: string[]
  id: number
  sellerId: number
  title: string
  description: string
  quality: string
  price: number
  category: string
  cover: string
  location: string
  stock: number
  version: number
  status: string
  createdAt: number
  sales: number
}
export interface Meeting {
  proposedBy:number
  meetAt:number
  place:string
  confirmed:boolean
  version:number
}
export interface Order {
  meeting?: Meeting
  id: number
  buyerId: number
  sellerId: number
  title: string
  cover: string
  location: string
  total: number
  quantity: number
  status: string
  createdAt: number
  expiresAt: number
}
export interface Notice {
  id: number
  body: string
  seen: boolean
  createdAt: number
}
export interface Page<T> {
  rows: T[]
  total: number
  size: number
  page: number
}

export const user = ref<Account>()
export const message = ref('')
let timer: number
export function toast(text: string) {
  message.value = text
  clearTimeout(timer)
  timer = window.setTimeout(() => (message.value = ''), 3400)
}
export function clearSession() {
  sessionStorage.removeItem('ct-token')
  user.value = undefined
}

// 页面只处理业务数据。失效会话、网络异常和统一错误提示在此集中处理。
export async function api<T>(path: string, method = 'GET', data?: unknown): Promise<T> {
  const headers = new Headers()
  const token = sessionStorage.getItem('ct-token')
  if (token) headers.set('Authorization', 'Bearer ' + token)
  if (data && !(data instanceof FormData)) headers.set('Content-Type', 'application/json')
  try {
    const res = await fetch('/api' + path, {
      method,
      headers,
      body: data instanceof FormData ? data : JSON.stringify(data),
    })
    if (res.status === 401 && token && sessionStorage.getItem('ct-token') === token) clearSession()
    const result = await res.json()
    if (!res.ok) throw new Error(result.message || '请求失败')
    return result.data as T
  } catch (e) {
    toast(e instanceof TypeError ? '网络异常，请稍后重试' : (e as Error).message)
    throw e
  }
}

export const categories: Record<string, string> = {
  DIGITAL: '数码电子',
  BOOKS: '教材书籍',
  LIFE: '生活用品',
  SPORT: '运动户外',
  TRAVEL: '校园出行',
  OTHER: '其他',
}
export const qualities: Record<string, string> = {
  NEW: '全新',
  LIKE_NEW: '几乎全新',
  GOOD: '轻微使用',
  USED: '明显使用',
}
export const states: Record<string, string> = {
  ACTIVE: '已上架',
  OFFLINE: '已下架',
  BLOCKED: '已封禁',
  PENDING: '待接单',
  ACCEPTED: '待面交',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  EXPIRED: '已超时',
}
export const money = (price: number) =>
  Number(price).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
export const date = (time: number) =>
  new Date(time).toLocaleString('zh-CN', {
    hour12: false,
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
