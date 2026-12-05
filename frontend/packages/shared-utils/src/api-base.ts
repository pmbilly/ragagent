export function getApiBaseUrl(): string {
  // Respect Vite's BASE_URL so axios calls work behind LocalHub's reverse proxy;
  // otherwise requests hit `/api/v1/...` at the LocalHub root and return 404 "Cannot POST".
  // Strip trailing slash so axios doesn't produce a double slash.
  const base = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '');
  return base;
}
