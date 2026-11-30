import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: Object.fromEntries(['/admin/v1', '/v1', '/actuator', '/swagger-ui', '/v3/api-docs']
      .map(path => [path, 'http://127.0.0.1:8080'])),
  },
})
