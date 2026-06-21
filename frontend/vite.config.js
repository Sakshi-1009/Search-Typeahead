import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 3000,
    // Dev-server proxy: when running `npm run dev` (without Docker),
    // Vite forwards these paths to the Spring Boot backend on port 8080.
    // This means VITE_API_BASE_URL can be left empty (same-origin) in
    // both dev and Docker environments, and the connection always works.
    proxy: {
      '/suggest': { target: 'http://localhost:8080', changeOrigin: true },
      '/search': { target: 'http://localhost:8080', changeOrigin: true },
      '/trending': { target: 'http://localhost:8080', changeOrigin: true },
      '/cache': { target: 'http://localhost:8080', changeOrigin: true },
      '/stats': { target: 'http://localhost:8080', changeOrigin: true },
    },
  },
})
