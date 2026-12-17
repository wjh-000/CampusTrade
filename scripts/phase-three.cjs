// 仅在全新本地演示库运行。会模拟购物、足迹、领券、秒杀与统计。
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
  p.setDefaultTimeout(7000)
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

    await click(s, '我的发布')
    async function promote(title, kind) {
      const card = s.locator('article').filter({ hasText: title })
      await click(card, '设置优惠')
      await s.getByLabel('优惠类型').selectOption(kind)
      await s.getByLabel('每单减免').fill('8')
      await click(s, '发布活动')
      await s.locator('dialog').waitFor({ state: 'detached' })
    }
    await promote('降噪耳机', 'COUPON')
    await promote('通勤自行车', 'FLASH')
    await click(b, '领券秒杀')
    await click(b, '立即领券')
    await waitText(b, '已领取')
    await checkWidth(b)
    await click(b, '我参与的')
    await b
      .locator('.deal')
      .filter({ hasText: '降噪耳机' })
      .getByRole('button', { name: '查看商品' })
      .click()
    await click(b, '确认下单 · ¥260')
    await waitText(b, '单品券 · 已减 ¥8')
    await click(s, '订单')
    await click(s, '我卖出的')
    await click(s, '接单')
    await click(s, '确认')
    await waitText(s, '待面交')
    await click(b, '刷新')
    await click(b, '确认收货')
    await click(b, '确认')
    await waitText(b, '已完成')
    await click(a, '管理')
    await click(a, '运营看板')
    await waitText(a, '成交金额趋势')
    await waitText(a, '¥260')
    await a.getByRole('button', { name: /新增用户/ }).click()
    await waitText(a, '新增用户趋势')
    await checkWidth(a)
    console.log('PASS seller coupon, discounted checkout, mobile admin dashboard')
    await click(b, '市集')
    await click(b, '浏览足迹')
    await waitText(b, '降噪耳机')
    await click(b, '猜你喜欢')
    await b.locator('.product').first().waitFor()
    assert.equal(await b.locator('.product').filter({ hasText: '降噪耳机' }).count(), 0)
    await click(b, '浏览足迹')
    await click(b, '清空足迹')
    await click(b, '确认清空')
    await waitText(b, '还没有浏览足迹')
    await click(b, '领券秒杀')
    await b
      .locator('.deal')
      .filter({ hasText: '通勤自行车' })
      .getByRole('button', { name: '查看商品' })
      .click()
    assert(await b.getByLabel('购买数量').isDisabled())
    await click(b, '确认下单 · ¥172')
    await waitText(b, '限时秒杀 · 已减 ¥8')
    await checkWidth(b)
    assert.deepEqual(errors, [])
    console.log('PASS history, picks, clear and flash checkout')
  } finally {
    await browser.close()
  }
}
main().catch((e) => {
  console.error(e, errors)
  process.exitCode = 1
})
