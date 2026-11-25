export function getApiBaseUrl(): string {
  // LocalHub plugin patch (2026-04-29): respect vite's BASE_URL so that
  // axios calls work behind LocalHub's reverse proxy. Without this · axios
  // hits `/api/v1/...` at LocalHub root · gets 404 "Cannot POST".
  // Strip trailing slash so axios doesn't produce a double slash.
  const base = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '');
  return base;
}
