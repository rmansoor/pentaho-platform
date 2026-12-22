#!/usr/bin/env python3
"""Writes the starter Studio documents (.xview analyses, .xtable reports, .xboard dashboards) for the healthcare,
saas and retail sample data, and registers them in the samples exportManifest.xml.

    python3 studio_samples.py          # writes into assemblies/pentaho-samples/src/main/resources/samples

Analyses use the Healthcare / SaaS Mondrian catalogs, reports the healthcare / saas metadata domains (model and
column ids as MetadataBuilder.java names them). Formats follow @studio/common lib/types.ts (version 1; Studio
Dashboards upgrades version 1 dashboards when it opens them). The files carry no `exec` snapshot: opening and saving
one in Studio adds it, which scheduling needs.
"""

import json
import os
import re

import retail

HERE = os.path.dirname(os.path.abspath(__file__))
SAMPLES = os.path.normpath(os.path.join(HERE, "..", "..", "..", "pentaho-samples", "src", "main", "resources", "samples"))
CREATED = "2026-12-04T09:00:00.000-05:00"

OPTIONS = {"showEmpty": False, "grandTotalRows": True, "grandTotalCols": False, "legend": "top", "dataLabels": False,
           "palette": "studio", "emptyCellText": "-", "autoRefresh": True}


def lvl(dim, level, caption=None):
    return {"level": "[%s].[%s]" % (dim, level), "hierarchy": "[%s]" % dim, "caption": caption or level}


_mid = [0]


def mea(name, caption=None, fmt=None, cond=None, sort=None, totals=None):
    _mid[0] += 1
    m = {"id": "m%d" % _mid[0], "kind": "base", "base": "[Measures].[%s]" % name, "caption": caption or name}
    if fmt:
        m["format"] = fmt
    if cond:
        m["conditional"] = cond
    if sort:
        m["sort"] = sort
    if totals:
        m["totals"] = totals
    return m


def members(dim, level, values, mode="include"):
    _mid[0] += 1
    return {"id": "f%d" % _mid[0], "kind": "members", "mode": mode, "level": "[%s].[%s]" % (dim, level),
            "hierarchy": "[%s]" % dim, "caption": level,
            "members": [{"u": "[%s].[%s]" % (dim, v) if not v.startswith("[") else v, "c": v.split("].[")[-1].strip("[]")}
                        for v in values]}


def top_n(dim, level, count, measure):
    _mid[0] += 1
    return {"id": "f%d" % _mid[0], "kind": "topN", "mode": "top", "count": count, "measure": "[Measures].[%s]" % measure,
            "level": "[%s].[%s]" % (dim, level), "hierarchy": "[%s]" % dim, "caption": level}


def analysis(title, description, catalog, cube, rows, measures, view, columns=None, filters=None, **opts):
    o = dict(OPTIONS)
    o.update(opts)
    return {"version": 1, "kind": "analysis", "title": title, "description": description, "catalog": catalog,
            "cube": cube, "rows": rows, "columns": columns or [], "measures": measures, "filters": filters or [],
            "view": view, "options": o}


PCT = {"category": "percent", "decimals": 1}
USD0 = {"category": "currency", "decimals": 0, "currencySymbol": "$"}
USDM = {"category": "currency", "decimals": 1, "currencySymbol": "$", "scale": "M"}
NUM0 = {"category": "number", "decimals": 0}
NUM1 = {"category": "number", "decimals": 1}


# ---------- metadata report helpers ----------

def rc(model, table, column, caption, data_type, agg="NONE", summary="NONE", category=None, fmt=None, sort=None,
       width=None):
    c = {"id": "c_%s_%s_%s" % (table.lower(), column.lower(), agg.lower()),
         "column": "LC_%s_%s_%s%s" % (model, table, column, "" if agg == "NONE" else "_" + agg),
         "category": "BC_%s_%s" % (model, re.sub("[^A-Z0-9]+", "_", category.upper())),
         "caption": caption, "dataType": data_type, "aggregation": agg, "summary": summary}
    if fmt:
        c["format"] = fmt
    if sort:
        c["sort"] = sort
    if width:
        c["width"] = width
    return c


def rg(model, table, column, caption, category, data_type="STRING", sort="ASC"):
    return {"id": "g_%s_%s" % (table.lower(), column.lower()), "column": "LC_%s_%s_%s" % (model, table, column),
            "category": "BC_%s_%s" % (model, re.sub("[^A-Z0-9]+", "_", category.upper())), "caption": caption,
            "dataType": data_type, "sort": sort, "showSummary": True}


