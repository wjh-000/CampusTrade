// 仅在当前分享专用内存库创建两个临时账号，验证受邀访问与跨设备订单。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')
const links = require('../tmp/share/links.json')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')
const { randomBytes } = require('node:crypto')
const button = (p, name) => p.getByRole('button', { name, exact: true })
const title = '联调教材' + randomBytes(3).toString('hex')
async function join(browser, url, width) {
  const page = await browser.newPage({ viewport: { width, height: 844 } })
  page.setDefaultTimeout(90000)
  const base = new URL(url).origin
  assert.equal((await page.request.get(base + '/api/config')).status(), 403)
  await page.goto(url, { waitUntil: "domcontentloaded", timeout: 90000 })
  await page.locator('.account').click()
  await button(page, '没有账号？立即注册').click()
  await page.getByLabel('账号', { exact: true }).fill('ct' + randomBytes(5).toString('hex'))
  await page.getByLabel('密码', { exact: true }).fill(randomBytes(14).toString('hex'))
  await page.getByLabel('昵称').fill('联调同学')
  await page.getByLabel('学校或校区').fill('演示校区')
  await button(page, '注册并登录').click()
  await page.locator('nav .account i').waitFor()
  assert.equal((await page.request.get(base + '/api/admin/users')).status(), 403)
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
  return page
}
async function test() {
  const browser = await chromium.launch({ channel: 'msedge', headless: true })
  try {
    const invite = await browser.newPage()
    await invite.goto(pathToFileURL(resolve(__dirname, '../tmp/share/index.html')).href)
    for (const id of process.argv.includes('--public') ? ['lan', 'public'] : ['lan']) {
      const card = invite.locator('#' + id)
      await card.locator('a').waitFor()
      assert(await card.locator('a').getAttribute('href') === links[id])
      if (await card.locator('img').count()) {
        await card.locator('img').evaluate(img => img.decode())
      }
    }
    await invite.close()
    console.log('PASS live invitation page')
    const s = await join(browser, links.lan, 1250)
    await button(s, '发布闲置').click()
    await s.getByLabel('商品名称').fill(title)
    await s.getByLabel('售价（元）').fill('56')
    await s.getByLabel('面交地点').fill('图书馆')
    await s.getByLabel('商品描述').fill('临时模拟订单，请勿购买')
    await button(s, '确认发布').click()
    await s.getByText(title).first().waitFor()
    const b = await join(browser, process.argv.includes('--public') ? links.public : links.lan, 390)
    await b.locator('.product').filter({ hasText: title }).click()
    await b.getByRole('button', { name: /确认下单/ }).click()
    await b.getByText('待接单').first().waitFor()
    await button(s, '订单').click()
    await button(s, '我卖出的').click()
    await button(s, '接单').click()
    await button(s, '确认').click()
    await s.getByText('待面交').first().waitFor()
    console.log('PASS invitation, admin rejection, 1250px seller, 390px buyer, reserve and accept')
  } finally {
    await browser.close()
  }
}
test().catch(e => { console.error(e.message.replace(/#[a-f0-9]{48}/g, '#hidden')); process.exitCode = 1 })
