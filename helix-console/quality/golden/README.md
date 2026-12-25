# Report export golden files (CWBA-51)

The healthcare, SaaS and retail sample reports (CWBA-525: all of their designer and Quick reports, in `reports.ts`) are rendered on a real server in every format the server offers. Each output is compared with its golden file in `expected/`, and each report's key figures are checked against SQL on the sample data. The workflow `.github/workflows/report-goldens.yml` runs it every night, beside the console e2e tests, and on pull requests that change it.

## What is compared

| Format | Golden | Compared |
|---|---|---|
| CSV | `content.txt` | exactly |
| Text | `content.txt` | its words exactly, with runs of spaces collapsed (see below) |
| HTML (paginated, single page) | `content.html` | exactly, after the normalising below |
| HTML (paginated) on screen | `screen.png` | as a picture, with a tolerance (on the workflow's image only) |
| HTML email | `content.txt` | the HTML part as HTML; other parts by type and size |
| PDF | `content.txt` and `page-1.png`… | the page count and every page's words exactly (runs of spaces collapsed); the first 3 pages as pictures, with a tolerance (on the workflow's image only) |
| Excel (xlsx) | `content.json` | per sheet: merged ranges, column widths, and for every cell its value, number format, font, fill, alignment and borders (`ExcelDump.java`, with the server's Apache POI) |
| RTF | `content.txt` | its text, with pictures as their size |

**Excel 97 (.xls)** has no golden. The 11.1 server doesn't offer it: it answers `table/excel` with "Report validation failed.".

## What is normalised, and nothing else

- **Today's date.** Taken from the server's own clock (its `Date` header) and replaced with `<TODAY>`, in the ways reports print it (`December 17, 2026`, `17 Dec 2026`, `12/17/2026`, `2026-12-17`, Java's `Thu Dec 17 03:30:28 UTC 2026`…), with a time right after it.
  - Only today: the sample data's dates are compared as they are.
  - In PDF pictures the date's words are painted over (their positions come from poppler). In the HTML on screen, the text is replaced in the page.
- **The server's own address:** drill links carry it (`http://localhost:8080/pentaho/…`), so an origin followed by `/pentaho/` becomes `<SERVER>`. The repository is public: no server addresses or local paths go into a golden.
- **Names the server makes up per request:** image names (`IMAGE-1.png`…), MIME boundaries and content ids, session ids.
- **Spacing in text laid out on a page** (the Text format, and the PDF's text): leading spaces are dropped and runs of spaces become two. Right-aligned and centred text moves when today's date is wider or narrower, which the month-ahead check showed. The PDF pictures still compare the layout.
- **Line endings, and the indentation at the start of HTML lines.**
- **Repeated styles are numbered, not dropped.** HTML: each distinct inline style is listed once at the top, and an element names its number. Excel: each distinct cell style is listed once, and a cell names its number. Blank cells with no fill or border are left out. Styles are compared just as exactly, in files a tenth of the size.

## No report depends on today

Reports are rendered with fixed parameter values (`reports.ts`), never with a default of "today". The workflow's `clock_offset` input moves the machine's clock before the server starts, for example `+30 days` (`date -s`, with time sync off; it's put back afterwards), and the goldens must still match. libfaketime isn't used: it hangs the JVM's timers.

## Figures checked against SQL

`sql.golden.ts` reads two or three figures per report from its CSV export, always including a grand total, and compares them with a query on the sample data (`SqlValue.java`, with the server's HSQLDB driver). The goldens freeze what a report shows; this makes sure a wrong total never becomes the reference.

## Known bugs kept in the goldens

A golden keeps a bug that is filed, with a note in `reports.ts` (`knownIssues`, one issue per note), so its fix shows up as an intended difference. The Steel Wheels reports and their notes (CWBA-487, CWBA-488, CWBA-497) were replaced by the new sample reports (CWBA-525).

- CWBA-960: the 13 reports made from Quick reports (Order Sheet, Returns by Reason, Sales Review, Stock-outs, Store Scorecard, Top Products, Critical Lab Results, Denied Claims Worklist, Inpatient Discharge Register, Service Line Financial Summary, Account Health Register, Churned Accounts by Reason, Failed and Overdue Invoices) print the day they were saved in their page footer.

## The fast CSV export

The server exports a report that its fast export can handle (`ReportStructureValidator`) as plain data: no groups or totals, and a header of column ids (`LC_STOCK_STOCK_MONTH_STOCKOUT_DAYS_SUM`) instead of the column labels. Four Quick reports are exported this way (Stock-outs, Service Line Financial Summary, Critical Lab Results, Failed and Overdue Invoices). Their figures sum a column (`columnSum`) or count the rows (`dataRows`).

Chart Gallery has no figures: its CSV holds titles only (`noFigures`).

## Making goldens

Only on the workflow's pinned image: pictures and page breaks depend on fonts and the system.
- **The image:** ubuntu-24.04, poppler-utils, fonts-dejavu-core, fonts-liberation2, Java 21.0.9, Node 26.7.0, and Playwright's own Chromium (its version is pinned by the lockfile). The installed versions are in `IMAGE.txt`; a run on a different image fails instead of comparing.
- **To make new goldens:** run the workflow with `update`, review the `report-goldens` artifact, and commit it.
- **The first goldens:** a pull request without `expected/` makes them the same way, and fails until they are committed.
- **Locally**, a run compares but never writes, not even a missing golden:

  ```
  GOLDEN_URL=http://localhost:8080 GOLDEN_SERVER_HOME=<…>/pentaho-server GOLDEN_HSQLDB_PORT=9001 npm run golden
  ```

  Pictures are compared only on the workflow's image (`GOLDEN_CI`); a local run compares text.

Only sample data goes into the goldens: no local paths or server addresses.