def rf(model, table, column, caption, category, op, values, data_type="STRING", prompt=None):
    f = {"id": "f_%s_%s" % (table.lower(), column.lower()), "column": "LC_%s_%s_%s" % (model, table, column),
         "category": "BC_%s_%s" % (model, re.sub("[^A-Z0-9]+", "_", category.upper())), "caption": caption,
         "dataType": data_type, "op": op, "values": values}
    if prompt:
        f["prompt"] = prompt
    return f


def report(title, description, domain, model, model_name, columns, groups=None, filters=None, template="banded",
           hide_details=False, subtitle=None, landscape=False, charts=None):
    opts = {"distinct": False, "rowLimit": 5000, "pageSize": 50, "template": template, "showGrandTotal": True,
            "showRowNumbers": False, "bands": {"title": True,
                                              "footer": {"left": {"token": "title"}, "center": {"token": "date"},
                                                         "right": {"token": "page"}, "pages": "all"}}}
    if hide_details:
        opts["hideDetails"] = True
    if subtitle:
        opts["subtitle"] = subtitle
    if landscape:
        opts["page"] = {"size": "LETTER", "orientation": "landscape", "unit": "in",
                        "margins": {"top": 0.5, "right": 0.5, "bottom": 0.5, "left": 0.5}}
    r = {"version": 1, "kind": "report", "title": title, "description": description, "domain": domain,
         "model": "BV_" + model, "modelName": model_name, "columns": columns, "groups": groups or [],
         "filters": filters or [], "options": opts}
    if charts:
        r["charts"] = charts
    return r


def widget(i, wtype, title, x, y, w, h, path=None, view=None, text=None):
    d = {"id": "w%d" % i, "type": wtype, "title": title, "showTitle": wtype != "text", "x": x, "y": y, "w": w, "h": h}
    if path:
        d["path"] = path
    if view:
        d["viewOverride"] = view
    if text:
        d["text"] = text
    return d


def dashboard(title, description, theme, widgets):
    return {"version": 1, "kind": "dashboard", "title": title, "description": description, "theme": theme,
            "rowHeight": 40, "widgets": widgets, "parameters": []}


# ====================================================================== healthcare

