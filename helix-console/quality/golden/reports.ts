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
  /** Why a report has no figures to check (a report of charts only: its CSV holds no numbers). */
  noFigures?: string;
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
export const after = (label: string | RegExp, n = 1): Reader => (rows) => {
  for (const row of rows) {
    const i = typeof label === 'string' ? row.indexOf(label) : row.findIndex((c) => label.test(c));
    if (i >= 0 && row[i + n] !== undefined) return num(row[i + n]!);
  }
  throw new Error(`No "${label}" with ${n} cells after it in the CSV`);
};
/** The number in the first cell that matches `re` (its first group), e.g. "26 tickets" in a subtitle. */
export const match = (re: RegExp): Reader => (rows) => {
  for (const c of rows.flat()) {
    const m = re.exec(c);
    if (m) return num(m[1]!);
  }
  throw new Error(`No cell matches ${re} in the CSV`);
};
/** The `n`th cell of the first row matching `re` after the row whose first cell starts with `heading`. */
export const under = (heading: string, re: RegExp, n: number): Reader => (rows) => {
  const start = rows.findIndex((r) => r[0]!.startsWith(heading));
  const row = rows.slice(start + 1).find((r) => r.some((c) => re.test(c)));
  if (start < 0 || !row?.[n]) throw new Error(`No ${re} under "${heading}" in the CSV`);
  return num(row[n]!);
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

const LAB =
  "FROM LAB_RESULT R JOIN LAB_TEST T ON T.LAB_TEST_ID = R.LAB_TEST_ID JOIN DIM_DATE D ON D.DATE_KEY = R.RESULT_DATE_KEY WHERE T.LAB_CATEGORY = 'Chemistry' AND T.LAB_TEST_NAME IN ('Glucose, fasting', 'Hemoglobin A1c', 'Lactate', 'Vitamin D, 25-hydroxy') AND R.ABNORMAL_FLAG IN ('Critical', 'High', 'Low') AND D.FULL_DATE BETWEEN DATE '2026-10-01' AND DATE '2026-10-31'";
const PATIENT = "FROM ENCOUNTER E JOIN PATIENT P ON P.PATIENT_ID = E.PATIENT_ID WHERE P.MRN = 'MRN10079154'";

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
      { issue: 'CWBA-497', note: 'Without Tahoma on the server, the table formats cut "Qty Ordered" to "Qty.." and use serif stand-ins.' },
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
  {
    id: 'income-statement',
    path: '/public/Steel Wheels/Reports/Income Statement (report).prpt',
    values: {},
    figures: [
      { what: 'net income (grand total)', db: 'sampledata', sql: 'SELECT SUM("Amount") FROM TRIAL_BALANCE', read: after('Net Income') },
      { what: 'total revenue', db: 'sampledata', sql: "SELECT SUM(\"Amount\") FROM TRIAL_BALANCE WHERE \"Category\" = 'Revenue'", read: after('Total Revenue') },
    ],
  },
  {
    id: 'chart-gallery',
    path: '/public/Flowboard SaaS/Reports/Chart Gallery.prpt',
    values: {},
    figures: [],
    noFigures: 'Charts only: its CSV holds the title and nothing else. The pictures and the HTML compare the charts.',
  },
  {
    id: 'customer-health',
    path: '/public/Flowboard SaaS/Reports/Customer Health.prpt',
    values: { Segment: ['Enterprise'] },
    figures: [
      {
        what: 'customers (grand total)',
        db: 'saas',
        sql: "SELECT COUNT(*) FROM (SELECT A.ACCOUNT_ID FROM ACCOUNT A JOIN NPS_RESPONSE N ON N.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.SEGMENT = 'Enterprise' AND A.STATUS = 'Active' GROUP BY A.ACCOUNT_ID HAVING SUM(N.RESPONSE_COUNT) >= 5)",
        read: match(/(\d+) active customers/),
      },
      { what: 'Zenith Design answers', db: 'saas', sql: "SELECT SUM(N.RESPONSE_COUNT) FROM ACCOUNT A JOIN NPS_RESPONSE N ON N.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Zenith Design'", read: after('Zenith Design', 3) },
      { what: 'Zenith Design score', db: 'saas', sql: "SELECT AVG(CAST(N.SCORE AS DOUBLE)) FROM ACCOUNT A JOIN NPS_RESPONSE N ON N.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Zenith Design'", read: after('Zenith Design', 4), within: 0.05 },
    ],
  },
  {
    id: 'support-tickets',
    path: '/public/Flowboard SaaS/Reports/Support Tickets.prpt',
    values: { Account: ['Juniper Cloud BV'] },
    figures: [
      { what: 'tickets (grand total)', db: 'saas', sql: "SELECT COUNT(*) FROM SUPPORT_TICKET T JOIN ACCOUNT A ON A.ACCOUNT_ID = T.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Juniper Cloud BV'", read: match(/(\d+) tickets/) },
      { what: 'within the service level', db: 'saas', sql: "SELECT SUM(T.SLA_MET) FROM SUPPORT_TICKET T JOIN ACCOUNT A ON A.ACCOUNT_ID = T.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Juniper Cloud BV'", read: match(/(\d+) within the service level/) },
      { what: 'ticket 15900 solved in (h)', db: 'saas', sql: 'SELECT RESOLUTION_HOURS FROM SUPPORT_TICKET WHERE TICKET_ID = 15900', read: after('15900', 5), within: 0.05 },
    ],
  },
  {
    id: 'encounter-summary',
    path: '/public/Meridian Health/Reports/Encounter Summary.prpt',
    values: { Year: ['2025'] },
    figures: [
      { what: 'encounters, all regions (grand total)', db: 'healthcare', sql: 'SELECT COUNT(*) FROM ENCOUNTER E JOIN DIM_DATE D ON D.DATE_KEY = E.ADMIT_DATE_KEY WHERE D.YEAR_ID = 2025', read: after('All regions') },
      { what: 'total charges, all regions', db: 'healthcare', sql: 'SELECT SUM(E.TOTAL_CHARGES) FROM ENCOUNTER E JOIN DIM_DATE D ON D.DATE_KEY = E.ADMIT_DATE_KEY WHERE D.YEAR_ID = 2025', read: after('All regions', 4), within: 0.5 },
      { what: 'payer paid, all regions', db: 'healthcare', sql: 'SELECT SUM(E.PAID_AMOUNT) FROM ENCOUNTER E JOIN DIM_DATE D ON D.DATE_KEY = E.ADMIT_DATE_KEY WHERE D.YEAR_ID = 2025', read: after('All regions', 5), within: 0.5 },
    ],
  },
  {
    id: 'lab-results',
    path: '/public/Meridian Health/Reports/Lab Results Review.prpt',
    values: {
      Category: ['Chemistry'],
      Test: ['Glucose, fasting', 'Hemoglobin A1c', 'Lactate', 'Vitamin D, 25-hydroxy'],
      Flag: ['Critical', 'High', 'Low'],
      DateFrom: ['2026-10-01T00:00:00.000+0000'],
      DateTo: ['2026-10-31T00:00:00.000+0000'],
    },
    figures: [
      { what: 'results, all tests (grand total)', db: 'healthcare', sql: `SELECT COUNT(*) ${LAB}`, read: sumOf(/^(\d+) results/) },
      { what: 'Vitamin D results', db: 'healthcare', sql: `SELECT COUNT(*) ${LAB} AND T.LAB_TEST_NAME = 'Vitamin D, 25-hydroxy'`, read: under('Vitamin D, 25-hydroxy', /^\d+ results/, 0) },
      { what: 'Vitamin D average result', db: 'healthcare', sql: `SELECT AVG(R.RESULT_VALUE) ${LAB} AND T.LAB_TEST_NAME = 'Vitamin D, 25-hydroxy'`, read: under('Vitamin D, 25-hydroxy', /^\d+ results/, 1), within: 0.005 },
    ],
  },
  {
    id: 'patient-sheet',
    path: '/public/Meridian Health/Reports/Patient Sheet.prpt',
    // AsOf defaults to TODAY(): fixed, so the age it prints stays the same
    values: { MRN: ['MRN10079154'], AsOf: ['2026-12-01T00:00:00.000+0000'], Copies: ['1'] },
    figures: [
      { what: 'charges, all visits (grand total)', db: 'healthcare', sql: `SELECT SUM(E.TOTAL_CHARGES) ${PATIENT}`, read: after(/^\d+ visits$/), within: 0.5 },
      { what: 'payer paid, all visits', db: 'healthcare', sql: `SELECT SUM(E.PAID_AMOUNT) ${PATIENT}`, read: after(/^\d+ visits$/, 2), within: 0.5 },
      { what: 'visits', db: 'healthcare', sql: `SELECT COUNT(*) ${PATIENT}`, read: match(/^(\d+) visits$/) },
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
  { id: 'text', target: 'pageable/text', kind: 'page' },
] as const;

export type GoldenFormat = (typeof FORMATS)[number];
