// 仅在全新本地演示库运行。会模拟校园认证、求购、关注、清仓与助手。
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

    for (const p of [b, s]) {
      await click(p, '同校好物')
      await p.getByLabel('学校全称').fill('星河大学')
      await click(p, '提交校园认证')
      await waitText(p, '待核验')
    }
    await click(a, '管理')
    await click(a, '校园认证')
    for (const name of ['buyer', 'seller']) {
      const card = a.locator('.record').filter({ hasText: name })
      await click(card, '核验通过')
      await click(a, '确认操作')
      await card.waitFor({ state: 'detached' })
    }
    await click(b, '刷新认证状态')
    await b.locator('.product').filter({ hasText: '蓝牙降噪耳机' }).click()
    await waitText(b, '校园已认证')
    await click(b, '关注卖家')
    await button(b, '取消关注').waitFor()
    await click(b, '关闭')
    await click(b, '关注动态')
    await b.locator('.product').first().waitFor()
    await checkWidth(b)
    console.log('PASS school review, same-school listings and seller follow')

    await click(b, '求购广场')
    await click(b, '发布求购')
    await b.getByLabel('商品关键词').fill('耳机')
    await b.getByLabel('最高预算').fill('300')
    await click(b, '确认发布求购')
    await click(b, '匹配商品')
    await b.locator('.product').filter({ hasText: '蓝牙降噪耳机' }).waitFor()
    await checkWidth(b)
    await click(s, '市集')
    await click(s, '发布闲置')
    await s.getByLabel('商品名称').fill('降噪耳机')
    await s.getByLabel('面交地点').fill('东门')
    await s.getByLabel('商品描述').fill('轻微磨损')
    await click(s, '发布助手 · 生成文案与估价')
    await click(s, '采用草稿')
    assert((await s.getByLabel('商品描述').inputValue()).includes('轻微磨损'))
    await s.getByLabel('售价（元）').fill('128')
    await click(s, '确认发布')
    await waitText(s, '发布成功')
    await click(b, '消息')
    await waitText(b, '求购匹配')
    await waitText(b, '关注上新')
    console.log('PASS wanted match, draft generation, dual notifications')

    await click(s, '市集')
    await click(s, '毕业季')
    await click(s, '发布清仓包')
    for (const part of ['蓝牙降噪耳机', '机械键盘'])
      await s.locator('.choice').filter({ hasText: part }).click()
    await s.getByLabel('清仓包名称').fill('宿舍好物组合')
    await s.getByLabel('统一面交地点').fill('北门')
    await s.getByLabel('打包价（元）').fill('350')
    await click(s, '确认发布清仓包')
    await waitText(s, '宿舍好物组合')
    await click(b, '市集')
    await click(b, '毕业季')
    await waitText(b, '宿舍好物组合')
    await checkWidth(b)
    await click(b, '打包购买')
    await click(b, '确认打包下单 · ¥350')
    await waitText(b, '整包明细')
    await checkWidth(b)
    await click(b, '取消订单')
    await click(b, '确认')
    await waitText(b, '已取消')
    await click(b, '校园助手')
    await b.getByLabel('你的问题').fill('怎么申请售后')
    await click(b, '提问')
    await waitText(b, '上传凭证')
    await checkWidth(b)
    await checkWidth(a)
    assert.deepEqual(errors, [])
    console.log('PASS graduation pack, order details, cancellation and local help')
  } finally {
    await browser.close()
  }
}
main().catch((e) => {
  console.error(e, errors)
  process.exitCode = 1
})
