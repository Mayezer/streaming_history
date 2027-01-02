import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { resolve, extname, sep } from 'node:path';

// Disposable fixture server. Spring HTTP/PostgreSQL tests verify the real backend separately.
const root = resolve('dist');
const policy = "default-src 'self'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'; frame-src https://www.youtube-nocookie.com";
createServer(async (request, response) => {
  response.setHeader('Content-Security-Policy', policy);
  response.setHeader('Cache-Control', 'no-cache, no-store, max-age=0, must-revalidate');
  response.setHeader('X-Content-Type-Options', 'nosniff');
  response.setHeader('X-Frame-Options', 'DENY');
  response.setHeader('Referrer-Policy', 'no-referrer');
  let file;
  try {
    const pathname = new URL(request.url, 'http://127.0.0.1:4173').pathname;
    if (request.method === 'GET' && /^\/api\/frontend\/posters\/(Q[1-9][0-9]{0,14}|[a-f0-9-]{36})$/.test(pathname)) {
      response.setHeader('Content-Type', 'application/json');
      response.end(JSON.stringify({poster: {state: 'UNKNOWN', url: null, sourceUrl: null, author: null,
        license: null, licenseUrl: null, kind: null, fetchedAt: null, attemptedAt: null, enabled: true},
        csrf: {headerName: 'X-CSRF-TOKEN', token: 'fictional-poster-session'}}));
      return;
    }
    if (request.method === 'GET' && pathname.startsWith('/api/frontend/synopses/')) {
      response.setHeader('Content-Type', 'application/json');
      response.end(JSON.stringify({state:'UNKNOWN', text:null, enabled:true, stale:false}));
      return;
    }
    if (request.method === 'GET' && pathname.startsWith('/api/frontend/trailers/')) {
      response.setHeader('Content-Type', 'application/json');
      response.end(JSON.stringify({state:'MISSING',trailer:null}));
      return;
    }
    if (pathname === '/app' || pathname.startsWith('/app/')) file = resolve(root, 'index.html');
    else if (pathname.startsWith('/ui/')) file = resolve(root, decodeURIComponent(pathname.slice(4)));
  } catch { response.writeHead(404).end(); return; }
  if (!file || !file.startsWith(root + sep)) { response.writeHead(404).end(); return; }
  try {
    const bytes = await readFile(file);
    response.setHeader('Content-Type', ({
      '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css',
      '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.txt': 'text/plain; charset=utf-8',
      '.json': 'application/json',
    })[extname(file)] ?? 'application/octet-stream');
    response.end(bytes);
  } catch { response.writeHead(404).end(); }
}).listen(4173, '127.0.0.1', () => { process.send?.({ ready: true }); });
