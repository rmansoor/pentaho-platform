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
  /**
   * Figures checked against SQL on the sample data (sql.golden.ts), so a wrong number never becomes the reference.
   * Two or three per report, always including a grand total. `read` takes them from the report's CSV export.
   */
  figures: Figure[];
}

/** Where a figure is in the CSV, as rows of their non-empty cells. */
export type Reader = (rows: string[][]) => number;
export interface Figure {
  what: string;
  db: 'sampledata' | 'saas' | 'healthcare';
  sql: string;
  read: Reader;
  /** Allowed difference: reports round money to whole units or cents. */
  within?: number;
}

/** "$ 7,290.36", "6,450  units", "-$11,108", "16.28 %" → the number. */
export const num = (cell: string) => Number(cell.replace(/[^0-9.-]/g, ''));
/** The `n`th non-empty cell after the first row cell equal to `label`. */
export const after = (label: string, n = 1): Reader => (rows) => {
  for (const row of rows) {
    const i = row.indexOf(label);
    if (i >= 0 && row[i + n] !== undefined) return num(row[i + n]!);
  }
  throw new Error(`No "${label}" with ${n} cells after it in the CSV`);
};
/** The sum of the cells that match `re` (its first group is the number). */
export const sumOf = (re: RegExp): Reader => (rows) => rows.flat().reduce((t, c) => {
  const m = re.exec(c);
  return m ? t + num(m[1]!) : t;
}, 0);
/** The sum of the stock cells ("6,450  units") in the rows that name a product (an SKU such as S18_3259). */
export const stockInProductRows: Reader = (rows) =>
  rows.filter((r) => r.some((c) => /^S\d+_\d+$/.test(c))).reduce((t, r) => t + num(r.find((c) => /^[\d,]+\s+units$/.test(c)) ?? '0'), 0);
/** How many different cells match `re`. */
export const countOf = (re: RegExp): Reader => (rows) => new Set(rows.flat().filter((c) => re.test(c))).size;

