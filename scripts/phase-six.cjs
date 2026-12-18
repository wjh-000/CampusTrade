// 仅在全新本地演示库运行。会模拟议价、候补与取货码交接。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')
const path = require('node:path')
const port = Number(process.argv[2])
assert(Number.isInteger(port) && port > 0 && port < 65536, '请指定隔离演示库端口')
const base = 'http://127.0.0.1:' + port
const button = (p, name) => p.getByRole('button', { name, exact: true })
const waitText = (p, text) => p.getByText(text).first().waitFor()
const errors = []

async function login(browser, role, width) {
  const p = await browser.newPage({ viewport: { width, height: 900 } })
  p.setDefaultTimeout(12000)
  p.on('pageerror', (e) => errors.push(e.message))
  p.on('response', (r) => {
    if (r.status() >= 400) errors.push(r.status() + ' ' + new URL(r.url()).pathname)
  })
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
    const b = await login(browser, '买家', 390)
    const s = await login(browser, '卖家', 1150)
    const a = await login(browser, '管理员', 390)
    const click = async (p, label) => button(p, label).click()

    await b.locator('.product').filter({ hasText: '蓝牙降噪耳机' }).click()
    await click(b, '卖家主页')
    const profile = b.getByRole('dialog', { name: '卖家主页' })
    await waitText(profile, '在售商品')
    await checkWidth(b)
    await click(profile, '关闭')
    await click(b, '我要议价')
    await b.getByLabel('我的报价').fill('200')
    await click(b, '发送报价')
    await waitText(b, '报价已发送')
    await click(b, '关闭')
    await click(s, '订单')
    await click(s, '我的议价')
    await click(s, '还价')
    await s.getByLabel('还价金额').fill('220')
    await click(s, '提交还价')
    await waitText(s, '待买家答复')
    await click(b, '订单')
    await click(b, '我的议价')
    await click(b, '接受报价')
    await click(b, '协议价下单 · ¥220')
    await waitText(b, '待接单')
    await checkWidth(b)
    console.log('PASS profile, counteroffer and agreed checkout')
    await click(a, '售罄候补')
    await a.locator('.record').filter({ hasText: '蓝牙降噪耳机' }).click()
    await click(a, '加入候补')
    await waitText(a, '候补第 1 位')
    await click(a, '退出候补')
    await waitText(a, '已退出候补')
    await click(a, '关闭')
    await click(a, '管理')
    await click(a, '面交超时')
    await waitText(a, '暂无超时面交')
    await checkWidth(a)
    await click(s, '我卖出的')
    await click(s, '接单')
    await click(s, '确认')
    await waitText(s, '待面交')
    await b.getByRole('button', { name: /^消息/ }).click()
    await b.locator('.notice-target').filter({ hasText: '已接单' }).click()
    await click(b, '申请延期一天')
    await waitText(b, '延期申请等待对方确认')
    await click(s, '面交与取货码')
    await click(s, '同意延期')
    await waitText(s, '面交延期一天已确认')
    await click(b, '刷新进度')
    await waitText(b, '面交延期一天已确认')
    console.log('PASS waiting list, overdue queue, notice link and extension')
    await click(b, '生成取货码')
    const qr = b.getByAltText('面交取货二维码')
    await qr.waitFor()
    const buffer = await qr.screenshot()
    await s
      .locator('input[type=file]')
      .setInputFiles({ name: 'code.png', mimeType: 'image/png', buffer })
    await waitText(s, '已识别')
    assert.equal(
      await s.getByLabel('八位取货码').inputValue(),
      await b.locator('.code strong').innerText(),
    )
    await click(s, '核验取货码')
    await waitText(s, '卖家已核验')
    await click(b, '刷新进度')
    await waitText(b, '卖家已核验')
    await checkWidth(b)
    await click(b, '关闭')
    await click(b, '订单')
    await click(b, '确认收货')
    await click(b, '确认')
    await waitText(b, '已完成')
    await click(b, '订单时间线')
    await waitText(b, '买家已确认收货')
    await checkWidth(b)
    assert.deepEqual(errors, [])
    console.log('PASS real QR image decode, seller verification, buyer completion and timeline')
  } finally {
    await browser.close()
  }
}
main().catch((e) => {
  console.error(e, errors)
  process.exitCode = 1
})
