import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

// Builds into the Go server's embed folder (DESIGN.md §2). `pnpm dev` proxies the API to a local server.
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: '../server/webdist',
    emptyOutDir: false,
    assetsDir: 'assets',
    target: 'es2022',
    sourcemap: false,
  },
  worker: { format: 'es' },
  server: {
    fs: { allow: ['..'] },
    proxy: { '/v1': 'http://127.0.0.1:8484' },
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
    testTimeout: 30000,
  },
})
