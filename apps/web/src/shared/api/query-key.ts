/** Keep server-state cache keys scoped to the selected tenant. */
export function tenantKey(tenantId: string, resource: string, ...parts: string[]): readonly string[] {
  if (!/^[1-9][0-9]{0,19}$/.test(tenantId) || BigInt(tenantId) > 18446744073709551615n) throw new Error('INVALID_TENANT_ID');
  return [tenantId, resource, ...parts] as const;
}
