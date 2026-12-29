# Healthcare, SaaS and retail sample data

Three synthetic data sets for Analytics Studio, Studio Reporting and Studio Dashboards. They replace the old Steel Wheels samples and their SampleData database (CWBA-525).
Everything here is generated: no real patients, providers, companies or people.

| Database | Connection | Mondrian catalog | Metadata domain | Studio samples |
|---|---|---|---|---|
| `healthcare` (Meridian Health, a multi-state health system) | `Healthcare` | `Healthcare` | `healthcare.xmi` | `/public/Meridian Health` |
| `saas` (Flowboard, a B2B collaboration SaaS company) | `SaaS` | `SaaS` | `saas.xmi` | `/public/Flowboard SaaS` |
| `retail` (a home, garden and outdoor retailer; its name is a working name, see below) | `Retail` | `Retail` | `retail.xmi` | `/public/Retail` |

All three cover January 2022 to November 2026.

## What's in them

**healthcare:** 3,000 patients, 26 facilities in 17 states, 658 providers, about 26,000 encounters (outpatient,
telehealth, emergency, observation, inpatient, day surgery), 50,000 diagnoses (ICD-10-CM), 38,000 procedures,
68,000 lab results, 32,000 medication orders, and claim financials on every encounter.

`AGG_LAB_RESULT_MONTH` holds the lab results summed by month and test (1,163 rows). It is for an analysis model that
shows aggregate tables; the `Healthcare` catalog doesn't use it. Servers get it at their next start, like the other tables.

The data has realistic shapes to find:
- winter respiratory peaks, and COVID-19 visits falling after 2022
- telehealth share settling from 16% to 7%
- about 15% of inpatient discharges readmitted within 30 days (23% for heart failure), improving over time
- GLP-1 and GIP/GLP-1 orders rising sharply, opioid orders falling
- payer mix that follows age, with denial rates that differ by payer
- 4.5% a year charge inflation
- ED waits worse in winter and in the Northeast

**saas:** 14,000 trials in 8 acquisition channels, 2,700 accounts (cohorts from 2019), 4 plans, monthly MRR movements,
27,000 invoices, monthly product usage, 16,000 support tickets, NPS responses and marketing spend.

The data has realistic shapes to find:
- MRR grows from $1.0M to $5.3M
- a churn bump after the January 2025 price increase
- the Business plan launching in March 2024
- AI-feature adoption from 2024
- enterprise seat expansion
- churn tied to low usage, poor support and low NPS

**retail** (CWBA-525): 3,000 customers in four regions, 132 products in 20 categories and 6 departments, 10 stores,
3 warehouses, 29 promotions, about 9,100 orders with 18,500 order lines (stores and a web shop), 1,200 returns and
monthly stock by product and warehouse (23,000 rows). The order lines and returns repeat their order's keys
(customer, channel, store, promotion, product), so the cubes, models and datasets need no join to the order. Web
orders are in the store "Web shop" (region Online) and orders and lines without a promotion in "No promotion", so every
order and line has a store and a promotion and the metadata models use inner joins only: Pentaho Metadata writes outer
joins as nested joins that HSQLDB answers in 10-15 seconds, inner joins as a flat join it answers in milliseconds. The
script is held under 6 MB: `generate.py` stops when it is bigger (3.8 MB now).

The data has realistic shapes to find:
- a November-December peak and a spring garden season
- the web shop growing from 23% of orders in 2022 to 40% in 2026
- a 6% price increase in March 2023
- promotions that lift orders and cut margin; Black Friday week has the deepest discount (25%) and the largest lift
- returns higher online (8.0% of lines) than in stores (5.5%)
- a patio-heater supply gap in August-October 2023: stockouts and lost sales, then a slow restart
- loyalty tiers: a Platinum customer who buys spends more than eight times as much as a member who buys, in more
  orders of about the same size

## The retail company's name

The retail company's name is a working name until the owner confirms it (CWBA-525). It is written in one place, `NAME` in
`retail.py`: the company (`COMPANY`), its private-label brand and its store names come from it, and so do the metadata
domain's name and the dashboard's title. Identifiers never use it: the database, connection, Mondrian catalog, metadata
domain id, Studio folder (`/public/Retail`) and dataset ids say "retail", and SKUs and order numbers start with `RT-`.
To rename it, change `NAME` and run `generate.py --only retail`, `metadata_spec.py` with `MetadataBuilder.java`, and
`studio_samples.py`.

