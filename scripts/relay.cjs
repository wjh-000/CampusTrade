// Tunnelmole 只连接 localhost。回环监听端口始终转到本次已校验的分享服务。
const net = require('node:net')
const path = require('node:path')
const { once } = require('node:events')
// 只把分配的网址交给父进程。不记录请求路径、头或业务内容。
const announce = console.log.bind(console)
console.log = console.info = console.debug = () => {}
const { pathToFileURL } = require('node:url')
async function main() {
  const ip = process.argv[2]
  if (!net.isIPv4(ip)) throw Error('需要当前体验站的 IPv4 地址')
  const root = path.resolve(__dirname,'../tmp/line')
  process.env.USERPROFILE = process.env.HOME = root
  const { tunnelmole } = await import(pathToFileURL(path.join(root,'node_modules/tunnelmole/dist/src/index.js')).href)
  const server = net.createServer(socket => {
    const app = net.connect(18100, ip)
    const close = () => { socket.destroy(); app.destroy() }
    for (const s of [socket,app]) {
      s.on('error',close)
      s.on('close',close)
      s.setTimeout(90000,close)
    }
    socket.pipe(app).pipe(socket)
  })
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  const url = await tunnelmole({ port:server.address().port })
  announce('CampusTrade route',url)
}
main().catch(e=>{ console.error(e.name,e.code);process.exit(1) })
