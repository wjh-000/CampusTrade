// 仅在全新本地演示库运行。验证智能检索、管理和报表。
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

    if (process.env.CT_SHOTS === '1') {
      await s.setViewportSize({ width: 1280, height: 786 })
      await s.locator('.product').first().waitFor()
      await s.locator('.toast').waitFor({ state: 'hidden' })
      await s.locator('.product img.cover').evaluateAll(images => Promise.all(images.slice(0, 4).map(img => img.decode())))
      await s.screenshot({ path: 'tmp/market-1280.png' })
      await s.setViewportSize({ width: 1150, height: 900 })
    }
    await b.getByLabel('搜索商品').fill('300元以内的耳机')
    await b.getByRole('button', { name: '搜索', exact: true }).click()
    await b.locator('.product').filter({ hasText: '蓝牙降噪耳机' }).waitFor()
    await checkWidth(b)
    await click(a, '管理')
    await a.getByLabel('搜索用户').fill('buyer')
    await click(a, '筛选用户')
    await a.getByLabel('选择 buyer').check()
    await click(a, '批量停用')
    await click(a, '确认')
    await waitText(a, '普通用户 · 已停用')
    await a.getByLabel('选择 buyer').check()
    await click(a, '批量启用')
    await click(a, '确认')
    await waitText(a, '普通用户 · 正常')
    await click(a, '操作审计')
    await waitText(a, '启用账号')
    await checkWidth(a)
    await click(a, '交易核对')
    await waitText(a, '核对正常')
    // 在一次性演示库通过真实接口产生统计，刷新面板本身不能产生新的商品查询。
    await click(a, '缓存监测')
    const panel = a.getByRole('region', { name: '商品缓存监测' })
    await waitText(panel, 'Caffeine')
    await waitText(panel, '暂无读取')
    const rows = (await (await a.request.get(base + '/api/items')).json()).data.rows
    for (const row of rows.slice(0, 3)) {
      for (let i = 0; i < 5; i++) {
        assert.equal((await a.request.get(base + '/api/items/' + row.id)).status(), 200)
      }
    }
    for (let i = 0; i < 4; i++) {
      assert.equal((await a.request.get(base + '/api/items/99999999')).status(), 404)
      assert.equal((await a.request.get(base + '/api/items/hot')).status(), 200)
    }
    await click(a, '刷新统计')
    await waitText(panel, '共 19 次读取')
    await waitText(panel, '共 4 次读取')
    await waitText(panel, '78.9%')
    await waitText(panel, '75.0%')
    if (process.env.CT_SHOTS === '1') await a.locator('.toast').waitFor({ state: 'hidden' })
    for (const width of [320, 390, 1280]) {
      await a.setViewportSize({ width, height: 900 })
      await checkWidth(a)
      if (process.env.CT_SHOTS === '1') {
        await a.evaluate(() => window.scrollTo(0, 0))
        await a.screenshot({ path: 'tmp/cache-' + width + '.png', fullPage: true })
      }
    }
    await a.setViewportSize({ width: 390, height: 900 })
    await panel.locator('summary').click()
    await waitText(panel, '卖家状态仍会单独检查')
    const updated = a.waitForResponse('**/api/admin/cache')
    await click(a, '刷新统计')
    assert.equal((await updated).status(), 200)
    await waitText(panel, '共 19 次读取')
    console.log('PASS cache panel, empty state, observed counts and 320/390/1280px')
    await click(a, '运营看板')
    await a.getByLabel('起始日期').fill('2025-10-01')
    await a.getByLabel('结束日期').fill('2025-10-05')
    await click(a, '查询统计')
    await waitText(a, '5 天汇总')
    const download = a.waitForEvent('download')
    await click(a, '导出 CSV')
    assert.equal((await download).suggestedFilename(), 'campus-2025-10-01.csv')
    await checkWidth(a)
    await s.locator('.account').click()
    const photo = Buffer.from(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
      'base64',
    )
    await s
      .locator('input[type=file]')
      .setInputFiles({ name: 'test.png', mimeType: 'image/png', buffer: photo })
    await waitText(s, '头像已更新')
    await click(s, '关闭')
    await click(s, '发布闲置')
    await s.getByLabel('商品名称').fill('演示台灯')
    await s.getByLabel('面交地点').fill('东门')
    await s.getByLabel('商品描述').fill('先付定金')
    await s.getByLabel('售价（元）').fill('10')
    await click(s, '确认发布')
    await waitText(s, '发布成功')
    await click(a, '风险复核')
    await waitText(a, '疑似站外收款')
    await click(a, '人工复核')
    await waitText(a, '先付定金')
    assert.deepEqual(errors, [])
    console.log('PASS search, batch, audit, checks, date range, CSV, avatar and moderation')
  } finally {
    await browser.close()
  }
}
main().catch((e) => {
  console.error(e, errors)
  process.exitCode = 1
})