def healthcare_docs():
    base = "public/Meridian Health"
    a, r = base + "/Analyses", base + "/Reports"
    C = "Healthcare"
    docs = {}
    docs[a + "/Encounter Volume by Setting.xview"] = analysis(
        "Encounter Volume by Setting", "Encounters per year by care setting: telehealth settling after 2022, ED and "
        "inpatient growing with the population.", C, "Encounters",
        [lvl("Date", "Year")], [mea("Encounters", fmt=NUM0)], "stackedColumn",
        columns=[lvl("Encounter Type", "Encounter Type")])
    docs[a + "/Readmission Rate by Diagnosis.xview"] = analysis(
        "Readmission Rate by Diagnosis", "30-day readmission rate for the ten diagnoses with the most admissions.", C,
        "Encounters", [lvl("Primary Diagnosis", "Diagnosis")],
        [mea("Admissions", fmt=NUM0), mea("Readmission Rate", fmt=PCT, cond="scale-gyr", sort="DESC"),
         mea("Avg Length of Stay", fmt=NUM1)], "table",
        filters=[top_n("Primary Diagnosis", "Diagnosis", 10, "Admissions")])
    docs[a + "/Encounters by State.xview"] = analysis(
        "Encounters by State", "Where Meridian's encounters happen: facility states on a US map.", C, "Encounters",
        [lvl("Facility", "State")], [mea("Encounters", fmt=NUM0), mea("Net Revenue", fmt=USDM)], "usmap")
    docs[a + "/Payer Mix and Denials.xview"] = analysis(
        "Payer Mix and Denials", "Net revenue, margin and claim denial rate by payer type and payer.", C, "Encounters",
        [lvl("Payer", "Payer Type"), lvl("Payer", "Payer")],
        [mea("Encounters", fmt=NUM0), mea("Net Revenue", fmt=USD0), mea("Margin %", fmt=PCT, cond="scale-ryg"),
         mea("Denial Rate", fmt=PCT, cond="bar-red")], "table")
    docs[a + "/ED Wait Time Trend.xview"] = analysis(
        "ED Wait Time Trend", "Average door-to-provider minutes by quarter and region: winter peaks, slow improvement.",
        C, "Encounters", [lvl("Date", "Year"), lvl("Date", "Quarter")], [mea("Avg ED Wait (min)", fmt=NUM1)], "line",
        columns=[lvl("Facility", "Region")], filters=[members("Encounter Type", "Encounter Type", ["Emergency"])])
    docs[a + "/Diabetes and Obesity Therapy Trends.xview"] = analysis(
        "Diabetes and Obesity Therapy Trends", "Orders by year for GLP-1 / GIP agonists, SGLT2 inhibitors, metformin "
        "and insulin.", C, "Medications", [lvl("Date", "Year")], [mea("Orders", fmt=NUM0)], "line",
        columns=[lvl("Drug", "Drug Class")],
        filters=[members("Drug", "Drug Class", ["GLP-1 receptor agonist", "GIP/GLP-1 receptor agonist",
                                                "SGLT2 inhibitor", "Biguanide", "Long-acting insulin"])])
    docs[a + "/Lab Abnormal Rates.xview"] = analysis(
        "Lab Abnormal Rates", "Result volume, abnormal and critical rates and turnaround by lab test.", C,
        "Lab Results", [lvl("Lab Test", "Lab Category"), lvl("Lab Test", "Lab Test")],
        [mea("Results", fmt=NUM0), mea("Abnormal Rate", fmt=PCT, cond="scale-gyr"), mea("Critical Results", fmt=NUM0),
         mea("Avg Turnaround (hrs)", fmt=NUM1)], "table")

    E = "ENCOUNTERS"
    D = "healthcare.xmi"  # the platform stores imported domain ids with .xmi appended
    docs[r + "/Inpatient Discharge Register.xtable"] = report(
        "Inpatient Discharge Register", "Inpatient stays by facility with diagnosis, length of stay, disposition, "
        "readmission flag and charges.", D, E, "Encounters", [
            rc(E, "ENCOUNTER", "DISCHARGE_DATE", "Discharged", "DATE", category="Encounter", sort="DESC"),
            rc(E, "PATIENT", "MRN", "MRN", "STRING", category="Patient"),
            rc(E, "DIAGNOSIS", "DIAGNOSIS_DESC", "Primary Diagnosis", "STRING", category="Primary Diagnosis", width=260),
            rc(E, "ENCOUNTER", "LENGTH_OF_STAY", "LOS (days)", "NUMERIC", "SUM", "AVERAGE", category="Utilization",
               fmt=NUM1),
            rc(E, "ENCOUNTER", "DISCHARGE_DISPOSITION", "Disposition", "STRING", category="Encounter"),
            rc(E, "ENCOUNTER", "IS_READMITTED_30D", "Readmitted (30d)", "NUMERIC", "SUM", "SUM", category="Utilization",
               fmt=NUM0),
            rc(E, "ENCOUNTER", "TOTAL_CHARGES", "Charges", "NUMERIC", "SUM", "SUM", category="Financials", fmt=USD0)],
        groups=[rg(E, "FACILITY", "FACILITY_NAME", "Facility", "Facility")],
        filters=[rf(E, "ENCOUNTER", "ENCOUNTER_TYPE", "Encounter Type", "Encounter", "EQUAL", ["Inpatient"]),
                 rf(E, "DIM_DATE", "YEAR_ID", "Year", "Admit Date", "IN", ["2026"], "NUMERIC",
                    prompt={"label": "Year", "multi": True, "control": "dropdown"})],
        landscape=True, subtitle="Meridian Health - inpatient discharges")
    docs[r + "/Denied Claims Worklist.xtable"] = report(
        "Denied Claims Worklist", "Denied and appealed claims by payer type with the denial reason, for revenue cycle "
        "follow-up.", D, E, "Encounters", [
            rc(E, "ENCOUNTER", "ENCOUNTER_ID", "Encounter", "NUMERIC", category="Encounter"),
            rc(E, "ENCOUNTER", "ADMIT_DATE", "Service Date", "DATE", category="Encounter", sort="DESC"),
            rc(E, "PAYER", "PAYER_NAME", "Payer", "STRING", category="Payer"),
            rc(E, "ENCOUNTER", "ENCOUNTER_TYPE", "Setting", "STRING", category="Encounter"),
            rc(E, "ENCOUNTER", "CLAIM_STATUS", "Status", "STRING", category="Encounter"),
            rc(E, "ENCOUNTER", "DENIAL_REASON", "Denial Reason", "STRING", category="Encounter", width=220),
            rc(E, "ENCOUNTER", "TOTAL_CHARGES", "Charges", "NUMERIC", "SUM", "SUM", category="Financials", fmt=USD0),
            rc(E, "ENCOUNTER", "ALLOWED_AMOUNT", "Expected (allowed)", "NUMERIC", "SUM", "SUM", category="Financials",
               fmt=USD0)],
        groups=[rg(E, "PAYER", "PAYER_TYPE", "Payer Type", "Payer")],
        filters=[rf(E, "ENCOUNTER", "CLAIM_STATUS", "Claim Status", "Encounter", "IN", ["Denied", "Appealed"])],
        landscape=True)
    L = "LAB_RESULTS"
    docs[r + "/Critical Lab Results.xtable"] = report(
        "Critical Lab Results", "Lab results outside critical limits, by facility.", D, L, "Lab Results", [
            rc(L, "DIM_DATE", "FULL_DATE", "Result Date", "DATE", category="Result Date", sort="DESC"),
            rc(L, "PATIENT", "MRN", "MRN", "STRING", category="Patient"),
            rc(L, "LAB_TEST", "LAB_TEST_NAME", "Test", "STRING", category="Lab Test"),
            rc(L, "LAB_RESULT", "RESULT_VALUE", "Value", "NUMERIC", category="Result", fmt={"category": "number", "decimals": 2}),
            rc(L, "LAB_TEST", "UNIT", "Unit", "STRING", category="Lab Test"),
            rc(L, "LAB_TEST", "REF_LOW", "Ref Low", "NUMERIC", category="Lab Test"),
            rc(L, "LAB_TEST", "REF_HIGH", "Ref High", "NUMERIC", category="Lab Test")],
        groups=[rg(L, "FACILITY", "FACILITY_NAME", "Facility", "Facility")],
        filters=[rf(L, "LAB_RESULT", "ABNORMAL_FLAG", "Result Flag", "Result", "EQUAL", ["Critical"])],
        template="compact")
    docs[r + "/Service Line Financial Summary.xtable"] = report(
        "Service Line Financial Summary", "Encounters, charges, net payments and direct cost by service line and "
        "department.", D, E, "Encounters", [
            rc(E, "DEPARTMENT", "DEPARTMENT_NAME", "Department", "STRING", category="Department"),
            rc(E, "ENCOUNTER", "ENCOUNTER_COUNT", "Encounters", "NUMERIC", "SUM", "SUM", category="Utilization", fmt=NUM0),
            rc(E, "ENCOUNTER", "TOTAL_CHARGES", "Charges", "NUMERIC", "SUM", "SUM", category="Financials", fmt=USD0),
            rc(E, "ENCOUNTER", "PAID_AMOUNT", "Payer Paid", "NUMERIC", "SUM", "SUM", category="Financials", fmt=USD0),
            rc(E, "ENCOUNTER", "DIRECT_COST", "Direct Cost", "NUMERIC", "SUM", "SUM", category="Financials", fmt=USD0)],
        groups=[rg(E, "DEPARTMENT", "SERVICE_LINE", "Service Line", "Department")],
        filters=[rf(E, "DIM_DATE", "YEAR_ID", "Year", "Admit Date", "IN", ["2025"], "NUMERIC",
                    prompt={"label": "Year", "multi": True, "control": "dropdown"})],
        template="corporate")

    docs[base + "/Meridian Health Overview.xboard"] = dashboard(
        "Meridian Health Overview", "Volume, quality, access and revenue cycle at a glance.", "light", [
            widget(1, "text", "About", 0, 0, 12, 2, text="Meridian Health: a synthetic multi-state health system, "
                   "January 2022 to November 2026."),
            widget(2, "analysis", "Encounter volume by setting", 0, 2, 6, 7, a + "/Encounter Volume by Setting.xview"),
            widget(3, "analysis", "Encounters by state", 6, 2, 6, 7, a + "/Encounters by State.xview"),
            widget(4, "analysis", "Readmission rate, top diagnoses", 0, 9, 6, 7, a + "/Readmission Rate by Diagnosis.xview"),
            widget(5, "analysis", "ED wait time trend", 6, 9, 6, 7, a + "/ED Wait Time Trend.xview"),
            widget(6, "analysis", "Payer mix and denials", 0, 16, 12, 8, a + "/Payer Mix and Denials.xview"),
        ])
    return docs


