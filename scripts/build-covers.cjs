// 将既有 3 × 4 样例图集编码为 12 个可独立缓存的 WebP 文件。仅更换图集时运行。
const { chromium } = require('playwright-core')
const fs = require('node:fs')
const path = require('node:path')
async function generate() {
  const browser = await chromium.launch({ channel: process.env.CT_BROWSER || 'msedge' })
  try {
    const page = await browser.newPage()
    const input = fs.readFileSync(path.join(__dirname,'fixtures/catalog.png')).toString('base64')
    const parts = await page.evaluate(async data => {
      const img = new Image()
      img.src = 'data:image/png;base64,' + data
      await img.decode()
      const canvas = document.createElement('canvas')
      const w = img.width / 3, h = img.height / 4
      canvas.width = Math.floor(w) - 4
      canvas.height = Math.floor(h) - 4
      const ctx = canvas.getContext('2d')
      return Array.from({ length:12 }, (_, i) => {
        // 与旧 CSS 一致，略去图块边缘间隙。
        ctx.drawImage(img, Math.round(i%3*w)+2, Math.round(Math.floor(i/3)*h)+2,
           canvas.width,canvas.height,0,0,canvas.width,canvas.height)
        return canvas.toDataURL('image/webp',0.84).split(',')[1]
      })
    }, input)
    const dir = path.join(__dirname,'../web/src/presets')
    fs.mkdirSync(dir,{recursive:true})
    parts.forEach((data,i) => fs.writeFileSync(path.join(dir,i+'.webp'),Buffer.from(data,'base64')))
  } finally { await browser.close() }
}
generate().catch(e => { console.error(e); process.exitCode=1 })
