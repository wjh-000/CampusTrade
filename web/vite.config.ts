import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: './',
  build: { assetsInlineLimit: 0 },
  plugins: [vue()],
  server: {
    proxy: {
      '/ws': { target: 'ws://127.0.0.1:18081', ws: true },
      '/api': 'http://127.0.0.1:18081',
      '/docs': 'http://127.0.0.1:18081',
      '/swagger-ui': 'http://127.0.0.1:18081',
      '/v3': 'http://127.0.0.1:18081',
    },
  },
})
