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
  proposedBy: number
  meetAt: number
  place: string
  confirmed: boolean
  version: number
}
export interface Offer {
  id: number
  itemId: number
  sellerId: number
  title: string
  kind: 'COUPON' | 'FLASH'
  minSpend: number
  discount: number
  price: number
  stock: number
  remaining: number
  startsAt: number
  endsAt: number
  held: boolean
  used: boolean
}
export interface OrderInfo {
  promotionKind?: Offer['kind']
  discount?: number
  payment: 'HELD' | 'PROTECTED' | 'FROZEN' | 'REFUNDED' | 'SETTLED' | null
  releaseAt: number | null
  serviceState: string | null
  reviewed: boolean
}
export interface Seller {
  followers: number
  id: number
  nickname: string
  verified: boolean
  following: boolean
}
export interface BundleLine {
  bundleId: number
  itemId: number
  title: string
  price: number
  cover: string
}
export interface Order {
  bundleLines?: BundleLine[]
  info?: OrderInfo
  updatedAt: number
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
export interface Ticket {
  orderId: number
  title: string
  buyerId: number
  sellerId: number
  total: number
  payment: string | null
  state: string
  reason: string
  sellerReply?: string
  hasProof: boolean
  verdict?: string
  createdAt: number
  updatedAt: number
}
export interface Notice {
  itemId?: number
  orderId?: number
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

// 私有售后图片也要带登录凭证。由弹窗在关闭时释放临时地址。
export async function proofImage(id: number) {
  const token = sessionStorage.getItem('ct-token')
  if (!token) throw new Error('请重新登录')
  const response = await fetch('/api/support/' + id + '/proof', {
    headers: { Authorization: 'Bearer ' + token },
    cache: 'no-store',
  })
  if (!response.ok) throw new Error('凭证获取失败，请刷新后重试')
  return URL.createObjectURL(await response.blob())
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
  HELD: '模拟款已暂存',
  PROTECTED: '售后保护中',
  FROZEN: '售后处理中 · 结算暂停',
  REFUNDED: '模拟款已退回',
  SETTLED: '模拟款已结算',
  OPEN: '待处理',
  DISPUTED: '待管理员仲裁',
  APPROVED: '售后通过',
  REJECTED: '售后驳回',
  DISMISS: '举报驳回',
  BLOCK: '商品已封禁',
  SUSPEND: '已封禁商品并停用卖家',
  TOP_UP: '模拟充值',
  PAY: '订单支付',
  REFUND: '订单退款',
  INCOME: '销售结算',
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

// 字典只用于提示。校区展示和学校认证分别保存，不能通过修改个人资料获取认证。
export const schools = [
  '星河大学',
  '海棠大学',
  '江城理工大学',
  '清华大学',
  '北京大学',
  '复旦大学',
  '上海交通大学',
  '浙江大学',
  '武汉大学',
  '华中科技大学',
  '中山大学',
  '南京大学',
  '四川大学',
  '西安交通大学',
  '哈尔滨工业大学',
]
export const campuses = ['主校区', '东校区', '西校区', '南校区', '北校区', '大学城校区', ...schools]
