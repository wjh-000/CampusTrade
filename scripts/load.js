// k6 只接受本机端口。每次运行创建独立的卖家、商品和四个买家。
import http from 'k6/http'
import { check, fail } from 'k6'
import { Counter, Trend } from 'k6/metrics'

const port = __ENV.CT_PORT
if (!/^\d{1,5}$/.test(port) || Number(port) > 65535) throw Error('CT_PORT 需指向隔离测试库')
const url = 'http://127.0.0.1:' + port + '/api'
const sales = new Counter('flash_winners')
const orders = new Trend('normal_order_ms', true)
const searches = new Trend('search_ms', true)
const flash = new Trend('flash_ms', true)
export const options = {
  scenarios: { race: { executor: 'per-vu-iterations', vus: 4, iterations: 10, maxDuration: '1m' } },
  thresholds: { checks: ['rate==1'], flash_winners: ['count==1'], http_req_failed: ['rate==0'] },
}
function post(path, data, token, contested = false) {
  const headers = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token
  return http.post(url + path, JSON.stringify(data), {
    headers,
    responseCallback: contested ? http.expectedStatuses(200, 409) : http.expectedStatuses(200),
  })
}
function ok(res) {
  if (res.status !== 200) fail('HTTP ' + res.status)
  return res.json('data')
}
export function setup() {
  const prefix = 'load' + Date.now()
  function signup(i) {
    const creds = { username: prefix + i, password: 'Load!' + Date.now() + 'xE' }
    ok(post('/auth/register', { ...creds, nickname: '压测同学', campus: '测试区' }))
    return ok(post('/auth/login', creds)).token
  }
  const seller = signup(0)
  const buyers = [1, 2, 3, 4].map(signup)
  const item = ok(
    post(
      '/items',
      {
        title: prefix + '耳机',
        price: 29.9,
        stock: 80,
        quality: 'GOOD',
        category: 'DIGITAL',
        location: '东门',
        cover: '0',
        description: '仅用于压力测试',
      },
      seller,
    ),
  )
  const event = ok(
    post(
      '/promotions',
      {
        itemId: item.id,
        kind: 'FLASH',
        quota: 1,
        minSpend: 0,
        discount: 5,
        startsAt: 0,
        endsAt: Date.now() + 600000,
      },
      seller,
    ),
  )
  return { prefix, buyers, itemId: item.id, promotionId: event.id }
}
export default function (data) {
  const token = data.buyers[__VU - 1]
  const search = http.get(url + '/items?q=' + data.prefix)
  searches.add(search.timings.duration)
  check(search, { 'search hit': (r) => r.status === 200 && r.json('data.total') === 1 })
  const order = {
    quantity: 1,
    itemId: data.itemId,
    expectedPrice: 29.9,
    requestId: data.prefix + '-' + __VU + '-' + __ITER,
  }
  const buy = post('/orders', order, token)
  orders.add(buy.timings.duration)
  check(buy, { reserved: (r) => r.status === 200 && r.json('data.total') === 29.9 })
  const rush = post(
    '/orders',
    { ...order, requestId: order.requestId + '-flash', promotionId: data.promotionId },
    token,
    true,
  )
  flash.add(rush.timings.duration)
  sales.add(rush.status === 200 ? 1 : 0)
  check(rush, {
    'flash status': (r) => r.status === 409 || (r.status === 200 && r.json('data.total') === 24.9),
  })
}
export function teardown(data) {
  check(http.get(url + '/items/' + data.itemId), {
    'stock matches': (r) => r.json('data.stock') === 39,
  })
}