# ====================================================================== saas

def saas_docs():
    base = "public/Flowboard SaaS"
    a, r = base + "/Analyses", base + "/Reports"
    C = "SaaS"
    docs = {}
    docs[a + "/MRR by Plan.xview"] = analysis(
        "MRR by Plan", "Closing MRR by quarter and plan: the 2024 Business plan launch and enterprise expansion.", C,
        "Revenue", [lvl("Month", "Year"), lvl("Month", "Quarter")], [mea("MRR", fmt=USD0)], "stackedArea",
        columns=[lvl("Plan", "Plan")])
    docs[a + "/MRR Movements.xview"] = analysis(
        "MRR Movements", "New, expansion, reactivation, contraction and churned MRR by year, and the quick ratio.", C,
        "Revenue", [lvl("Month", "Year")],
        [mea("New MRR", fmt=USD0), mea("Expansion MRR", fmt=USD0), mea("Reactivation MRR", fmt=USD0),
         mea("Contraction MRR", fmt=USD0), mea("Churned MRR", fmt=USD0), mea("Net New MRR", fmt=USD0),
         mea("Quick Ratio", fmt={"category": "number", "decimals": 2})], "table")
    docs[a + "/Logo Churn by Segment.xview"] = analysis(
        "Logo Churn by Segment", "Average monthly logo churn by segment and year: note the 2025 price-increase bump.",
        C, "Revenue", [lvl("Segment", "Segment")],
        [mea("Monthly Logo Churn", fmt={"category": "percent", "decimals": 2}, cond="scale-gyr")],
        "table", columns=[lvl("Month", "Year")])
    docs[a + "/ARR by Country.xview"] = analysis(
        "ARR by Country", "Current ARR by customer country.", C, "Revenue", [lvl("Geography", "Country")],
        [mea("ARR", fmt=USD0), mea("Active Accounts", fmt=NUM0)], "geomap")
    docs[a + "/Trial Conversion by Channel.xview"] = analysis(
        "Trial Conversion by Channel", "Trials and conversion rate by acquisition channel.", C, "Trials",
        [lvl("Channel", "Channel")], [mea("Trials", fmt=NUM0, sort="DESC"), mea("Conversion Rate", fmt=PCT)], "combo")
    docs[a + "/Support SLA by Priority.xview"] = analysis(
        "Support SLA by Priority", "Ticket volume, first response, SLA attainment and CSAT by priority and year.", C,
        "Support", [lvl("Priority", "Priority")],
        [mea("Tickets", fmt=NUM0), mea("Avg First Response (hrs)", fmt=NUM1),
         mea("SLA Attainment", fmt=PCT, cond="scale-ryg"), mea("Avg CSAT", fmt={"category": "number", "decimals": 2})],
        "table", columns=[lvl("Date", "Year")])
    docs[a + "/AI Feature Adoption.xview"] = analysis(
        "AI Feature Adoption", "AI actions and AI actions per active user by quarter since the 2024 launch.", C,
        "Product Usage", [lvl("Month", "Year"), lvl("Month", "Quarter")],
        [mea("AI Actions", fmt=NUM0), mea("AI Actions per User", fmt=NUM1)], "combo",
        filters=[members("Month", "Year", ["2024", "2025", "2026"])])

    A = "ACCOUNTS"
    D = "saas.xmi"
    docs[r + "/Account Health Register.xtable"] = report(
        "Account Health Register", "Active accounts by segment, least healthy first: plan, MRR, seats, owner.", D, A,
        "Accounts", [
            rc(A, "ACCOUNT", "ACCOUNT_NAME", "Account", "STRING", category="Account", width=220),
            rc(A, "PLAN", "PLAN_NAME", "Plan", "STRING", category="Current Plan"),
            rc(A, "ACCOUNT", "HEALTH_SCORE", "Health", "NUMERIC", category="Account", sort="ASC"),
            rc(A, "ACCOUNT", "CURRENT_MRR", "MRR", "NUMERIC", "SUM", "SUM", category="Measures", fmt=USD0),
            rc(A, "ACCOUNT", "CURRENT_SEATS", "Seats", "NUMERIC", "SUM", "SUM", category="Measures", fmt=NUM0),
            rc(A, "SALES_REP", "REP_NAME", "Owner", "STRING", category="Account Owner"),
            rc(A, "ACCOUNT", "COUNTRY", "Country", "STRING", category="Account")],
        groups=[rg(A, "ACCOUNT", "SEGMENT", "Segment", "Account")],
        filters=[rf(A, "ACCOUNT", "STATUS", "Account Status", "Account", "EQUAL", ["Active"])], landscape=True)
    docs[r + "/Churned Accounts by Reason.xtable"] = report(
        "Churned Accounts by Reason", "Churned accounts grouped by churn reason, with lifetime revenue.", D, A,
        "Accounts", [
            rc(A, "ACCOUNT", "ACCOUNT_NAME", "Account", "STRING", category="Account", width=220),
            rc(A, "ACCOUNT", "SEGMENT", "Segment", "STRING", category="Account"),
            rc(A, "ACCOUNT", "CHURN_DATE", "Churned", "DATE", category="Account", sort="DESC"),
            rc(A, "ACCOUNT", "COHORT_YEAR", "Cohort", "NUMERIC", category="Account"),
            rc(A, "ACCOUNT", "LIFETIME_REVENUE", "Lifetime Revenue", "NUMERIC", "SUM", "SUM", category="Measures",
               fmt=USD0)],
        groups=[rg(A, "ACCOUNT", "CHURN_REASON", "Churn Reason", "Account")],
        filters=[rf(A, "ACCOUNT", "STATUS", "Account Status", "Account", "EQUAL", ["Churned"])])
    I = "INVOICES"
    docs[r + "/Failed and Overdue Invoices.xtable"] = report(
        "Failed and Overdue Invoices", "Invoices needing collection follow-up, by payment method.", D, I, "Invoices", [
            rc(I, "INVOICE", "INVOICE_NUMBER", "Invoice", "STRING", category="Invoice"),
            rc(I, "INVOICE", "INVOICE_DATE", "Date", "DATE", category="Invoice", sort="DESC"),
            rc(I, "ACCOUNT", "ACCOUNT_NAME", "Account", "STRING", category="Account", width=220),
            rc(I, "INVOICE", "STATUS", "Status", "STRING", category="Invoice"),
            rc(I, "INVOICE", "TOTAL", "Total", "NUMERIC", "SUM", "SUM", category="Measures",
               fmt={"category": "currency", "decimals": 2, "currencySymbol": "$"})],
        groups=[rg(I, "INVOICE", "PAYMENT_METHOD", "Payment Method", "Invoice")],
        filters=[rf(I, "INVOICE", "STATUS", "Invoice Status", "Invoice", "IN", ["Failed", "Overdue", "Open"])],
        template="compact")

    docs[base + "/Flowboard SaaS Metrics.xboard"] = dashboard(
        "Flowboard SaaS Metrics", "Revenue, retention, acquisition and support for the board deck.", "slate", [
            widget(1, "text", "About", 0, 0, 12, 2, text="Flowboard: a synthetic B2B SaaS company, "
                   "January 2022 to November 2026. MRR and ARR show the closing month of each period."),
            widget(2, "analysis", "MRR by plan", 0, 2, 8, 8, a + "/MRR by Plan.xview"),
            widget(3, "analysis", "Logo churn by segment", 8, 2, 4, 8, a + "/Logo Churn by Segment.xview"),
            widget(4, "analysis", "MRR movements", 0, 10, 12, 6, a + "/MRR Movements.xview"),
            widget(5, "analysis", "Trial conversion by channel", 0, 16, 6, 8, a + "/Trial Conversion by Channel.xview"),
            widget(6, "analysis", "ARR by country", 6, 16, 6, 8, a + "/ARR by Country.xview"),
        ])
    return docs


