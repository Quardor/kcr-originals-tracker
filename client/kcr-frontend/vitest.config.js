import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vitest/config';

// Tests live next to the app src, so `@repo` resolves to the local tree.
// No KCR_FE_SRC / react aliases needed: a single React copy comes from this
// package's own node_modules.
const srcPath = fileURLToPath(new URL('./src', import.meta.url));

export default defineConfig({
  resolve: {
    alias: [{ find: /^@repo\/(.*)$/, replacement: `${srcPath}/$1` }],
    dedupe: ['react', 'react-dom'],
  },
  test: {
    environment: 'jsdom',
    globals: true,
    fileParallelism: false,
    server: {
      deps: {
        // keep testing-library inside the Vite pipeline so its bare `react` /
        // `react-dom` imports also resolve through the same single copy
        inline: ['@testing-library/react', '@testing-library/dom'],
      },
    },
  },
  esbuild: {
    jsx: 'automatic',
  },
});