export const REPORTS: GoldenReport[] = [
  {
    id: 'product-sales',
    path: '/public/Steel Wheels/Reports/Product Sales.prpt',
    values: { PROD_LINE: ['Classic Cars'], PROD_CODE: ['S10_1949'] },
    figures: [
      { what: 'all sales reps (grand total)', db: 'sampledata', sql: "SELECT SUM(TOTALPRICE) FROM ORDERFACT WHERE PRODUCTCODE = 'S10_1949'", read: after('Total'), within: 0.005 },
      {
        what: 'Jennings',
        db: 'sampledata',
        sql: "SELECT SUM(O.TOTALPRICE) FROM ORDERFACT O JOIN CUSTOMERS C ON O.CUSTOMERNUMBER = C.CUSTOMERNUMBER JOIN EMPLOYEES E ON C.SALESREPEMPLOYEENUMBER = E.EMPLOYEENUMBER WHERE O.PRODUCTCODE = 'S10_1949' AND E.LASTNAME = 'Jennings'",
        read: after('Jennings'),
        within: 0.005,
      },
    ],
  },
  {
    id: 'buyer-report',
    path: '/public/Steel Wheels/Reports/Buyer Report (sparkline report).prpt',
    values: {},
    figures: [
      { what: 'on hand, all products (grand total)', db: 'sampledata', sql: "SELECT SUM(QUANTITYINSTOCK) FROM PRODUCTS WHERE PRODUCTLINE = 'Trains'", read: stockInProductRows },
      { what: 'on hand, S18_3259', db: 'sampledata', sql: "SELECT QUANTITYINSTOCK FROM PRODUCTS WHERE PRODUCTCODE = 'S18_3259'", read: after('S18_3259', 2) },
    ],
  },
  {
    id: 'inventory-list',
    path: '/public/Steel Wheels/Reports/Inventory List (report).prpt',
    values: {},
    knownIssues: [{ issue: 'CWBA-497', note: 'Without Tahoma, the PDF table of contents shows no page number for Index.' }],
    figures: [
      { what: 'on hand, all products (grand total)', db: 'sampledata', sql: "SELECT SUM(QUANTITYINSTOCK) FROM PRODUCTS WHERE PRODUCTLINE IN ('Classic Cars', 'Planes', 'Ships', 'Trains')", read: stockInProductRows },
      { what: 'products', db: 'sampledata', sql: "SELECT COUNT(*) FROM PRODUCTS WHERE PRODUCTLINE IN ('Classic Cars', 'Planes', 'Ships', 'Trains')", read: countOf(/^S\d+_\d+$/) },
      { what: 'on hand, S10_1949', db: 'sampledata', sql: "SELECT QUANTITYINSTOCK FROM PRODUCTS WHERE PRODUCTCODE = 'S10_1949'", read: after('S10_1949', 3) },
    ],
  },
  {
    id: 'invoice',
    path: '/public/Steel Wheels/Reports/Invoice (report).prpt',
    values: {},
    knownIssues: [
      { issue: 'CWBA-487', note: 'Price/Unit shows the line total (TOTALPRICE), not the unit price.' },
      { issue: 'CWBA-497', note: 'Without Tahoma, the "Qty Ordered" header is cut to "Qty.." in the table formats.' },
    ],
    figures: [
      {
        what: 'invoice 10152 total (grand total)',
        db: 'sampledata',
        sql: 'SELECT SUM(TOTALPRICE) FROM ORDERFACT WHERE ORDERNUMBER = 10152',
        // the row after the order lines: the total on its own
        read: (rows) => num(rows[rows.findIndex((r) => r[0] === 'S24_1444') + 1]![0]!),
        within: 0.005,
      },
      { what: 'line S18_4027', db: 'sampledata', sql: "SELECT TOTALPRICE FROM ORDERFACT WHERE ORDERNUMBER = 10152 AND PRODUCTCODE = 'S18_4027'", read: after('S18_4027', 4), within: 0.005 },
    ],
  },
  {
    id: 'top-customers',
    path: '/public/Steel Wheels/Reports/Top Customers (report).prpt',
    values: {},
    knownIssues: [{ issue: 'CWBA-488', note: 'Both charts end their axis below the largest bar, which is clipped with its label.' }],
    figures: [
      {
        what: 'sales, all customers (grand total)',
        db: 'sampledata',
        // the cube's Sales for the report's defaults: Classic Cars, market NA, 2003
        sql: "SELECT SUM(O.TOTALPRICE) FROM ORDERFACT O JOIN PRODUCTS P ON O.PRODUCTCODE = P.PRODUCTCODE JOIN CUSTOMER_W_TER C ON O.CUSTOMERNUMBER = C.CUSTOMERNUMBER WHERE P.PRODUCTLINE = 'Classic Cars' AND C.TERRITORY = 'NA' AND O.YEAR_ID = 2003",
        read: after('Total'),
        within: 0.5,
      },
      {
        what: 'units, all customers',
        db: 'sampledata',
        sql: "SELECT SUM(O.QUANTITYORDERED) FROM ORDERFACT O JOIN PRODUCTS P ON O.PRODUCTCODE = P.PRODUCTCODE JOIN CUSTOMER_W_TER C ON O.CUSTOMERNUMBER = C.CUSTOMERNUMBER WHERE P.PRODUCTLINE = 'Classic Cars' AND C.TERRITORY = 'NA' AND O.YEAR_ID = 2003",
        read: after('Total', 2),
      },
      {
        what: 'Muscle Machine Inc',
        db: 'sampledata',
        sql: "SELECT SUM(O.TOTALPRICE) FROM ORDERFACT O JOIN PRODUCTS P ON O.PRODUCTCODE = P.PRODUCTCODE JOIN CUSTOMER_W_TER C ON O.CUSTOMERNUMBER = C.CUSTOMERNUMBER WHERE P.PRODUCTLINE = 'Classic Cars' AND C.TERRITORY = 'NA' AND O.YEAR_ID = 2003 AND C.CUSTOMERNAME = 'Muscle Machine Inc'",
        read: after('Muscle Machine Inc'),
        within: 0.5,
      },
    ],
  },
  {
    id: 'mrr-review',
    path: '/public/Flowboard SaaS/Reports/MRR Review.prpt',
    values: { Year: ['2026'] },
    figures: [
      { what: 'net new MRR, year to date (grand total)', db: 'saas', sql: 'SELECT SUM(R.NET_NEW_MRR) FROM MRR_MONTHLY R JOIN DIM_MONTH M ON R.MONTH_KEY = M.MONTH_KEY WHERE M.YEAR_ID = 2026', read: (rows) => num(rows[rows.findIndex((r) => r.includes('Highest MRR')) + 1]![1]!), within: 0.5 },
      { what: 'MRR in 2026-01', db: 'saas', sql: "SELECT SUM(R.MRR) FROM MRR_MONTHLY R JOIN DIM_MONTH M ON R.MONTH_KEY = M.MONTH_KEY WHERE M.YEAR_MONTH = '2026-01'", read: after('2026-01'), within: 0.5 },
      { what: 'highest MRR', db: 'saas', sql: 'SELECT MAX(T) FROM (SELECT SUM(R.MRR) T FROM MRR_MONTHLY R JOIN DIM_MONTH M ON R.MONTH_KEY = M.MONTH_KEY WHERE M.YEAR_ID = 2026 GROUP BY M.YEAR_MONTH)', read: (rows) => num(rows[rows.findIndex((r) => r.includes('Highest MRR')) + 1]![0]!), within: 0.5 },
    ],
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
