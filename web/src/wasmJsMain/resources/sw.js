/*
 * Service Worker：网络优先的离线壳（在线永远拿新产物）、`notificationclick` 拉起窗口、换代清旧缓存。
 * 不缓存 `/api/…`，不碰跨域请求；只在安全上下文里跑。
 */

// Cache Storage 在同源下共享。根部署沿用旧名，子路径按注册范围独立换代。
const SCOPE = self.registration?.scope ? new URL(self.registration.scope).pathname : '/';
const PREFIX = SCOPE === '/' ? 'xjtu-toolbox-shell-v' : 'xjtu-toolbox-shell:' + SCOPE + ':v';
const VERSION = 1;
const CACHE_NAME = PREFIX + VERSION;

function isOlderShell(key) {
  if (!key.startsWith(PREFIX)) return false;
  const suffix = key.slice(PREFIX.length);
  return /^(0|[1-9]\d*)$/.test(suffix) && Number(suffix) < VERSION;
}

/** 首屏静态资源。升级时先完整缓存，下载失败让旧 worker 继续提供离线访问。 */
const SHELL = [
  './',
  'index.html',
  'styles.css',
  'boot.js',
  'toolbox-web.js',
  'canvas-crisp.js',
  'pwa.js',
  'manifest.webmanifest',
];

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE_NAME);
    // addAll 整批成功才提交；不要在安装失败时激活空的子路径缓存或污染当前版本。
    await cache.addAll(SHELL);
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter(isOlderShell).map((key) => caches.delete(key)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (event) => {
  const request = event.request;
  if (request.method !== 'GET') return;
  let url;
  try {
    url = new URL(request.url);
  } catch (e) {
    return;
  }
  if (url.origin !== self.location.origin) return;
  if (!url.pathname.startsWith(SCOPE) || url.pathname.startsWith(SCOPE + 'api/')) return;

  event.respondWith((async () => {
    try {
      const response = await fetch(request);
      if (response && response.ok && response.type === 'basic') {
        const copy = response.clone();
        caches.open(CACHE_NAME).then((cache) => cache.put(request, copy)).catch(() => {});
      }
      return response;
    } catch (error) {
      const cache = await caches.open(CACHE_NAME);
      const cached = await cache.match(request);
      if (cached) return cached;
      if (request.mode === 'navigate') {
        const shell = await cache.match('index.html');
        if (shell) return shell;
      }
      throw error;
    }
  })());
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  event.waitUntil((async () => {
    const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const client of windows) {
      if ('focus' in client) {
        await client.focus();
        return;
      }
    }
    if (self.clients.openWindow) {
      await self.clients.openWindow('./');
    }
  })());
});
