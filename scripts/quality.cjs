// 只由 qa.py 在全新本地演示库执行。故障模拟均限定在独立浏览器页面。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')
const port = Number(process.argv[2])
assert(Number.isInteger(port) && port > 0 && port < 65536)
const base = 'http://127.0.0.1:' + port
const button = (page, name) => page.getByRole('button', { name, exact: true })
const error = { status: 500, json: { code: 'INTERNAL', message: '本地模拟失败', data: null } }
const errors = []
const failed = []
const sample = { username: 'qa_student', password: 'Campus@123', nickname: '同学', campus: '东校区' }

async function main() {
  const browser = await chromium.launch({ channel: process.env.CT_BROWSER || 'msedge' })
  const client = await browser.newContext({ baseURL: base })
  async function test(name, run, width = 390) {
    const page = await browser.newPage({ viewport: { width, height: 850 } })
    page.setDefaultTimeout(4500)
    page.on('pageerror', e => errors.push(name + ': ' + e.message))
    try {
      await run(page)
      console.log('PASS', name)
    } catch (e) {
      failed.push(name)
      console.log('FAIL', name, e.message.slice(0, 260))
    } finally {
      await page.close()
    }
  }
  async function login(username) {
    const res = await client.request.post('/api/auth/login', { data: { username, password: sample.password } })
    assert.equal(res.status(), 200)
    return { Authorization: 'Bearer ' + (await res.json()).data.token }
  }
  async function market(p) {
    await p.goto(base)
    await p.locator('.product').first().waitFor()
  }
  async function shot(p, name) {
    if (process.env.CT_SHOTS === '1') await p.screenshot({ path: 'tmp/qa-' + name + '.png' })
  }
  try {
    const config = await client.request.get('/api/config')
    assert.equal((await config.json()).data.demo, true, '需要全新演示库')
    await test('expired session -> guest catalog and login', async p => {
      const headers = await login('buyer')
      const r = await client.request.post('/api/me/logout', { headers })
      assert.equal(r.status(), 200)
      await p.addInitScript(token => sessionStorage.setItem('ct-token', token), headers.Authorization.slice(7))
      await p.goto(base)
      await p.waitForFunction(() => !sessionStorage.getItem('ct-token'))
      await p.locator('.product').first().waitFor()
      await p.locator('.account').click()
      await button(p, '买家').click()
      await p.locator('.account i').waitFor()
    })
    await test('registration committed, automatic login offline', async p => {
      let posts = 0
      p.on('request', req => { if (req.url().endsWith('/auth/register')) posts++ })
      await p.route('**/api/auth/login', r => r.abort(), { times: 1 })
      await market(p)
      await p.locator('.account').click()
      await button(p, '没有账号？立即注册').click()
      const fields = p.locator('dialog form input')
      for (const [i, v] of Object.values(sample).entries()) await fields.nth(i).fill(v)
      await button(p, '注册并登录').click()
      await p.locator('dialog .alert').waitFor()
      assert.match(await p.locator('dialog .alert').innerText(), /注册成功/)
      assert.equal(await fields.first().inputValue(), sample.username)
      await fields.nth(1).fill(sample.password)
      await button(p.locator('dialog'), '登录').click()
      await p.locator('.account i').waitFor()
      assert.equal(posts, 1)
    })
    await test('public reads retry once, registration is never replayed', async p => {
      let configCalls = 0
      let writes = 0
      await p.route('**/api/config', route => ++configCalls === 1
        ? route.fulfill({ status: 503 }) : route.continue())
      await p.route('**/api/auth/register', route => {
        writes++
        return route.fulfill({ status: 503 })
      })
      await market(p)
      await p.locator('.account').click()
      await button(p, '买家').waitFor()
      assert.equal(configCalls, 2)
      await button(p, '没有账号？立即注册').click()
      const fields = p.locator('dialog form input')
      for (const [i, v] of Object.values(sample).entries()) await fields.nth(i).fill(v)
      await button(p, '注册并登录').click()
      await p.locator('dialog .alert').waitFor()
      assert.match(await p.locator('dialog .alert').innerText(), /未收到确认/)
      assert.equal(writes, 1)
      assert.ok(await button(p, '注册并登录').isVisible())
    })
    await test('retry preserves category', async p => {
      await market(p)
      await p.route('**/api/items?*', r => r.fulfill(error), { times: 1 })
      await button(p, '数码电子').click()
      const next = p.waitForRequest('**/api/items?*')
      await button(p, '重试').click()
      assert.equal(new URL((await next).url()).searchParams.get('category'), 'DIGITAL')
      await p.locator('.product').first().waitFor()
    }, 1280)
    await test('retry preserves requested page', async p => {
      await market(p)
      await p.route('**/api/items?*', r => r.fulfill(error), { times: 1 })
      await button(p, '下一页').click()
      await button(p, '重试').waitFor()
      const next = p.waitForRequest('**/api/items?*')
      await button(p, '重试').click()
      assert.equal(new URL((await next).url()).searchParams.get('page'), '2')
      await button(p, '上一页').waitFor()
    })
    await test('reversed price range preserves results', async p => {
      await market(p)
      await button(p, '筛选').click()
      const count = await p.locator('.product').count()
      let reads = 0
      p.on('request', req => { if (req.url().includes('/api/items?')) reads++ })
      await p.getByLabel('最低价').fill('300')
      await p.getByLabel('最高价').fill('200')
      await button(p, '应用筛选').click()
      await p.getByText(/最低价不能高于最高价/).first().waitFor()
      await p.locator('#price-error').scrollIntoViewIfNeeded()
      await shot(p, 'filters')
      assert.equal(await p.locator('html').evaluate(el => el.scrollWidth - el.clientWidth), 0)
      assert.equal(reads, 0)
      assert.equal(await p.locator('.product').count(), count)
      await p.getByLabel('最低价').fill('0')
      await button(p, '应用筛选').click()
      await p.locator('.product').first().waitFor()
      assert.equal(reads, 1)
    })
    await test('account boundaries and messages', async () => {
      for (const [key, value, hint] of [
        ['username', 'xy', /账号/], ['nickname', '  ', /昵称/], ['campus', '　', /校区/],
        ['password', '短密码', /密码/], ['password', '长'.repeat(25), /72/],
      ]) {
        const res = await client.request.post('/api/auth/register', { data: { ...sample, [key]: value } })
        assert.equal(res.status(), 400)
        assert.match((await res.json()).message, hint)
      }
    })
    await test('UTF-8 password limit on login', async () => {
      const r = await client.request.post('/api/auth/login', { data: { username: 'seller', password: '长'.repeat(25) } })
      console.log('login limit HTTP', r.status())
      assert.equal(r.status(), 400)
      assert.match((await r.json()).message, /72/)
    })
    const data = { title: 'W'.repeat(64), location: 'L'.repeat(48), description: 'Z'.repeat(600),
      category: 'DIGITAL', quality: 'GOOD', price: 9999999.99, stock: 9999, cover: '0' }
    const item = await client.request.post('/api/items', { headers: await login('seller'), data })
    assert.equal(item.status(), 200)
    for (const width of [320, 390, 1280]) {
      await test('layout ' + width, async p => {
        await market(p)
        const card = p.locator('.product').filter({ hasText: data.title })
        await card.waitFor()
        await shot(p, 'home-' + width)
        const measure = el => el.scrollWidth - el.clientWidth
        const overflow = [await p.locator('html').evaluate(measure), await card.evaluate(measure)]
        await card.click()
        const detail = p.locator('dialog .detail')
        await detail.waitFor()
        await shot(p, 'detail-' + width)
        overflow.push(await p.locator('dialog').evaluate(measure), await detail.evaluate(measure))
        console.log('horizontal overflow px (page,card,dialog,detail)', width, overflow)
        assert.ok(overflow.every(v => v <= 1))
        await p.keyboard.press('Escape')
        await detail.waitFor({ state: 'hidden' })
      }, width)
    }
    await test('detail visible before slow seller response', async p => {
      await market(p)
      await p.locator('.account').click()
      await button(p, '买家').click()
      await p.locator('.account i').waitFor()
      let sent = false
      await p.route('**/api/community/sellers/*', async route => {
        await new Promise(resolve => setTimeout(resolve, 1200))
        sent = true
        await route.continue()
      })
      const start = Date.now()
      await p.locator('.product').filter({ hasText: data.title }).click()
      await p.locator('dialog .detail').waitFor()
      console.log('click to detail ms (1200ms seller delay)', Date.now() - start)
      const early = !sent
      await button(p, '关注卖家').waitFor()
      assert.ok(early, '详情等待了卖家名片')
    })
    await test('seller profile from previous item is ignored', async p => {
      await market(p)
      await p.locator('.account').click()
      await button(p, '买家').click()
      await p.locator('.account i').waitFor()
      const first = p.locator('.product').filter({ hasText: data.title })
      let unblock
      const blocked = new Promise(resolve => { unblock = resolve })
      const marker = '已关闭页面的名片'
      let index = 0
      await p.route('**/api/community/sellers/*', async route => {
        if (++index > 1) return route.continue()
        const reply = await route.fetch()
        const json = await reply.json()
        json.data.nickname = marker
        await blocked
        await route.fulfill({ response: reply, json })
      })
      try {
        await first.click()
        await p.locator('dialog .detail').waitFor()
        await p.keyboard.press('Escape')
        await p.locator('.product').nth(1).click()
        await button(p, '关注卖家').waitFor()
        const late = p.waitForResponse('**/api/community/sellers/*')
        unblock()
        await (await late).finished()
        await p.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
        assert.doesNotMatch(await p.locator('dialog').innerText(), new RegExp(marker))
      } finally {
        unblock()
      }
    })
    assert.deepEqual(errors, [], 'unhandled browser errors: ' + JSON.stringify(errors))
    assert.deepEqual(failed, [])
  } finally {
    await browser.close()
  }
}
main().catch(e => { console.error(e.message); process.exitCode = 1 })
