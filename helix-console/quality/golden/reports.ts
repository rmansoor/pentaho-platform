/*
 * CWBA-51: the reports with golden files, and the formats they're rendered in.
 *
 * PR 1: the six 1.0 reports that matter most. Between them they cover cascading prompts (Product Sales), subreports
 * (Product Sales, Inventory List, Invoice), charts (Product Sales, Top Customers, MRR Review), sparklines (Buyer
 * Report, MRR Review), drill links (Buyer Report, Inventory List) and the new SaaS sample data (MRR Review).
 *
 * `values`: fixed parameter values. Every report is rendered with them, never with a default of "today", so the
 * output doesn't change with the date (quality/golden/README.md).
 *
 * `knownIssues`: bugs the golden keeps on purpose, so their fix shows up as an intended difference. One issue key
 * per note.
 */
export interface GoldenReport {
  id: string;
  path: string;
  values: Record<string, string[]>;
  knownIssues?: { issue: string; note: string }[];
}

export const REPORTS: GoldenReport[] = [
  {
    id: 'product-sales',
    path: '/public/Steel Wheels/Reports/Product Sales.prpt',
    values: { PROD_LINE: ['Classic Cars'], PROD_CODE: ['S10_1949'] },
  },
  {
    id: 'buyer-report',
    path: '/public/Steel Wheels/Reports/Buyer Report (sparkline report).prpt',
    values: {},
  },
  {
    id: 'inventory-list',
    path: '/public/Steel Wheels/Reports/Inventory List (report).prpt',
    values: {},
  },
  {
    id: 'invoice',
    path: '/public/Steel Wheels/Reports/Invoice (report).prpt',
    values: {},
  },
  {
    id: 'top-customers',
    path: '/public/Steel Wheels/Reports/Top Customers (report).prpt',
    values: {},
  },
  {
    id: 'mrr-review',
    path: '/public/Flowboard SaaS/Reports/MRR Review.prpt',
    values: { Year: ['2026'] },
  },
];

/**
 * Every format the server offers for a report (its output-target list on 11.1). Excel 97 (.xls) isn't offered: the
 * server answers "Report validation failed." to table/excel, so it has no golden (README).
 */
export const FORMATS = [
  { id: 'html-page', target: 'table/html;page-mode=page', kind: 'html' },
  { id: 'html-stream', target: 'table/html;page-mode=stream', kind: 'html' },
  { id: 'html-email', target: 'mime-message/text/html', kind: 'mime' },
  { id: 'pdf', target: 'pageable/pdf', kind: 'pdf' },
  { id: 'xlsx', target: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;page-mode=flow', kind: 'excel' },
  { id: 'csv', target: 'table/csv;page-mode=stream', kind: 'text' },
  { id: 'rtf', target: 'table/rtf;page-mode=flow', kind: 'rtf' },
  { id: 'text', target: 'pageable/text', kind: 'text' },
] as const;

export type GoldenFormat = (typeof FORMATS)[number];
