// 仅在全新本地演示库运行。会新增商品、私信及订单，最后确认收货。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')
const path = require('node:path')
const port = Number(process.argv[2])
assert(Number.isInteger(port) && port > 0 && port < 65536, '请指定隔离演示库端口')
const base = 'http://127.0.0.1:' + port
const button = (p, name) => p.getByRole('button', { name, exact: true })
const byText = (p, name) => p.getByText(name, { exact: true })
const waitText = (p, text) => p.getByText(text).first().waitFor()
const title = '联调 · 校园器材包'
const errors = []
let refreshes = 0

async function login(browser, role, width) {
  const p = await browser.newPage({ viewport: { width, height: 900 } })
  p.setDefaultTimeout(7000)
  p.on('pageerror', (e) => errors.push(e.message))
  p.on('response', (r) => {
    if (r.status() >= 400) errors.push(r.status() + ' ' + new URL(r.url()).pathname)
  })
  p.on('websocket', (ws) =>
    ws.on('framereceived', (e) => {
      if (e.payload === 'sync') refreshes++
    }),
  )
  await p.goto(base)
  await p.locator('.account').click()
  await button(p, role).click()
  await p.locator('nav .account i').waitFor()
  return p
}

async function checkWidth(p) {
  assert(
    await p.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
    '页面横向溢出',
  )
}

async function main() {
  const browser = await chromium.launch({
    channel: process.env.CT_BROWSER || 'msedge',
    headless: true,
  })
  try {
    const s = await login(browser, '卖家', 1250)
    await button(s, '发布闲置').click()
    await s.getByLabel('商品名称').fill(title)
    await s.getByLabel('售价（元）').fill('56')
    await s.getByLabel('面交地点').fill('东门')
    await s.getByLabel('商品描述').fill('有两张照片，支持当面验货。')
    const picture = path.resolve(__dirname, '../web/public/catalog.png')
    await s.locator('input[type=file]').setInputFiles([picture, picture])
    await button(s, '设为封面').click()
    await button(s, '确认发布').click()
    await waitText(s, title)
    const b = await login(browser, '买家', 390)
    await checkWidth(b)
    await b.locator('.product').filter({ hasText: title }).click()
    await button(b, '下一张').click()
    await waitText(b, '2 / 2')
    await button(b.locator('dialog'), '收藏').click()
    await button(b, '已收藏').waitFor()
    await button(b, '关闭').click()
    await s.locator('article').filter({ hasText: title }).getByText('编辑').click()
    await s.getByLabel('售价（元）').fill('45')
    await button(s, '保存修改').click()
    await waitText(s, '已保存')
    await b.locator('nav').getByText('消息').click()
    await waitText(b, '收藏降价')
    await button(b, '收藏').click()
    await b.locator('.product').filter({ hasText: title }).click()
    await waitText(b, '1 / 2')
    console.log('PASS upload, cover, carousel, favorites, discount')
    await button(b, '私聊卖家').click()
    await waitText(b, '已连接')
    await b.getByLabel('私信内容').fill('周五面交方便吗')
    await button(b, '发送').click()
    await waitText(b.locator('.messages'), '周五面交方便吗')
    await s.locator('nav b').waitFor()
    await s.locator('nav').getByText('消息').click()
    await s.locator('.thread').filter({ hasText: title }).click()
    await waitText(s.locator('.messages'), '周五面交方便吗')
    await s.getByLabel('私信内容').fill('可以，下午三点见')
    await button(s, '发送').click()
    await waitText(b.locator('.messages'), '可以，下午三点见')
    await waitText(s.locator('.messages'), / 已读/)
    assert(refreshes > 0)
    await checkWidth(b)
    console.log('PASS WebSocket refresh, unread, private reply, read receipt')
    await b.locator('nav .account').click()
    await button(b, '退出登录').click()
    await b.locator('nav .account').getByText('登录').waitFor()
    await s.getByLabel('私信内容').fill('记得带学生卡')
    await button(s, '发送').click()
    await waitText(s.locator('.messages'), '记得带学生卡')
    await b.locator('nav .account').click()
    await button(b, '买家').click()
    await b.locator('nav b').waitFor()
    await b.locator('nav').getByText('消息').click()
    await b.locator('.thread').filter({ hasText: '记得带学生卡' }).click()
    await waitText(b.locator('.messages'), '记得带学生卡')
    console.log('PASS offline delivery and login recovery')
    await button(b, '收藏').click()
    await b.locator('.product').filter({ hasText: title }).click()
    await b.getByRole('button', { name: /确认下单/ }).click()
    await waitText(b, '待接单')
    await button(b, '联系对方').click()
    await waitText(b.locator('.messages'), '可以，下午三点见')
    await button(b, '订单').click()
    await button(s, '订单').click()
    await button(s, '我卖出的').click()
    await button(s, '接单').click()
    await button(s, '确认').click()
    await button(s, '预约面交').click()
    await s.getByLabel('面交地点').fill('图书馆北门')
    await button(s, '发送预约').click()
    await waitText(s, '等待对方确认')
    await button(b, '刷新').click()
    await button(b, '确认预约').click()
    await waitText(b, '面交已约定')
    await button(b, '改约').click()
    await b.getByLabel('面交地点').fill('图书馆南门')
    await button(b, '发送改约请求').click()
    await waitText(b, '等待对方确认')
    await button(s, '刷新').click()
    await waitText(s, '图书馆南门')
    await button(s, '确认预约').click()
    await waitText(s, '面交已约定')
    await button(b, '刷新').click()
    await waitText(b, '面交已约定')
    await checkWidth(b)
    await button(b, '确认收货').click()
    await button(b, '确认').click()
    await byText(b, '已完成').waitFor()
    assert.deepEqual(errors, [])
    console.log('PASS appointment, reschedule, confirmation, checkout, 390px + 1250px')
  } finally {
    await browser.close()
  }
}
main().catch((e) => {
  console.error(e, errors)
  process.exitCode = 1
})
