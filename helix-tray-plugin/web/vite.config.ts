/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/// <reference types="vitest/config" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

// Served by the plugin's static path at /pentaho/content/helix-tray/resources/web/. In dev, /pentaho is proxied to
// a Pentaho Server (HELIX_SERVER, default http://localhost:8080): sign in at http://localhost:5174/pentaho/Login first.
const server = process.env.HELIX_SERVER ?? 'http://localhost:8080';

export default defineConfig({
  base: '/pentaho/content/helix-tray/resources/web/',
  plugins: [react(), tailwindcss()],
  resolve: {
    // @helix/ui and @helix/diagram are linked from helix-console/packages as source: they must use this app's single React.
    dedupe: ['react', 'react-dom', 'zustand', 'lucide-react', '@tanstack/react-query', '@xyflow/react'],
  },
  server: {
    port: 5174,
    proxy: { '^/pentaho/(?!content/helix-tray/resources/web(/|$))': { target: server, changeOrigin: false } },
  },
  build: { outDir: 'dist', emptyOutDir: true, sourcemap: true },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    css: false,
    server: { deps: { inline: [/@helix\//, /helix-console/] } },
  },
});
