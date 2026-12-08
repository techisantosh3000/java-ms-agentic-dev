/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react()],
  // The same port as the container, so one redirect URI covers both; /bff is proxied as nginx does.
  server: { port: 8087, strictPort: true, proxy: { '/bff': 'http://localhost:8086' } },
  test: { environment: 'jsdom', globals: true },
});
