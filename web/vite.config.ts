import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// npm run dev → http://localhost:5173 (API 는 8080 의 Spring Boot 로 넘긴다)
// npm run build → dist/ (Gradle 빌드가 Spring Boot 의 static/ 으로 복사)
export default defineConfig({
  plugins: [react()],
  build: { chunkSizeWarningLimit: 1500 },
  server: {
    proxy: {
      '/api': 'http://localhost:8080',
      '/webhooks': 'http://localhost:8080',
    },
  },
})