## Regenerating

```sh
python3 generate.py                    # rewrites each package's database/<name>.script under assemblies/pentaho-samples/src/main/packages
python3 generate.py --csv /some/dir    # also writes one CSV per table
python3 studio_samples.py              # rewrites the Studio samples and their exportManifest.xml entries
```

The output is the same every time for a given `--seed`, and only the Python 3 standard library is needed.
The generator stops on a duplicate primary key or a foreign key with no parent row, because the server's startup
loader would otherwise drop the whole batch without saying so.

The metadata domains (`samples/healthcare.xmi`, `samples/saas.xmi`, `samples/retail.xmi`) are built from `metadata_spec.py` by
`MetadataBuilder.java`, against a Pentaho server's own jars:

```sh
W=<pentaho-server>/tomcat/webapps/pentaho/WEB-INF
python3 metadata_spec.py /tmp/spec
javac -d /tmp/spec -cp "$W/lib/*" MetadataBuilder.java
java -cp "$W/lib/*:/tmp/spec" MetadataBuilder /tmp/spec/healthcare.json ../../../pentaho-samples/src/main/resources/samples/healthcare.xmi
# check every model: generates SQL with SqlGenerator and runs it against a loaded copy of the database
java -cp "$W/classes:$W/lib/*:<hsqldb.jar>:/tmp/spec" MetadataBuilder --verify .../healthcare.xmi jdbc:hsqldb:file:/path/healthcaredb
```

Numeric ids and years that a model lists as they are (columns ending in `_ID` or `YEAR`) get the mask `0`
(`plain_numbers` in `metadata_spec.py`). Without a mask, reports show them with a thousands separator (`25,722`,
`2,024`), and a format set in the report doesn't help: a Quick report's fields take the metadata's formatting
(`allow-metadata-attributes`).

`MondrianCheck.java` checks a Mondrian schema against its seed script: it loads the script into an in-memory HSQLDB and
runs every visible measure of every cube against every level of every dimension of that cube (523 queries for
`Retail`, 709 for `SaaS`):

```sh
javac -proc:none -d /tmp/mc -cp "$W/lib/*:<sqltool.jar>" MondrianCheck.java
java -cp "$W/classes:$W/lib/*:<hsqldb.jar>:<sqltool.jar>:/tmp/mc" MondrianCheck ../../../pentaho-samples/src/main/packages/samples-retail/database/retail.script \
  ../../../pentaho-samples/src/main/resources/samples/Retail.mondrian.xml
```

Further arguments, `Cube/Measure/Dimension`, name a pair that is empty by design; the retail schema has none.

## Reports made in the web Report Designer

Ten of the `.prpt` files were made in the web Report Designer, on the metadata domains: seven under
`samples/public/{Meridian Health,Flowboard SaaS}/Reports`, and Sales Review, Store Scorecard and Order Sheet under
`samples/public/Retail/Reports` (each started as a Quick report and was finished in Designer mode: a Year prompt listing
the years in the data, a chart, colours, and in Order Sheet a Code 128 barcode of the order number). `studio_samples.py` doesn't write them, only their manifest entries (`PRPTS`), and it
stops when one is missing. To change one, edit it in the designer, download it and replace the file here.

The other ten reports are Quick reports saved as `.prpt` from the report editor (CWBA-525): four in Meridian Health
(Inpatient Discharge Register, Denied Claims Worklist, Critical Lab Results, Service Line Financial Summary), three in
Flowboard SaaS (Account Health Register, Churned Accounts by Reason, Failed and Overdue Invoices) and three in Retail
(Top Products, Stock-outs, Returns by Reason). They open in Quick and in Designer, and carry their Quick settings inside
the file (`studio/quick-report.json`). They were made as Quick reports (`.xtable`), converted with the editor's Quick
report conversion, and given their title and description under Report properties. The samples hold no `.xtable` any
more. Change these reports the same way: open one in the editor, save, download it and replace the file here.

- **Description:** set it under Report properties in the designer. The importer takes a report's title and description
  from the file, not from the manifest; keep the text in `PRPTS` the same.
- **Dates:** give a date parameter a default value formula such as `=DATE(2026;10;1)`. A plain default is saved as a
  moment in the author's time zone, so it can be another day on a server elsewhere.

