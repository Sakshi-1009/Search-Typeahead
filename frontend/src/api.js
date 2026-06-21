// Empty string = same-origin requests.
// - In Docker: Nginx proxies /suggest, /search, /trending, /cache, /stats
//   to the backend container (see frontend/nginx.conf).
// - In local dev (npm run dev): Vite's proxy does the same (see vite.config.js).
// - If VITE_API_BASE_URL is explicitly set (e.g. to a remote host), use that.
const API_BASE = import.meta.env.VITE_API_BASE_URL || ''

async function handleResponse(res) {
  if (!res.ok) {
    let message = `Request failed (${res.status})`
    try {
      const body = await res.json()
      message = body.message || body.error || message
    } catch {
      // ignore parse failure, use default message
    }
    throw new Error(message)
  }
  return res.json()
}

export async function fetchSuggestions(prefix, recencyAware, signal) {
  const params = new URLSearchParams({ q: prefix, recency: String(recencyAware) })
  const res = await fetch(`${API_BASE}/suggest?${params.toString()}`, { signal })
  return handleResponse(res)
}

export async function fetchTrending(limit = 10) {
  const res = await fetch(`${API_BASE}/trending?limit=${limit}`)
  return handleResponse(res)
}

export async function submitSearch(query) {
  const res = await fetch(`${API_BASE}/search`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ query }),
  })
  return handleResponse(res)
}

export async function fetchCacheDebug(prefix, recencyAware) {
  const params = new URLSearchParams({ prefix, recency: String(recencyAware) })
  const res = await fetch(`${API_BASE}/cache/debug?${params.toString()}`)
  return handleResponse(res)
}

export async function fetchBatchStats() {
  const res = await fetch(`${API_BASE}/stats/batch`)
  return handleResponse(res)
}

export async function fetchCacheStats() {
  const res = await fetch(`${API_BASE}/stats/cache`)
  return handleResponse(res)
}
