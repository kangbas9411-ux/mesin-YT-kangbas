const CORS_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type, Authorization, Accept',
  'Access-Control-Expose-Headers': 'Content-Type, Content-Length',
  'X-Kangbas-Proxy': '1'
};

const ALLOWED_POST_SUFFIXES = ['kie.ai', 'sunoapi.org'];

function isPrivateOrDisallowedHost(hostname) {
  const h = String(hostname || '').toLowerCase().trim();
  if (!h || h === 'localhost' || h === '0.0.0.0' || h === '::1' || h === '[::1]') return true;
  if (h.endsWith('.local') || h.endsWith('.internal') || h.endsWith('.localhost')) return true;
  // Block raw IPv4 addresses (including private, loopback, link-local, metadata)
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(h)) return true;
  // Block IPv6 literals
  if (h.includes(':') || h.startsWith('[')) return true;
  return false;
}

function hostMatchesSuffix(hostname, suffixes) {
  const h = String(hostname || '').toLowerCase();
  return suffixes.some(s => h === s || h.endsWith('.' + s));
}

export async function onRequestOptions() {
  return new Response(null, { status: 204, headers: CORS_HEADERS });
}

export async function onRequest(context) {
  const { request } = context;
  if (request.method === 'OPTIONS') {
    return new Response(null, { status: 204, headers: CORS_HEADERS });
  }
  if (request.method !== 'GET' && request.method !== 'POST') {
    return new Response(JSON.stringify({ error: 'Method not allowed' }), {
      status: 405,
      headers: { ...CORS_HEADERS, 'Content-Type': 'application/json' }
    });
  }

  try {
    const reqUrl = new URL(request.url);
    const targetParam = reqUrl.searchParams.get('url');
    if (!targetParam) {
      return new Response(JSON.stringify({ error: 'Missing url parameter' }), {
        status: 400,
        headers: { ...CORS_HEADERS, 'Content-Type': 'application/json' }
      });
    }

    let targetUrl;
    try {
      targetUrl = new URL(targetParam);
    } catch {
      return new Response(JSON.stringify({ error: 'Invalid URL' }), {
        status: 400,
        headers: { ...CORS_HEADERS, 'Content-Type': 'application/json' }
      });
    }

    if (targetUrl.protocol !== 'https:' || isPrivateOrDisallowedHost(targetUrl.hostname)) {
      return new Response(JSON.stringify({ error: 'Blocked URL protocol or host' }), {
        status: 403,
        headers: { ...CORS_HEADERS, 'Content-Type': 'application/json' }
      });
    }

    if (request.method === 'POST' && !hostMatchesSuffix(targetUrl.hostname, ALLOWED_POST_SUFFIXES)) {
      return new Response(JSON.stringify({ error: 'POST host not allowed' }), {
        status: 403,
        headers: { ...CORS_HEADERS, 'Content-Type': 'application/json' }
      });
    }

    const fwdHeaders = new Headers();
    const auth = request.headers.get('Authorization');
    const ctype = request.headers.get('Content-Type');
    const accept = request.headers.get('Accept');
    if (auth) fwdHeaders.set('Authorization', auth);
    if (ctype) fwdHeaders.set('Content-Type', ctype);
    if (accept) fwdHeaders.set('Accept', accept);
    fwdHeaders.set('User-Agent', 'Mozilla/5.0 (compatible; MesinYTKangbas/1.0)');

    const init = {
      method: request.method,
      headers: fwdHeaders,
      redirect: 'follow'
    };
    if (request.method === 'POST') {
      init.body = await request.arrayBuffer();
    }

    const upstream = await fetch(targetUrl.toString(), init);
    const respHeaders = new Headers(CORS_HEADERS);
    const upType = upstream.headers.get('Content-Type');
    const upLen = upstream.headers.get('Content-Length');
    if (upType) respHeaders.set('Content-Type', upType);
    if (upLen) respHeaders.set('Content-Length', upLen);
    respHeaders.set('Cache-Control', request.method === 'GET' ? 'public, max-age=300' : 'no-store');

    return new Response(upstream.body, {
      status: upstream.status,
      headers: respHeaders
    });
  } catch (err) {
    return new Response(JSON.stringify({ error: err?.message || 'Proxy error' }), {
      status: 502,
      headers: { ...CORS_HEADERS, 'Content-Type': 'application/json' }
    });
  }
}