RETAIL = "public/Retail"   # CWBA-525: the folder says "Retail", never the company's working name (retail.NAME)


def retail_docs():
    base = RETAIL
    a, r = base + "/Analyses", base + "/Reports"
    C = "Retail"
    docs = {}
    docs[a + "/Sales by Channel.xview"] = analysis(
        "Sales by Channel", "Net sales by quarter, stores and web shop: the November-December peak and the web shop's "
        "growing share.", C, "Sales", [lvl("Date", "Year"), lvl("Date", "Quarter")], [mea("Net Sales", fmt=USD0)],
        "stackedColumn", columns=[lvl("Channel", "Channel")])
    docs[a + "/Promotions and Margin.xview"] = analysis(
        "Promotions and Margin", "Each promotion's net sales, discount and gross margin: the deeper the discount, "
        "the thinner the margin.", C, "Sales", [lvl("Promotion", "Promotion")],
        [mea("Net Sales", fmt=USD0, sort="DESC"), mea("Discount %", fmt=PCT), mea("Gross Margin %", fmt=PCT, cond="scale-ryg")],
        "table")
    docs[a + "/Return Rate by Category.xview"] = analysis(
        "Return Rate by Category", "Share of order lines returned, by category, in stores and on the web.", C, "Sales",
        [lvl("Product", "Category")], [mea("Return Rate", fmt=PCT, cond="scale-gyr")], "table",
        columns=[lvl("Channel", "Channel")])
    docs[a + "/Patio Heater Supply.xview"] = analysis(
        "Patio Heater Supply", "Patio heaters sold and stock-out days by month, 2022-2024: the autumn 2023 supply gap.",
        C, "Stock", [lvl("Month", "Year"), lvl("Month", "Month")],
        [mea("Units Sold", fmt=NUM0), mea("Stock-out Days", fmt=NUM0)], "combo",
        filters=[members("Product", "Category", ["[Product].[Outdoor Living].[Patio Heaters]"]),
                 members("Month", "Year", ["2022", "2023", "2024"])])
    docs[a + "/Sales by State.xview"] = analysis(
        "Sales by State", "Where the customers are: net sales by customer state on a US map.", C, "Sales",
        [lvl("Customer", "State")], [mea("Net Sales", fmt=USD0), mea("Customers", fmt=NUM0)], "usmap")
    docs[a + "/Loyalty Tiers.xview"] = analysis(
        "Loyalty Tiers", "Customers and net sales per customer by loyalty tier: Platinum customers are few and spend more "
        "than eight times as much as members, in more orders of about the same size.", C, "Sales", [lvl("Loyalty Tier", "Loyalty Tier")],
        [mea("Customers", fmt=NUM0), mea("Sales per Customer", fmt=USD0), mea("Average Order Value", fmt=USD0)], "table")

    D = "retail.xmi"
    S = "SALES"
    docs[r + "/Top Products.xtable"] = report(
        "Top Products", "Products by net sales within each department: units, net sales, margin and returns.", D, S,
        "Sales", [
            rc(S, "PRODUCT", "CATEGORY_NAME", "Category", "STRING", category="Product"),
            rc(S, "PRODUCT", "PRODUCT_NAME", "Product", "STRING", category="Product", width=240),
            rc(S, "PRODUCT", "BRAND", "Brand", "STRING", category="Product"),
            rc(S, "ORDER_LINE", "QUANTITY", "Units", "NUMERIC", "SUM", "SUM", category="Measures", fmt=NUM0),
            rc(S, "ORDER_LINE", "LINE_TOTAL", "Net Sales", "NUMERIC", "SUM", "SUM", category="Measures", fmt=USD0,
               sort="DESC"),
            rc(S, "ORDER_LINE", "LINE_COST", "Cost", "NUMERIC", "SUM", "SUM", category="Measures", fmt=USD0),
            rc(S, "ORDER_LINE", "RETURNED", "Returned Lines", "NUMERIC", "SUM", "SUM", category="Measures", fmt=NUM0)],
        groups=[rg(S, "PRODUCT", "DEPARTMENT", "Department", "Product")], landscape=True)
    K = "STOCK"
    docs[r + "/Stock-outs.xtable"] = report(
        "Stock-outs", "Months in which a product ran out in a warehouse, by warehouse: days out and units sold.", D, K,
        "Stock", [
            rc(K, "DIM_MONTH", "YEAR_MONTH", "Month", "STRING", category="Month", sort="ASC"),
            rc(K, "PRODUCT", "PRODUCT_NAME", "Product", "STRING", category="Product", width=240),
            rc(K, "PRODUCT", "CATEGORY_NAME", "Category", "STRING", category="Product"),
            rc(K, "STOCK_MONTH", "STOCKOUT_DAYS", "Stock-out Days", "NUMERIC", "SUM", "SUM", category="Measures",
               fmt=NUM0),
            rc(K, "STOCK_MONTH", "SOLD", "Units Sold", "NUMERIC", "SUM", "SUM", category="Measures", fmt=NUM0)],
        groups=[rg(K, "WAREHOUSE", "WAREHOUSE_NAME", "Warehouse", "Warehouse")],
        filters=[rf(K, "STOCK_MONTH", "STOCKOUT_DAYS", "Stock-out Days in Month", "Stock Month", "GT", ["0"],
                    data_type="NUMERIC")],
        template="compact")
    R = "RETURNS"
    docs[r + "/Returns by Reason.xtable"] = report(
        "Returns by Reason", "Returned lines grouped by reason: product, channel, refund and whether it was restocked.",
        D, R, "Returns", [
            rc(R, "DIM_DATE", "FULL_DATE", "Returned", "DATE", category="Return Date", sort="DESC"),
            rc(R, "PRODUCT", "PRODUCT_NAME", "Product", "STRING", category="Product", width=240),
            rc(R, "RETURN_LINE", "CHANNEL", "Channel", "STRING", category="Return"),
            rc(R, "RETURN_LINE", "RESTOCKED", "Restocked", "STRING", category="Return"),
            rc(R, "RETURN_LINE", "REFUND_AMOUNT", "Refund", "NUMERIC", "SUM", "SUM", category="Measures",
               fmt={"category": "currency", "decimals": 2, "currencySymbol": "$"})],
        groups=[rg(R, "RETURN_LINE", "REASON", "Return Reason", "Return")])

    docs[base + "/Retail Overview.xboard"] = dashboard(
        "%s Overview" % retail.COMPANY, "Sales, channels, promotions, returns and supply at a glance.", "light", [
            widget(1, "text", "About", 0, 0, 12, 2, text="%s: a synthetic home, garden and outdoor retailer with stores "
                   "and a web shop, January 2022 to November 2026." % retail.COMPANY),
            widget(2, "analysis", "Sales by channel", 0, 2, 8, 8, a + "/Sales by Channel.xview"),
            widget(3, "analysis", "Loyalty tiers", 8, 2, 4, 8, a + "/Loyalty Tiers.xview"),
            widget(4, "analysis", "Promotions and margin", 0, 10, 6, 8, a + "/Promotions and Margin.xview"),
            widget(5, "analysis", "Return rate by category", 6, 10, 6, 8, a + "/Return Rate by Category.xview"),
            widget(6, "analysis", "Patio heater supply", 0, 18, 6, 8, a + "/Patio Heater Supply.xview"),
            widget(7, "analysis", "Sales by state", 6, 18, 6, 8, a + "/Sales by State.xview"),
        ])
    return docs


