import { fileURLToPath } from 'node:url';
import { existsSync, readFileSync, statSync } from 'node:fs';
import tailwindcss from '@tailwindcss/vite';
import { defineConfig } from 'vite';

const pkg = JSON.parse(readFileSync(new URL('./package.json', import.meta.url), 'utf8'));
const version = pkg.version;

const repository = 'https://github.com/Aswin-Hariram/Focus-task-tracker';
const releaseBaseUrl = `${repository}/releases/download/v${version}`;

const packages = {
  mac: { filename: `Focus-${version}.dmg`, size: '153 MB' },
  windows: { filename: `Focus-${version}-windows-x64.exe`, size: '320 MB' },
  linux: { filename: `Focus-${version}-linux-x64.zip`, size: '269 MB' },
};

function formatFileSize(bytes) {
  const mb = bytes / (1024 * 1024);
  return mb >= 100 ? `${Math.round(mb)} MB` : `${mb.toFixed(1)} MB`;
}

const downloads = Object.fromEntries(Object.entries(packages).map(([platform, pkgInfo]) => {
  const fileUrl = new URL(`./public/downloads/${pkgInfo.filename}`, import.meta.url);
  const size = existsSync(fileUrl) ? formatFileSize(statSync(fileUrl).size) : pkgInfo.size;
  return [
    platform,
    {
      href: `${releaseBaseUrl}/${pkgInfo.filename}`,
      size,
      filename: pkgInfo.filename,
    },
  ];
}));

export default defineConfig({
  base: './',
  plugins: [tailwindcss()],
  build: {
    rollupOptions: {
      input: {
        download: fileURLToPath(new URL('./index.html', import.meta.url)),
        admin: fileURLToPath(new URL('./admin/index.html', import.meta.url)),
      },
    },
  },
  resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
  define: {
    __FOCUS_DOWNLOADS__: JSON.stringify(downloads),
    __FOCUS_VERSION__: JSON.stringify(version),
  },
});
