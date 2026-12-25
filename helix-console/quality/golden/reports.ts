/*
 * CWBA-51: the reports with golden files, and the formats they're rendered in.
 *
 * CWBA-525: the healthcare (Meridian Health), SaaS (Flowboard) and retail sample reports, designer and Quick ones,
 * replace the Steel Wheels reports. Between them they cover prompts with lists, dates and several values (Lab Results
 * Review), charts (MRR Review, Chart Gallery, Sales Review), sparklines (MRR Review), drill links (Customer Health),
 * a barcode (Order Sheet), group totals, and Quick reports simple enough for the server's fast CSV export (Stock-outs,
 * Service Line Financial Summary, Critical Lab Results, Failed and Overdue Invoices: their CSV is the data, headed by
 * column ids).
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
  /** Why a report has no figures: its CSV holds none (charts only). */
  noFigures?: string;
}

/** Where a figure is in the CSV, as rows of their non-empty cells. */
export type Reader = (rows: string[][]) => number;
export interface Figure {
  what: string;
  db: 'retail' | 'saas' | 'healthcare';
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
/** The sum of a column of the server's fast CSV export (data rows under a header of column ids). */
export const columnSum = (header: string): Reader => (rows) => {
  const h = rows.findIndex((r) => r.includes(header));
  if (h < 0) throw new Error(`No "${header}" column in the CSV`);
  const i = rows[h]!.indexOf(header);
  return rows.slice(h + 1).filter((r) => r.length === rows[h]!.length).reduce((t, r) => t + num(r[i]!), 0);
};
/** How many data rows the server's fast CSV export has under its header row. */
export const dataRows = (header: string): Reader => (rows) => {
  const h = rows.findIndex((r) => r.includes(header));
  if (h < 0) throw new Error(`No "${header}" column in the CSV`);
  return rows.slice(h + 1).filter((r) => r.length === rows[h]!.length).length;
};
/** The first group of `re` in the first cell it matches. */
export const match = (re: RegExp): Reader => (rows) => {
  for (const c of rows.flat()) {
    const m = re.exec(c);
    if (m) return num(m[1]!);
  }
  throw new Error(`No cell matches ${re} in the CSV`);
};

const RETAIL_2025 = 'FROM ORDER_LINE L JOIN DIM_DATE D ON L.ORDER_DATE_KEY = D.DATE_KEY WHERE D.YEAR_ID = 2025';
const ENCOUNTERS_IN = (year: number) => `FROM ENCOUNTER E JOIN DIM_DATE D ON E.ADMIT_DATE_KEY = D.DATE_KEY WHERE D.YEAR_ID = ${year}`;
const LABS_OCT_2026 =
  "FROM LAB_RESULT R JOIN LAB_TEST T ON R.LAB_TEST_ID = T.LAB_TEST_ID JOIN DIM_DATE D ON R.RESULT_DATE_KEY = D.DATE_KEY WHERE T.LAB_CATEGORY = 'Chemistry' AND R.ABNORMAL_FLAG IN ('Critical', 'High', 'Low') AND D.FULL_DATE BETWEEN '2026-10-01' AND '2026-10-31'";
const CUSTOMERS_5_ANSWERS =
  "SELECT A.ACCOUNT_ID, AVG(CAST(N.SCORE AS DOUBLE)) S FROM NPS_RESPONSE N JOIN ACCOUNT A ON N.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.SEGMENT = 'Enterprise' AND A.STATUS = 'Active' GROUP BY A.ACCOUNT_ID, A.ACCOUNT_NAME HAVING SUM(N.RESPONSE_COUNT) >= 5";

/** CWBA-960: made from Quick reports before CWBA-827, these print the day they were saved in their page footer. */
const SAVED_DATE_FOOTER = [{ issue: 'CWBA-960', note: 'The page footer (and the Excel footer) shows the day the report was saved, not the date of the run.' }];

export const REPORTS: GoldenReport[] = [
  // ---- retail
  {
    id: 'sales-review',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Retail/Reports/Sales Review.prpt',
    values: { f_dim_date_year_id: ['2025'] },
    figures: [
      { what: 'net sales in 2025 (grand total)', db: 'retail', sql: `SELECT SUM(L.LINE_TOTAL) ${RETAIL_2025}`, read: after('Grand total'), within: 0.5 },
      { what: 'returned lines in 2025', db: 'retail', sql: `SELECT SUM(L.RETURNED) ${RETAIL_2025}`, read: after('Grand total', 3) },
      {
        what: 'Garden',
        db: 'retail',
        sql: `SELECT SUM(L.LINE_TOTAL) FROM ORDER_LINE L JOIN DIM_DATE D ON L.ORDER_DATE_KEY = D.DATE_KEY JOIN PRODUCT P ON L.PRODUCT_ID = P.PRODUCT_ID WHERE D.YEAR_ID = 2025 AND P.DEPARTMENT = 'Garden'`,
        read: after('Garden total'),
        within: 0.5,
      },
    ],
  },
  {
    id: 'store-scorecard',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Retail/Reports/Store Scorecard.prpt',
    values: { f_dim_date_year_id: ['2025'] },
    figures: [
      { what: 'store net sales in 2025 (grand total)', db: 'retail', sql: `SELECT SUM(L.LINE_TOTAL) ${RETAIL_2025} AND L.CHANNEL = 'Store'`, read: after('Grand total'), within: 0.5 },
      { what: 'store units in 2025', db: 'retail', sql: `SELECT SUM(L.QUANTITY) ${RETAIL_2025} AND L.CHANNEL = 'Store'`, read: after('Grand total', 2) },
      {
        what: 'Larkfield Atlanta',
        db: 'retail',
        sql: `SELECT SUM(L.LINE_TOTAL) FROM ORDER_LINE L JOIN DIM_DATE D ON L.ORDER_DATE_KEY = D.DATE_KEY JOIN STORE S ON L.STORE_ID = S.STORE_ID WHERE D.YEAR_ID = 2025 AND L.CHANNEL = 'Store' AND S.CITY = 'Atlanta'`,
        read: after('Larkfield Atlanta', 2),
        within: 0.5,
      },
    ],
  },
  {
    id: 'order-sheet',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Retail/Reports/Order Sheet.prpt',
    values: { f_order_line_order_id: ['7044'] },
    figures: [
      { what: 'order 7044 net sales (grand total)', db: 'retail', sql: 'SELECT SUM(LINE_TOTAL) FROM ORDER_LINE WHERE ORDER_ID = 7044', read: after('7044 total', 3), within: 0.005 },
      { what: 'order 7044 discount', db: 'retail', sql: 'SELECT SUM(DISCOUNT_AMT) FROM ORDER_LINE WHERE ORDER_ID = 7044', read: after('7044 total', 2), within: 0.005 },
      { what: 'order 7044 units', db: 'retail', sql: 'SELECT SUM(QUANTITY) FROM ORDER_LINE WHERE ORDER_ID = 7044', read: after('7044 total') },
    ],
  },
  {
    id: 'top-products',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Retail/Reports/Top Products.prpt',
    values: {},
    figures: [
      { what: 'net sales, all products (grand total)', db: 'retail', sql: 'SELECT SUM(LINE_TOTAL) FROM ORDER_LINE', read: after('Grand total', 2), within: 0.5 },
      { what: 'units, all products', db: 'retail', sql: 'SELECT SUM(QUANTITY) FROM ORDER_LINE', read: after('Grand total') },
      {
        what: 'Garden',
        db: 'retail',
        sql: "SELECT SUM(L.LINE_TOTAL) FROM ORDER_LINE L JOIN PRODUCT P ON L.PRODUCT_ID = P.PRODUCT_ID WHERE P.DEPARTMENT = 'Garden'",
        read: after('Garden total', 2),
        within: 0.5,
      },
    ],
  },
  {
    id: 'stock-outs',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Retail/Reports/Stock-outs.prpt',
    values: {},
    figures: [
      { what: 'stock-out days (grand total)', db: 'retail', sql: 'SELECT SUM(STOCKOUT_DAYS) FROM STOCK_MONTH WHERE STOCKOUT_DAYS > 0', read: columnSum('LC_STOCK_STOCK_MONTH_STOCKOUT_DAYS_SUM') },
      { what: 'product months with a stock-out', db: 'retail', sql: 'SELECT COUNT(*) FROM STOCK_MONTH WHERE STOCKOUT_DAYS > 0', read: dataRows('LC_STOCK_STOCK_MONTH_STOCKOUT_DAYS_SUM') },
      { what: 'units sold in them', db: 'retail', sql: 'SELECT SUM(SOLD) FROM STOCK_MONTH WHERE STOCKOUT_DAYS > 0', read: columnSum('LC_STOCK_STOCK_MONTH_SOLD_SUM') },
    ],
  },
  {
    id: 'returns-by-reason',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Retail/Reports/Returns by Reason.prpt',
    values: {},
    figures: [
      { what: 'refunds, all reasons (grand total)', db: 'retail', sql: 'SELECT SUM(REFUND_AMOUNT) FROM RETURN_LINE', read: after('Grand total'), within: 0.005 },
      { what: 'Wrong item sent', db: 'retail', sql: "SELECT SUM(REFUND_AMOUNT) FROM RETURN_LINE WHERE REASON = 'Wrong item sent'", read: after('Wrong item sent total'), within: 0.005 },
    ],
  },
  // ---- healthcare
  {
    id: 'encounter-summary',
    path: '/public/Meridian Health/Reports/Encounter Summary.prpt',
    values: { Year: ['2025'] },
    figures: [
      { what: 'charges in 2025 (grand total)', db: 'healthcare', sql: `SELECT SUM(E.TOTAL_CHARGES) ${ENCOUNTERS_IN(2025)}`, read: after('All regions', 4), within: 0.5 },
      { what: 'encounters in 2025', db: 'healthcare', sql: `SELECT SUM(E.ENCOUNTER_COUNT) ${ENCOUNTERS_IN(2025)}`, read: after('All regions') },
      { what: 'payer paid in 2025', db: 'healthcare', sql: `SELECT SUM(E.PAID_AMOUNT) ${ENCOUNTERS_IN(2025)}`, read: after('All regions', 5), within: 0.5 },
    ],
  },
  {
    id: 'lab-results-review',
    path: '/public/Meridian Health/Reports/Lab Results Review.prpt',
    values: {
      Category: ['Chemistry'],
      Test: ['Glucose, fasting', 'Hemoglobin A1c', 'Lactate', 'Vitamin D, 25-hydroxy'],
      Flag: ['Critical', 'High', 'Low'],
      DateFrom: ['2026-10-01'],
      DateTo: ['2026-10-31'],
    },
    figures: [
      {
        what: 'results, all four tests (grand total)',
        db: 'healthcare',
        sql: `SELECT COUNT(*) ${LABS_OCT_2026} AND T.LAB_TEST_NAME IN ('Glucose, fasting', 'Hemoglobin A1c', 'Lactate', 'Vitamin D, 25-hydroxy')`,
        read: sumOf(/^(\d+) results {2}\| {2}averages$/),
      },
      { what: 'fasting glucose results', db: 'healthcare', sql: `SELECT COUNT(*) ${LABS_OCT_2026} AND T.LAB_TEST_NAME = 'Glucose, fasting'`, read: match(/^(\d+) results/) },
      {
        what: 'average fasting glucose',
        db: 'healthcare',
        sql: `SELECT AVG(CAST(R.RESULT_VALUE AS DOUBLE)) ${LABS_OCT_2026} AND T.LAB_TEST_NAME = 'Glucose, fasting'`,
        read: after('53 results  |  averages'),
        within: 0.05,
      },
    ],
  },
  {
    id: 'patient-sheet',
    path: '/public/Meridian Health/Reports/Patient Sheet.prpt',
    // AsOf: the age is worked out on this day, not today
    values: { MRN: ['MRN10079154'], AsOf: ['2026-11-30'] },
    figures: [
      {
        what: 'charges, all visits (grand total)',
        db: 'healthcare',
        sql: "SELECT SUM(E.TOTAL_CHARGES) FROM ENCOUNTER E JOIN PATIENT P ON E.PATIENT_ID = P.PATIENT_ID WHERE P.MRN = 'MRN10079154'",
        read: after('16 visits'),
        within: 0.5,
      },
      { what: 'visits', db: 'healthcare', sql: "SELECT COUNT(*) FROM ENCOUNTER E JOIN PATIENT P ON E.PATIENT_ID = P.PATIENT_ID WHERE P.MRN = 'MRN10079154'", read: match(/^(\d+) visits$/) },
      {
        what: 'payer paid, all visits',
        db: 'healthcare',
        sql: "SELECT SUM(E.PAID_AMOUNT) FROM ENCOUNTER E JOIN PATIENT P ON E.PATIENT_ID = P.PATIENT_ID WHERE P.MRN = 'MRN10079154'",
        read: after('16 visits', 2),
        within: 0.5,
      },
    ],
  },
  {
    id: 'inpatient-discharge-register',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Meridian Health/Reports/Inpatient Discharge Register.prpt',
    values: { f_dim_date_year_id: ['2026'] },
    figures: [
      { what: 'inpatient charges in 2026 (grand total)', db: 'healthcare', sql: `SELECT SUM(E.TOTAL_CHARGES) ${ENCOUNTERS_IN(2026)} AND E.ENCOUNTER_TYPE = 'Inpatient'`, read: after('Grand total', 3), within: 0.5 },
      { what: 'readmitted within 30 days', db: 'healthcare', sql: `SELECT SUM(E.IS_READMITTED_30D) ${ENCOUNTERS_IN(2026)} AND E.ENCOUNTER_TYPE = 'Inpatient'`, read: after('Grand total', 2) },
      { what: 'average stay', db: 'healthcare', sql: `SELECT AVG(CAST(E.LENGTH_OF_STAY AS DOUBLE)) ${ENCOUNTERS_IN(2026)} AND E.ENCOUNTER_TYPE = 'Inpatient'`, read: after('Grand total'), within: 0.05 },
    ],
  },
  {
    id: 'service-line-financial-summary',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Meridian Health/Reports/Service Line Financial Summary.prpt',
    values: { f_dim_date_year_id: ['2025'] },
    figures: [
      { what: 'charges in 2025 (grand total)', db: 'healthcare', sql: `SELECT SUM(E.TOTAL_CHARGES) ${ENCOUNTERS_IN(2025)}`, read: columnSum('LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM'), within: 10 },
      { what: 'encounters in 2025', db: 'healthcare', sql: `SELECT SUM(E.ENCOUNTER_COUNT) ${ENCOUNTERS_IN(2025)}`, read: columnSum('LC_ENCOUNTERS_ENCOUNTER_ENCOUNTER_COUNT_SUM') },
      { what: 'direct cost in 2025', db: 'healthcare', sql: `SELECT SUM(E.DIRECT_COST) ${ENCOUNTERS_IN(2025)}`, read: columnSum('LC_ENCOUNTERS_ENCOUNTER_DIRECT_COST_SUM'), within: 10 },
    ],
  },
  {
    id: 'critical-lab-results',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Meridian Health/Reports/Critical Lab Results.prpt',
    values: {},
    figures: [
      { what: 'critical results (grand total)', db: 'healthcare', sql: "SELECT COUNT(*) FROM LAB_RESULT WHERE ABNORMAL_FLAG = 'Critical'", read: dataRows('LC_LAB_RESULTS_LAB_RESULT_RESULT_VALUE') },
      { what: 'their values, summed', db: 'healthcare', sql: "SELECT SUM(RESULT_VALUE) FROM LAB_RESULT WHERE ABNORMAL_FLAG = 'Critical'", read: columnSum('LC_LAB_RESULTS_LAB_RESULT_RESULT_VALUE'), within: 0.05 },
    ],
  },
  {
    id: 'denied-claims-worklist',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Meridian Health/Reports/Denied Claims Worklist.prpt',
    values: {},
    figures: [
      { what: 'charges, denied and appealed (grand total)', db: 'healthcare', sql: "SELECT SUM(TOTAL_CHARGES) FROM ENCOUNTER WHERE CLAIM_STATUS IN ('Denied', 'Appealed')", read: after('Grand total'), within: 0.5 },
      { what: 'expected (allowed)', db: 'healthcare', sql: "SELECT SUM(ALLOWED_AMOUNT) FROM ENCOUNTER WHERE CLAIM_STATUS IN ('Denied', 'Appealed')", read: after('Grand total', 2), within: 0.5 },
      {
        what: 'Military',
        db: 'healthcare',
        sql: "SELECT SUM(E.TOTAL_CHARGES) FROM ENCOUNTER E JOIN PAYER P ON E.PAYER_ID = P.PAYER_ID WHERE E.CLAIM_STATUS IN ('Denied', 'Appealed') AND P.PAYER_TYPE = 'Military'",
        read: after('Military total'),
        within: 0.5,
      },
    ],
  },
  // ---- SaaS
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
    id: 'customer-health',
    path: '/public/Flowboard SaaS/Reports/Customer Health.prpt',
    values: { Segment: ['Enterprise'] },
    figures: [
      { what: 'customers listed (grand total)', db: 'saas', sql: `SELECT COUNT(*) FROM (${CUSTOMERS_5_ANSWERS})`, read: (rows) => rows.filter((r) => r.some((c) => /^[►▲▼] [\d.]+$/.test(c))).length },
      { what: 'customers in the subtitle', db: 'saas', sql: `SELECT COUNT(*) FROM (${CUSTOMERS_5_ANSWERS})`, read: match(/^Enterprise {2}\| {2}(\d+) active customers/) },
      {
        what: 'Apex Dynamics Ltd.',
        db: 'saas',
        sql: "SELECT AVG(CAST(N.SCORE AS DOUBLE)) FROM NPS_RESPONSE N JOIN ACCOUNT A ON N.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Apex Dynamics Ltd.'",
        read: after('Apex Dynamics Ltd.', 4),
        within: 0.05,
      },
    ],
  },
  {
    id: 'support-tickets',
    path: '/public/Flowboard SaaS/Reports/Support Tickets.prpt',
    values: { Account: ['Juniper Cloud BV'] },
    figures: [
      {
        what: 'tickets, all priorities (grand total)',
        db: 'saas',
        sql: "SELECT COUNT(*) FROM SUPPORT_TICKET T JOIN ACCOUNT A ON T.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Juniper Cloud BV'",
        read: sumOf(/^(?:Urgent|High|Normal|Low) {2}\((\d+)\)$/),
      },
      {
        what: 'within the service level',
        db: 'saas',
        sql: "SELECT SUM(T.SLA_MET) FROM SUPPORT_TICKET T JOIN ACCOUNT A ON T.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Juniper Cloud BV'",
        read: match(/tickets, (\d+) within the service level$/),
      },
      {
        what: 'High priority',
        db: 'saas',
        sql: "SELECT COUNT(*) FROM SUPPORT_TICKET T JOIN ACCOUNT A ON T.ACCOUNT_ID = A.ACCOUNT_ID WHERE A.ACCOUNT_NAME = 'Juniper Cloud BV' AND T.PRIORITY = 'High'",
        read: match(/^High {2}\((\d+)\)$/),
      },
    ],
  },
  {
    id: 'chart-gallery',
    path: '/public/Flowboard SaaS/Reports/Chart Gallery.prpt',
    values: {},
    figures: [],
    noFigures: 'Charts only: its CSV holds the titles and no numbers.',
  },
  {
    id: 'account-health-register',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Flowboard SaaS/Reports/Account Health Register.prpt',
    values: {},
    figures: [
      { what: 'MRR, active accounts (grand total)', db: 'saas', sql: "SELECT SUM(CURRENT_MRR) FROM ACCOUNT WHERE STATUS = 'Active'", read: after('Grand total'), within: 0.5 },
      { what: 'seats, active accounts', db: 'saas', sql: "SELECT SUM(CURRENT_SEATS) FROM ACCOUNT WHERE STATUS = 'Active'", read: after('Grand total', 2) },
      { what: 'SMB', db: 'saas', sql: "SELECT SUM(CURRENT_MRR) FROM ACCOUNT WHERE STATUS = 'Active' AND SEGMENT = 'SMB'", read: after('SMB total'), within: 0.5 },
    ],
  },
  {
    id: 'churned-accounts-by-reason',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Flowboard SaaS/Reports/Churned Accounts by Reason.prpt',
    values: {},
    figures: [
      { what: 'lifetime revenue, churned accounts (grand total)', db: 'saas', sql: "SELECT SUM(LIFETIME_REVENUE) FROM ACCOUNT WHERE STATUS = 'Churned'", read: after('Grand total'), within: 0.5 },
      {
        what: 'Switched to competitor',
        db: 'saas',
        sql: "SELECT SUM(LIFETIME_REVENUE) FROM ACCOUNT WHERE STATUS = 'Churned' AND CHURN_REASON = 'Switched to competitor'",
        read: after('Switched to competitor total'),
        within: 0.5,
      },
    ],
  },
  {
    id: 'failed-and-overdue-invoices',
    knownIssues: SAVED_DATE_FOOTER,
    path: '/public/Flowboard SaaS/Reports/Failed and Overdue Invoices.prpt',
    values: {},
    figures: [
      { what: 'amount due (grand total)', db: 'saas', sql: "SELECT SUM(TOTAL) FROM INVOICE WHERE STATUS IN ('Failed', 'Overdue', 'Open')", read: columnSum('LC_INVOICES_INVOICE_TOTAL_SUM'), within: 0.05 },
      { what: 'invoices', db: 'saas', sql: "SELECT COUNT(*) FROM INVOICE WHERE STATUS IN ('Failed', 'Overdue', 'Open')", read: dataRows('LC_INVOICES_INVOICE_TOTAL_SUM') },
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
