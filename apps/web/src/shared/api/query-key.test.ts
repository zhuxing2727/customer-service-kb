import { describe, expect, it } from 'vitest';
import { tenantKey } from './query-key';
describe('tenant query keys', () => {
 it('isolates identical resources across tenants', () => { expect(tenantKey('1','documents')).not.toEqual(tenantKey('2','documents')); });
 it.each(['0','01','1e3','-1','18446744073709551616'])('rejects invalid tenant %s', id => { expect(() => tenantKey(id,'documents')).toThrow('INVALID_TENANT_ID'); });
});
