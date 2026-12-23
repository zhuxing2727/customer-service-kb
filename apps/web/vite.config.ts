import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const apiTarget = process.env.CSKB_API_TARGET ?? 'http://127.0.0.1:18081';
const publicOrigin = process.env.CSKB_PUBLIC_ORIGIN ?? 'http://127.0.0.1:18080';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: {
      '/api': {
        target: apiTarget,
        changeOrigin: true,
        configure(proxy) {
          proxy.on('proxyReq', (request, incoming) => {
            if (!['GET', 'HEAD', 'OPTIONS'].includes(incoming.method ?? 'GET')) {
              request.setHeader('Origin', publicOrigin);
            }
          });
        },
      },
    },
  },
});