# ====================================================================== manifest

def entity(path, title, folder, description=None):
    name = path.rsplit("/", 1)[-1]
    desc = ' description="%s"' % xml_attr(description) if description else ""
    return """    <ExportManifestEntity path="%s">
        <ExportManifestProperty>
            <EntityMetaData name="%s" createdDate="%s" isFolder="%s" path="%s" isHidden="false" locale="en_US"%s title="%s"/>
        </ExportManifestProperty>
        <ExportManifestProperty>
            <EntityAcl>
                <entriesInheriting>true</entriesInheriting>
                <owner>admin</owner>
                <ownerType>USER</ownerType>
            </EntityAcl>
        </ExportManifestProperty>
    </ExportManifestEntity>
""" % (xml_attr(path), xml_attr(name), CREATED, "true" if folder else "false", xml_attr(path), desc, xml_attr(title))


def xml_attr(s):
    return s.replace("&", "&amp;").replace('"', "&quot;").replace("<", "&lt;").replace(">", "&gt;")


FOLDER_DESC = {
    "public/Meridian Health": "Sample analyses, reports and a dashboard on synthetic health system data (Healthcare connection).",
    "public/Flowboard SaaS": "Sample analyses, reports and a dashboard on synthetic SaaS company data (SaaS connection).",
    RETAIL: "Sample analyses, reports and a dashboard on synthetic retail data (Retail connection).",
}


