// 对当前受邀站做只读测速。不会打印邀请、令牌或隧道地址。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')
const links = require('../tmp/share/links.json')
const cdn = 'https://cdn.jsdelivr.net/'
async function measure(browser, mode) {
  const page = await browser.newPage({ viewport: { width:390, height:844 } })
  const url = mode === 'lan' ? links.lan : links.public
  const origin = new URL(url).origin
  page.setDefaultTimeout(60000)
  const assets = []
  let external = 0
  let leak = false
  let apiMs = 0
  page.on('request', r => {
    if (r.url().startsWith(cdn)) {
      const h=r.headers()
      if (h.authorization || h['x-invite'] || r.url().includes(url.split('#')[1])) leak = true
    }
  })
  page.on('response', r => {
    const u = new URL(r.url())
    if (u.pathname.startsWith('/api/') && u.origin !== origin) leak = true
    if (u.pathname === '/api/items') apiMs = Math.round(r.request().timing().responseStart)
    if (r.url().startsWith(cdn) && r.ok()) external++
    if (/\/index-.*\.js$/.test(u.pathname)) assets.push([u.hostname,r.status(),r.headers()['cache-control']])
  })
  if (mode === 'fallback') await page.route(cdn+'**', route => route.abort())
  const start = Date.now()
  await page.goto(url,{ waitUntil:'domcontentloaded' })
  const card=page.locator('.product').first()
  await card.waitFor()
  const visible = Date.now()-start
  await card.locator('img').evaluate(img=>img.decode())
  const painted = Date.now()-start
  const entry=await page.evaluate(()=>performance.getEntriesByType('resource')
    .find(e=>/\/index-.*\.js$/.test(e.name))?.duration)
  console.log(mode,{visible, painted, apiMs, entryMs: Math.round(entry), external, assets: assets.map(([host,status,headers])=>[host==='cdn.jsdelivr.net'?'CDN':'origin',status,headers])})
  assert(!leak)
  if(mode==='cdn') {
    assert(external >= 3 && assets.some(a => a[0] === 'cdn.jsdelivr.net' && a[1]===200))
    const again = Date.now()
    await page.reload({waitUntil:'domcontentloaded'})
    await card.waitFor()
    console.log('repeatMs',Date.now()-again)
  } else {
    assert(assets.some(a=>a[0]===new URL(url).hostname && a[2]?.includes('immutable')))
    if(mode==='fallback')assert(page.url().endsWith('?local=1'))
  }
  await page.close()
}
async function main(){
  const browser=await chromium.launch({channel:process.env.CT_BROWSER||'msedge',headless:true})
  try {
    for(const mode of ['lan','cdn','fallback']) await measure(browser,mode)
  } finally { await browser.close() }
}
main().catch(e=>{ console.error(e.name,e.message.split('\n')[0].replace(/https?:\S+/g,'(site)'));process.exitCode=1 })
