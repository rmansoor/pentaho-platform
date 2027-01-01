/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/// <reference types="vitest/config" />
import { defineConfig, type Plugin } from 'vite';
import { configDefaults } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { precompileMessages } from './quality/precompile-messages';

// Served by pentaho-war at /pentaho/console/. In dev, everything else under /pentaho (REST API,
// plugins, the login page) is proxied to a Pentaho Server, so signing in at
// http://localhost:5173/pentaho/Login gives the console a same-origin session, as in production.
// Point it at another server with HELIX_SERVER=http://localhost:8090.
const server = process.env.HELIX_SERVER ?? 'http://localhost:8080';

/**
 * CWBA-1487 (white label): the server's brand.css, linked after the bundle's styles so the brand's --hx-* tokens win.
 * A stylesheet in the head holds the first paint, so a reload never shows Helix's colours first. It is empty while
 * there is no brand. src/shell/brand.ts adds the brand's hash to it.
 */
function brandStylesheet(): Plugin {
  const href = `${process.env.VITE_API_ROOT ?? '/pentaho/api'}/helix/brand.css`;
  return {
    name: 'helix:brand-css',
    transformIndexHtml: {
      order: 'post',
      handler: () => [{ tag: 'link', attrs: { rel: 'stylesheet', id: 'helix-brand-css', href }, injectTo: 'head' }],
    },
  };
}

export default defineConfig(({ command }) => ({
  base: '/pentaho/console/',
  // CWBA-597: messages are parsed at build time (quality/precompile-messages.ts), so the build ships no ICU parser
  plugins: [react(), tailwindcss(), precompileMessages(), brandStylesheet()],
  resolve: {
    alias:
      command === 'build'
        ? [{ find: /^@formatjs\/icu-messageformat-parser$/, replacement: '@formatjs/icu-messageformat-parser/no-parser.js' }]
        : [],
  },
  server: {
    port: 5173,
    proxy: {
      '^/pentaho/(?!console(/|$))': { target: server, changeOrigin: false },
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: true,
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    // e2e/, e2e-sso/ and e2e-suite/ hold the Playwright live checks (npm run e2e, e2e:sso, e2e:suite).
    exclude: [...configDefaults.exclude, 'e2e/**', 'e2e-sso/**', 'e2e-suite/**'],
    css: false,
    // with findBy… waiting up to 3 s (src/test/setup.ts), a test that waits for several pages needs more than 5 s on a
    // busy machine (CWBA-846)
    testTimeout: 15000,
    // Schedule and blockout tests expect wall-clock times in one zone; without this they pass only
    // on machines set to US Eastern time (CI runs in UTC).
    env: { TZ: 'America/New_York' },
  },
}));