# CWBA-445: reports made in the web Report Designer. The .prpt files are kept as they are (nothing here writes them);
# only their manifest entries are. The server shows the description in the file (Report properties); keep both the same.
PRPTS = {
    "public/Meridian Health/Reports/Encounter Summary.prpt":
        "Encounters, days of stay, charges and payments by region, facility and department for one admission year.",
    "public/Meridian Health/Reports/Lab Results Review.prpt":
        "Lab results that need attention, by category, test, flag and date, with colours for abnormal values.",
    "public/Meridian Health/Reports/Patient Sheet.prpt":
        "One page about one patient: details, a barcode and the list of visits.",
    "public/Flowboard SaaS/Reports/MRR Review.prpt":
        "Monthly recurring revenue on one page: summary figures, two charts and a table with sparklines.",
    "public/Flowboard SaaS/Reports/Support Tickets.prpt":
        "One customer's support tickets, grouped by priority, with service level results.",
    "public/Flowboard SaaS/Reports/Customer Health.prpt":
        "Survey answers per customer, with a link from each customer to its tickets.",
    "public/Flowboard SaaS/Reports/Chart Gallery.prpt":
        "All 17 chart types on the same four rows.",
}


def main():
    docs = {}
    docs.update(healthcare_docs())
    docs.update(saas_docs())
    docs.update(retail_docs())
    folders = set()
    for path, doc in docs.items():
        full = os.path.join(SAMPLES, *path.split("/"))
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "w", encoding="utf-8", newline="\n") as f:
            json.dump(doc, f, indent=2)
            f.write("\n")
        parts = path.split("/")
        for i in range(2, len(parts)):
            folders.add("/".join(parts[:i]))
    for path in PRPTS:
        if not os.path.isfile(os.path.join(SAMPLES, *path.split("/"))):
            raise SystemExit("missing " + path)
    entries = "".join(entity(f, f.rsplit("/", 1)[-1], True, FOLDER_DESC.get(f)) for f in sorted(folders))
    entries += "".join(entity(p, d["title"], False, d.get("description")) for p, d in sorted(docs.items()))
    entries += "".join(entity(p, p.rsplit("/", 1)[-1][:-len(".prpt")], False, d) for p, d in sorted(PRPTS.items()))

    mpath = os.path.join(SAMPLES, "exportManifest.xml")
    with open(mpath, encoding="utf-8") as f:
        manifest = f.read()
    begin, end = "    <!-- BEGIN studio samples (studio_samples.py) -->\n", "    <!-- END studio samples -->\n"
    if begin in manifest:
        manifest = manifest[:manifest.index(begin)] + manifest[manifest.index(end) + len(end):]
    anchor = manifest.index("    <ExportManifestMondrian ")
    manifest = manifest[:anchor] + begin + entries + end + manifest[anchor:]
    with open(mpath, "w", encoding="utf-8") as f:
        f.write(manifest)
    print("wrote %d documents in %d folders" % (len(docs), len(folders)))


if __name__ == "__main__":
    main()
