import { ref, watch } from 'vue'
import { user } from './api'

// 第一帧鉴权，不把登录令牌拼到地址中。刷新信号可以合并，消息正文由受保护的接口读取。
export function useChat() {
  const signal = ref(0)
  const online = ref(false)
  watch(
    () => user.value?.id,
    (id, _, cleanup) => {
      if (!id) return
      let socket: WebSocket
      let retry: number
      let disposed = false
      let delay = 1000
      function connect() {
        const scheme = location.protocol === 'https:' ? 'wss:' : 'ws:'
        socket = new WebSocket(scheme + '//' + location.host + '/ws/chat')
        socket.onopen = () => {
          if (!disposed) socket.send(sessionStorage.getItem('ct-token') || '')
        }
        socket.onmessage = (event) => {
          if (disposed) return
          if (event.data === 'ready') {
            online.value = true
            delay = 1000
          }
          signal.value++
        }
        socket.onclose = () => {
          if (disposed) return
          online.value = false
          retry = window.setTimeout(connect, delay)
          delay = Math.min(30000, delay * 2)
        }
      }
      function visible() {
        if (!document.hidden) signal.value++
      }
      const heartbeat = window.setInterval(() => {
        if (online.value && socket.readyState === WebSocket.OPEN) socket.send('ping')
        else visible()
      }, 20000)
      document.addEventListener('visibilitychange', visible)
      connect()
      cleanup(() => {
        disposed = true
        online.value = false
        clearTimeout(retry)
        clearInterval(heartbeat)
        document.removeEventListener('visibilitychange', visible)
        socket.close()
      })
    },
    { immediate: true },
  )
  return { signal, online }
}
