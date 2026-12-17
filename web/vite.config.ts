import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '/api': 'http://127.0.0.1:18081',
      '/docs': 'http://127.0.0.1:18081',
      '/swagger-ui': 'http://127.0.0.1:18081',
      '/v3': 'http://127.0.0.1:18081',
    },
  },
})
