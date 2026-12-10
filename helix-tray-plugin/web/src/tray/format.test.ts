import { describe, expect, it } from 'vitest';
import { carteStatusUrl } from './format';

describe("a worker's Carte status page", () => {
  it('is /kettle/status/ under the advertised address', () => {
    expect(carteStatusUrl('https://worker-01.internal:8081')).toBe('https://worker-01.internal:8081/kettle/status/');
    expect(carteStatusUrl('http://10.0.0.5:8181/')).toBe('http://10.0.0.5:8181/kettle/status/');
    expect(carteStatusUrl('http://gw.corp/carte-7/')).toBe('http://gw.corp/carte-7/kettle/status/');
  });

  it('never carries credentials, a query or a fragment from the address', () => {
    expect(carteStatusUrl('http://cluster:secret@w1:8081/?x=1#y')).toBe('http://w1:8081/kettle/status/');
  });

  it('is not offered for addresses that are not http(s)', () => {
    for (const bad of ['javascript:alert(1)', 'file:///etc/passwd', 'ftp://w1/', 'worker-01:8081', '', null, undefined]) {
      expect(carteStatusUrl(bad)).toBeNull();
    }
  });
});
