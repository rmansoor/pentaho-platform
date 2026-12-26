import { describe, expect, it } from 'vitest';
import { namePattern, pickMatches, type RepoItem } from './repo';

const file = (path: string) => ({ path, name: path.slice(path.lastIndexOf('/') + 1), folder: false }) as RepoItem;

/** CWBA-1021: the name search behind Go to. */
describe('name search', () => {
  it('asks the case-sensitive tree filter for the text as typed, lower case, Capitalised and in CAPITALS', () => {
    expect(namePattern('sales')).toBe('*sales*|*Sales*|*SALES*');
    expect(namePattern('Q3 Review')).toBe('*Q3 Review*|*q3 review*|*Q3 review*|*Q3 REVIEW*');
  });

  it("leaves out * and |, which mean something to the filter", () => {
    expect(namePattern('a*b|c')).toBe('*a b c*|*A b c*|*A B C*');
  });

  it('keeps names holding the text whatever the case, by name, and caps them', () => {
    const [monthly, lower, , capital] = ['/x/Monthly SALES.prpt', '/y/sales.ktr', '/z/Other.prpt', '/a/Sales.xboard'].map(file);
    const items = [monthly!, lower!, file('/z/Other.prpt'), capital!];
    expect(pickMatches(items, 'sales', 10).items.map((i) => i.name)).toEqual(['Monthly SALES.prpt', 'sales.ktr', 'Sales.xboard']);
    expect(pickMatches(items, 'sales', 10).more).toBe(false);
    const capped = pickMatches(items, 'sales', 2);
    expect(capped.items).toHaveLength(2);
    expect(capped.more).toBe(true);
  });
});