## How the models' SQL is ordered

Pentaho Metadata lists a query's tables in the alphabetical order of their logical table ids, and HSQLDB joins them in
that order. When the first two tables have no join between them (CUSTOMER and DIM_DATE, for example) it builds their
cross product first, which took from seconds to over a minute. `MetadataBuilder.java` therefore gives each model's
first table, its fact table, the id `BT_<model>_0_<table>`, so it comes first and every other table joins to it.
Reports and queries name models, categories and columns, never these ids. List the fact table first in a new model.

One case stays slower: the SaaS **Trials** model with a year filter and a filter on a trial column (channel, for example)
takes 1.5-2.2 s (measured 2026-12-23, HSQLDB 2.7.4). Its outer join from TRIAL to the converted ACCOUNT is written as a
nested join, and the fact-table order doesn't change that. An "unknown account" row with id 0 and an inner join was tried
and left out: Pentaho Metadata then lists ACCOUNT and DIM_DATE first, with no join between them, and unfiltered Trials
queries went from 0.1 s to 5.9 s. An index on DIM_DATE.YEAR_ID helped only with the inner join. Nothing shipped uses the
Trials model, so it stays as it is (CWBA-525).

## Sample pipelines

One transformation per subject, under `samples/public/<subject>/Pipelines`: Retail *Monthly Sales by Channel*, Meridian
Health *Readmissions by Facility*, Flowboard SaaS *MRR Movements by Month*. `PipelineSamples.java` makes them with the
Kettle API and can run them against loaded copies of the databases (see its header). Each one is Table input on the
subject's connection, Group by, Calculator, Sort rows and a final Dummy step whose rows the Pipelines editor shows: steps
the server runs for anyone. The connection is only named, never defined (`.github/check-samples.py`). The database sums
by day or by month and plan first, so a run on the server reads well under its 10,000 input rows. To change one, change
`PipelineSamples.java`, run it, and keep the description in `PIPELINES` (`studio_samples.py`) the same.

## Who can read the metadata models

Everyone signed in can read the models of all three domains, and administrators can change them
(`MetadataBuilder.java`). A model without this setting is for administrators only, and reports on it fail for everyone
else with "Failed to parse query".

## Servers that already exist

Nothing is added to an existing server by itself. An administrator can import `samples.zip` without overwriting: that adds
what is missing and leaves every file that is there as it is. It also leaves the two metadata domains as they are, and
in servers set up before CWBA-445 those are for administrators only. To let others run the reports, import
`healthcare.xmi` and `saas.xmi` again as metadata data sources and replace the old ones (changes made to them are lost),
or give the roles access in the models.

## How the seed scripts load

Each seed is in its samples package (CWBA-1122): `assemblies/pentaho-samples/src/main/packages/<package>/database/<db>.script`.
The package build gzips it into the package, and its `samples.json` declares the database. A server serves the database
only while the package is installed and on; it unzips the seed to `data/hsqldb/<db>.script` when it changed. When the
package is removed, the database's files are renamed to `*.removed` at the next start, never deleted.

`HsqldbStartupListener` runs `data/hsqldb/<db>.script` on every server start and skips only "already exists" and
key-violation errors. So every table has a primary key, rows go in multi-row INSERTs, and foreign keys are added after
the data. On a restart the first duplicate key fails each INSERT at once: nothing is appended, and the re-run takes
under a second. The standalone `start_hypersonic` scripts don't serve the sample databases.

## Notes

- `SET DATABASE SQL AVG SCALE 4` in the seed scripts gives averages four decimals. Without it HSQLDB cuts the average of a
  whole-number column (scores, waits, days) off to a whole number. It runs on every start, so databases that already
  exist get it too.
- The platform stores imported metadata domain ids with `.xmi` appended (the manifest says `healthcare`, the
  domain is `healthcare.xmi`, like `steel-wheels`), so Studio reports reference `healthcare.xmi` and `saas.xmi`.

- MRR, ARR, active accounts and seats are balances. In the `Revenue` cube they show the closing month of the
  selected period. In the `Revenue (MRR)` metadata model, filter or group by month before summing them.
- Procedure and lab codes are this data set's own (`PR…`, `LB…`), not CPT or LOINC.
- The Studio samples have no `exec` snapshot. Open and save one in Studio before scheduling it.
