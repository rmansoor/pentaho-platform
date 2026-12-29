# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Business models for the healthcare, saas and retail metadata domains (Pentaho Metadata .xmi), as a JSON spec.

MetadataBuilder.java turns the spec into a Domain with the pentaho-metadata API and writes the .xmi.
Column types come from the generator's own table definitions, so the models can't drift from the data.

Spec shape:
  {domainId, name, description, connection, tables: {TABLE: [[column, type], ...]},
   models: [{id, name, description, tables: [...], joins: [[from, fromCol, to, toCol, type]],
             categories: [{name, columns: [[table, column, label, aggregation, mask]]}]}]}
type: STRING | NUMERIC | DATE | BOOLEAN. aggregation: NONE | SUM | AVERAGE | COUNT | COUNT_DISTINCT | MINIMUM | MAXIMUM.
join type: N:1 (inner: only rows with a match) or 0:N (left outer: every row of the first table, with or without a
match in the second; Pentaho Metadata's _0_N, CWBA-510).
"""

import json
import random

import healthcare
import retail
import saas


def sql_type(t):
    t = t.upper()
    if t.startswith(("VARCHAR", "CHAR", "LONGVARCHAR")):
        return "STRING"
    if t.startswith(("DATE", "TIMESTAMP")):
        return "DATE"
    if t.startswith("BOOLEAN"):
        return "BOOLEAN"
    return "NUMERIC"


ACRONYMS = {"Id": "ID", "Icd10": "ICD-10", "Mrn": "MRN", "Npi": "NPI", "Ed": "ED", "Icu": "ICU", "Mrr": "MRR",
            "Arr": "ARR", "Api": "API", "Ai": "AI", "Csat": "CSAT", "Nps": "NPS", "Sla": "SLA", "Gb": "GB",
            "Pcp": "PCP", "Poa": "POA", "Ref": "Ref", "Qtr": "Quarter", "Pct": "%"}


def label(col):
    words = [w.capitalize() for w in col.split("_")]
    return " ".join(ACRONYMS.get(w, w) for w in words)


def table_defs(script):
    return {t.name: [[c[0], sql_type(c[1])] for c in t.columns] for t in script.tables}


def cat(name, table, *cols):
    """cols: column name, or (column, label), or (column, label, aggregation, mask)"""
    out = []
    for c in cols:
        if isinstance(c, str):
            c = (c,)
        col = c[0]
        out.append([table, col, c[1] if len(c) > 1 and c[1] else label(col), c[2] if len(c) > 2 else "NONE",
                    c[3] if len(c) > 3 else None])
    return {"name": name, "columns": out}


M = "#,##0"
USD = "$#,##0"
USD2 = "$#,##0.00"
D1 = "#,##0.0"
D2 = "#,##0.00"
# Ids and years: without a mask a report shows them as 25,722 and 2,024. The report's own format can't change that, as
# a Quick report's fields take the metadata's formatting (allow-metadata-attributes).
PLAIN = "0"

DATE_COLS = ["FULL_DATE", ("YEAR_ID", "Year"), ("QTR_NAME", "Quarter"), ("MONTH_DESC", "Month"),
             ("YEAR_MONTH", "Year-Month"), ("WEEK_OF_YEAR", "Week of Year"), ("DAY_NAME", "Day of Week"),
             ("IS_WEEKEND", "Weekend")]
FACILITY_COLS = [("FACILITY_NAME", "Facility"), "FACILITY_TYPE", "REGION", ("STATE_NAME", "State"), "CITY",
                 "LICENSED_BEDS"]


def healthcare_spec():
    s = healthcare.build(random.Random(1), patients=40)
    patient = ["MRN", ("FIRST_NAME", "Patient First Name"), ("LAST_NAME", "Patient Last Name"), "GENDER",
               "BIRTH_YEAR", "RACE", "ETHNICITY", "PREFERRED_LANGUAGE", "MARITAL_STATUS", ("CITY", "Patient City"),
               ("STATE", "Patient State"), "SMOKING_STATUS", "RISK_TIER", ("RISK_SCORE", "Risk Score", "AVERAGE", "0.000"),
               ("CHRONIC_CONDITION_COUNT", "Chronic Conditions", "SUM", M)]
    provider = [("PROVIDER_NAME", "Provider"), "CREDENTIAL", "SPECIALTY", "NPI"]
    models = [
        {"id": "ENCOUNTERS", "name": "Encounters",
         "description": "One row per patient encounter: setting, dates, facility, provider, primary diagnosis, "
                        "outcomes and claim financials.",
         "tables": ["ENCOUNTER", "DIM_DATE", "PATIENT", "FACILITY", "DEPARTMENT", "PROVIDER", "PAYER", "DIAGNOSIS"],
         "joins": [["ENCOUNTER", "ADMIT_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["ENCOUNTER", "PATIENT_ID", "PATIENT", "PATIENT_ID", "N:1"],
                   ["ENCOUNTER", "FACILITY_ID", "FACILITY", "FACILITY_ID", "N:1"],
                   ["ENCOUNTER", "DEPARTMENT_ID", "DEPARTMENT", "DEPARTMENT_ID", "N:1"],
                   ["ENCOUNTER", "PROVIDER_ID", "PROVIDER", "PROVIDER_ID", "N:1"],
                   ["ENCOUNTER", "PAYER_ID", "PAYER", "PAYER_ID", "N:1"],
                   ["ENCOUNTER", "PRIMARY_ICD10_CODE", "DIAGNOSIS", "ICD10_CODE", "N:1"]],
         "categories": [
             cat("Encounter", "ENCOUNTER", ("ENCOUNTER_ID", "Encounter ID"), "ENCOUNTER_TYPE", "ADMIT_SOURCE",
                 "ADMIT_DATE", "DISCHARGE_DATE", "DISCHARGE_DISPOSITION", ("AGE_GROUP", "Age Group"),
                 ("PATIENT_AGE", "Patient Age"), ("ACUITY_LEVEL", "ED Acuity (ESI)"),
                 ("IS_READMISSION_30D", "Is 30-Day Readmission"), ("IS_READMITTED_30D", "Readmitted Within 30 Days"),
                 "CLAIM_STATUS", "DENIAL_REASON"),
             cat("Admit Date", "DIM_DATE", *DATE_COLS),
             cat("Patient", "PATIENT", *patient),
             cat("Facility", "FACILITY", *FACILITY_COLS),
             cat("Department", "DEPARTMENT", ("DEPARTMENT_NAME", "Department"), "SERVICE_LINE"),
             cat("Provider", "PROVIDER", *provider),
             cat("Payer", "PAYER", ("PAYER_NAME", "Payer"), "PAYER_TYPE"),
             cat("Primary Diagnosis", "DIAGNOSIS", ("ICD10_CODE", "ICD-10 Code"), ("DIAGNOSIS_DESC", "Diagnosis"),
                 ("ICD10_CHAPTER", "ICD-10 Chapter"), "DIAGNOSIS_CATEGORY", ("IS_CHRONIC", "Chronic Condition")),
             cat("Utilization", "ENCOUNTER", ("ENCOUNTER_COUNT", "Encounters", "SUM", M),
                 ("PATIENT_ID", "Unique Patients", "COUNT_DISTINCT", M),
                 ("LENGTH_OF_STAY", "Length of Stay (days)", "SUM", M), ("ICU_DAYS", "ICU Days", "SUM", M),
                 ("ED_WAIT_MINUTES", "ED Wait (min)", "AVERAGE", D1), ("SURVEY_SCORE", "Survey Score", "AVERAGE", D2),
                 ("IS_READMITTED_30D", "Readmitted Discharges", "SUM", M)),
             cat("Financials", "ENCOUNTER", ("TOTAL_CHARGES", "Total Charges", "SUM", USD),
                 ("ALLOWED_AMOUNT", "Allowed Amount", "SUM", USD), ("PAID_AMOUNT", "Payer Paid", "SUM", USD),
                 ("PATIENT_RESPONSIBILITY", "Patient Responsibility", "SUM", USD),
                 ("DIRECT_COST", "Direct Cost", "SUM", USD), ("DAYS_TO_PAYMENT", "Days to Payment", "AVERAGE", D1)),
         ]},
        {"id": "LAB_RESULTS", "name": "Lab Results",
         "description": "One row per lab result with test, reference range flag, critical values and turnaround.",
         "tables": ["LAB_RESULT", "LAB_TEST", "DIM_DATE", "PATIENT", "FACILITY"],
         "joins": [["LAB_RESULT", "LAB_TEST_ID", "LAB_TEST", "LAB_TEST_ID", "N:1"],
                   ["LAB_RESULT", "RESULT_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["LAB_RESULT", "PATIENT_ID", "PATIENT", "PATIENT_ID", "N:1"],
                   ["LAB_RESULT", "FACILITY_ID", "FACILITY", "FACILITY_ID", "N:1"]],
         "categories": [
             cat("Lab Test", "LAB_TEST", ("LAB_TEST_NAME", "Lab Test"), "LAB_CODE", "LAB_CATEGORY", "UNIT",
                 ("REF_LOW", "Reference Low"), ("REF_HIGH", "Reference High")),
             cat("Result", "LAB_RESULT", ("LAB_RESULT_ID", "Result ID"), ("ENCOUNTER_ID", "Encounter ID"),
                 ("ABNORMAL_FLAG", "Result Flag"), ("PATIENT_AGE_GROUP", "Age Group"), "GENDER",
                 ("RESULT_VALUE", "Result Value")),
             cat("Result Date", "DIM_DATE", *DATE_COLS),
             cat("Patient", "PATIENT", "MRN", ("FIRST_NAME", "Patient First Name"), ("LAST_NAME", "Patient Last Name"),
                 "BIRTH_YEAR", "RISK_TIER"),
             cat("Facility", "FACILITY", *FACILITY_COLS),
             cat("Measures", "LAB_RESULT", ("RESULT_COUNT", "Results", "SUM", M),
                 ("IS_ABNORMAL", "Abnormal Results", "SUM", M), ("IS_CRITICAL", "Critical Results", "SUM", M),
                 ("RESULT_VALUE", "Average Result", "AVERAGE", D2),
                 ("TURNAROUND_HOURS", "Turnaround (hrs)", "AVERAGE", D1),
                 ("PATIENT_ID", "Patients Tested", "COUNT_DISTINCT", M)),
         ]},
        {"id": "MEDICATIONS", "name": "Medication Orders",
         "description": "One row per medication order: drug and class, setting, prescriber, payer, days supply and cost.",
         "tables": ["MEDICATION_ORDER", "DRUG", "DIM_DATE", "PATIENT", "PROVIDER", "FACILITY", "PAYER"],
         "joins": [["MEDICATION_ORDER", "DRUG_ID", "DRUG", "DRUG_ID", "N:1"],
                   ["MEDICATION_ORDER", "ORDER_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["MEDICATION_ORDER", "PATIENT_ID", "PATIENT", "PATIENT_ID", "N:1"],
                   ["MEDICATION_ORDER", "PROVIDER_ID", "PROVIDER", "PROVIDER_ID", "N:1"],
                   ["MEDICATION_ORDER", "FACILITY_ID", "FACILITY", "FACILITY_ID", "N:1"],
                   ["MEDICATION_ORDER", "PAYER_ID", "PAYER", "PAYER_ID", "N:1"]],
         "categories": [
             cat("Drug", "DRUG", ("GENERIC_NAME", "Drug"), "DRUG_CLASS", "ROUTE", ("IS_GENERIC", "Generic"),
                 ("DAILY_COST", "Daily Cost", "NONE", USD2)),
             cat("Order", "MEDICATION_ORDER", ("MED_ORDER_ID", "Order ID"), "ORDER_SETTING", "REFILLS",
                 ("IS_NEW_START", "New Start")),
             cat("Order Date", "DIM_DATE", *DATE_COLS),
             cat("Patient", "PATIENT", "MRN", "GENDER", "BIRTH_YEAR", "RISK_TIER"),
             cat("Prescriber", "PROVIDER", *provider),
             cat("Facility", "FACILITY", *FACILITY_COLS),
             cat("Payer", "PAYER", ("PAYER_NAME", "Payer"), "PAYER_TYPE"),
             cat("Measures", "MEDICATION_ORDER", ("ORDER_COUNT", "Orders", "SUM", M),
                 ("IS_NEW_START", "New Starts", "SUM", M), ("DAYS_SUPPLY", "Days Supply", "SUM", M),
                 ("DRUG_COST", "Drug Cost", "SUM", USD), ("PATIENT_ID", "Patients", "COUNT_DISTINCT", M)),
         ]},
        {"id": "PROCEDURES", "name": "Procedures",
         "description": "One row per procedure performed, with category, facility, provider and charge.",
         "tables": ["ENCOUNTER_PROCEDURE", "PROCEDURE_CODE", "DIM_DATE", "PROVIDER", "FACILITY"],
         "joins": [["ENCOUNTER_PROCEDURE", "PROCEDURE_CODE", "PROCEDURE_CODE", "PROCEDURE_CODE", "N:1"],
                   ["ENCOUNTER_PROCEDURE", "PROCEDURE_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["ENCOUNTER_PROCEDURE", "PROVIDER_ID", "PROVIDER", "PROVIDER_ID", "N:1"],
                   ["ENCOUNTER_PROCEDURE", "FACILITY_ID", "FACILITY", "FACILITY_ID", "N:1"]],
         "categories": [
             cat("Procedure", "PROCEDURE_CODE", ("PROCEDURE_NAME", "Procedure"), ("PROCEDURE_CODE", "Procedure Code"),
                 "PROCEDURE_CATEGORY", ("STANDARD_CHARGE", "Standard Charge", "NONE", USD)),
             cat("Procedure Date", "DIM_DATE", *DATE_COLS),
             cat("Provider", "PROVIDER", *provider),
             cat("Facility", "FACILITY", *FACILITY_COLS),
             cat("Measures", "ENCOUNTER_PROCEDURE", ("PROCEDURE_COUNT", "Procedures", "SUM", M),
                 ("CHARGE_AMOUNT", "Charges", "SUM", USD), ("ENCOUNTER_ID", "Encounters", "COUNT_DISTINCT", M)),
         ]},
        {"id": "PATIENTS", "name": "Patients",
         "description": "One row per patient: demographics, home facility, primary payer, PCP and risk.",
         "tables": ["PATIENT", "FACILITY", "PAYER", "PROVIDER"],
         "joins": [["PATIENT", "HOME_FACILITY_ID", "FACILITY", "FACILITY_ID", "N:1"],
                   ["PATIENT", "PRIMARY_PAYER_ID", "PAYER", "PAYER_ID", "N:1"],
                   ["PATIENT", "PCP_PROVIDER_ID", "PROVIDER", "PROVIDER_ID", "0:N"]],
         "categories": [
             cat("Patient", "PATIENT", ("PATIENT_ID", "Patient ID"), *patient, "BIRTH_DATE", "POSTAL_CODE",
                 "FIRST_VISIT_DATE", "DECEASED_DATE"),
             cat("Home Facility", "FACILITY", *FACILITY_COLS),
             cat("Primary Payer", "PAYER", ("PAYER_NAME", "Payer"), "PAYER_TYPE"),
             cat("Primary Care Provider", "PROVIDER", ("PROVIDER_NAME", "PCP"), ("SPECIALTY", "PCP Specialty")),
             cat("Measures", "PATIENT", ("PATIENT_ID", "Patients", "COUNT", M),
                 ("RISK_SCORE", "Average Risk Score", "AVERAGE", "0.000")),
         ]},
        {"id": "CONDITIONS", "name": "Chronic Conditions",
         "description": "One row per patient chronic condition (problem list), for prevalence analysis.",
         "tables": ["PATIENT_CONDITION", "DIAGNOSIS", "PATIENT", "FACILITY"],
         "joins": [["PATIENT_CONDITION", "ICD10_CODE", "DIAGNOSIS", "ICD10_CODE", "N:1"],
                   ["PATIENT_CONDITION", "PATIENT_ID", "PATIENT", "PATIENT_ID", "N:1"],
                   ["PATIENT", "HOME_FACILITY_ID", "FACILITY", "FACILITY_ID", "N:1"]],
         "categories": [
             cat("Condition", "DIAGNOSIS", ("DIAGNOSIS_DESC", "Condition"), ("ICD10_CODE", "ICD-10 Code"),
                 ("ICD10_CHAPTER", "ICD-10 Chapter"), "DIAGNOSIS_CATEGORY"),
             cat("Onset", "PATIENT_CONDITION", "ONSET_DATE"),
             cat("Patient", "PATIENT", "MRN", "GENDER", "BIRTH_YEAR", "RACE", "ETHNICITY", "RISK_TIER",
                 "SMOKING_STATUS"),
             cat("Home Facility", "FACILITY", *FACILITY_COLS),
             cat("Measures", "PATIENT_CONDITION", ("PATIENT_ID", "Patients with Condition", "COUNT_DISTINCT", M)),
         ]},
    ]
    return {"domainId": "healthcare", "name": "Meridian Health",
            "description": "Synthetic multi-state health system, Jan 2022 - Nov 2026 (Healthcare connection).",
            "connection": "Healthcare", "tables": table_defs(s), "models": models}


def saas_spec():
    s = saas.build(random.Random(1), trials_target=300)
    account = [("ACCOUNT_NAME", "Account"), "INDUSTRY", "COMPANY_SIZE", "SEGMENT", "REGION", "COUNTRY",
               "ACQUISITION_CHANNEL", "COHORT_YEAR", "COHORT_QUARTER", ("BILLING_PERIOD", "Billing Period"),
               ("STATUS", "Account Status"), "CHURN_REASON"]
    month = [("YEAR_ID", "Year"), ("QTR_NAME", "Quarter"), ("MONTH_NAME", "Month"), ("YEAR_MONTH", "Year-Month"),
             "FISCAL_YEAR", ("MONTH_START", "Month Start")]
    models = [
        {"id": "REVENUE", "name": "Revenue (MRR)",
         "description": "One row per account per month: plan, seats, MRR and the month's MRR movements. MRR is a "
                        "balance: filter to one month (or group by month) before summing it.",
         "tables": ["MRR_MONTHLY", "DIM_MONTH", "ACCOUNT", "PLAN"],
         "joins": [["MRR_MONTHLY", "MONTH_KEY", "DIM_MONTH", "MONTH_KEY", "N:1"],
                   ["MRR_MONTHLY", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID", "N:1"],
                   ["MRR_MONTHLY", "PLAN_ID", "PLAN", "PLAN_ID", "N:1"]],
         "categories": [
             cat("Month", "DIM_MONTH", *month),
             cat("Account", "ACCOUNT", *account),
             cat("Plan", "PLAN", ("PLAN_NAME", "Plan"), ("PLAN_TIER", "Plan Tier")),
             cat("Subscription", "MRR_MONTHLY", ("BILLING_PERIOD", "Billing Period (month)"),
                 ("TENURE_MONTHS", "Tenure (months)"), ("IS_ACTIVE", "Active"), ("IS_NEW", "New This Month"),
                 ("IS_CHURNED", "Churned This Month")),
             cat("Measures", "MRR_MONTHLY", ("MRR", "MRR", "SUM", USD), ("ARR", "ARR", "SUM", USD),
                 ("SEATS", "Seats", "SUM", M), ("NEW_MRR", "New MRR", "SUM", USD),
                 ("EXPANSION_MRR", "Expansion MRR", "SUM", USD), ("CONTRACTION_MRR", "Contraction MRR", "SUM", USD),
                 ("CHURNED_MRR", "Churned MRR", "SUM", USD), ("REACTIVATION_MRR", "Reactivation MRR", "SUM", USD),
                 ("NET_NEW_MRR", "Net New MRR", "SUM", USD), ("IS_ACTIVE", "Active Accounts", "SUM", M),
                 ("IS_NEW", "New Accounts", "SUM", M), ("IS_CHURNED", "Churned Accounts", "SUM", M),
                 ("DISCOUNT_PCT", "Average Discount %", "AVERAGE", D1)),
         ]},
        {"id": "ACCOUNTS", "name": "Accounts",
         "description": "One row per customer account: firmographics, acquisition, current plan and status, "
                        "health score, owner and lifetime revenue.",
         "tables": ["ACCOUNT", "PLAN", "SALES_REP"],
         "joins": [["ACCOUNT", "CURRENT_PLAN_ID", "PLAN", "PLAN_ID", "0:N"],
                   ["ACCOUNT", "SALES_REP_ID", "SALES_REP", "REP_ID", "0:N"]],
         "categories": [
             cat("Account", "ACCOUNT", ("ACCOUNT_ID", "Account ID"), *account, "SIGNUP_DATE", "CONVERSION_DATE",
                 "CHURN_DATE", "HEALTH_SCORE"),
             cat("Current Plan", "PLAN", ("PLAN_NAME", "Current Plan")),
             cat("Account Owner", "SALES_REP", ("REP_NAME", "Account Owner"), ("TEAM", "Sales Team"),
                 ("REGION", "Sales Region")),
             cat("Measures", "ACCOUNT", ("ACCOUNT_COUNT", "Accounts", "SUM", M),
                 ("CURRENT_MRR", "Current MRR", "SUM", USD), ("CURRENT_SEATS", "Current Seats", "SUM", M),
                 ("LIFETIME_REVENUE", "Lifetime Revenue", "SUM", USD),
                 ("HEALTH_SCORE", "Average Health Score", "AVERAGE", D1)),
         ]},
        {"id": "INVOICES", "name": "Invoices",
         "description": "One row per invoice: amounts, discount, tax, payment status and days to pay.",
         "tables": ["INVOICE", "DIM_DATE", "ACCOUNT", "PLAN"],
         "joins": [["INVOICE", "INVOICE_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["INVOICE", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID", "N:1"],
                   ["INVOICE", "PLAN_ID", "PLAN", "PLAN_ID", "N:1"]],
         "categories": [
             cat("Invoice", "INVOICE", "INVOICE_NUMBER", "INVOICE_DATE", "DUE_DATE", ("STATUS", "Invoice Status"),
                 "PAYMENT_METHOD", ("BILLING_PERIOD", "Billing Period"), "PAID_DATE", "CURRENCY"),
             cat("Invoice Date", "DIM_DATE", *DATE_COLS),
             cat("Account", "ACCOUNT", *account),
             cat("Plan", "PLAN", ("PLAN_NAME", "Plan")),
             cat("Measures", "INVOICE", ("INVOICE_COUNT", "Invoices", "SUM", M), ("SUBTOTAL", "Subtotal", "SUM", USD2),
                 ("DISCOUNT", "Discount", "SUM", USD2), ("TAX", "Tax", "SUM", USD2), ("TOTAL", "Total", "SUM", USD2),
                 ("DAYS_TO_PAY", "Days to Pay", "AVERAGE", D1)),
         ]},
        {"id": "SUPPORT", "name": "Support Tickets",
         "description": "One row per support ticket: channel, category, priority, response and resolution times, "
                        "SLA and CSAT.",
         "tables": ["SUPPORT_TICKET", "DIM_DATE", "ACCOUNT"],
         "joins": [["SUPPORT_TICKET", "CREATED_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["SUPPORT_TICKET", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID", "N:1"]],
         "categories": [
             cat("Ticket", "SUPPORT_TICKET", ("TICKET_ID", "Ticket ID"), "CREATED_AT", "CHANNEL", "CATEGORY",
                 "PRIORITY", ("STATUS", "Ticket Status"), ("AGENT_NAME", "Agent"), ("SLA_MET", "SLA Met"),
                 ("CSAT_SCORE", "CSAT Score"), "REOPENED"),
             cat("Created Date", "DIM_DATE", *DATE_COLS),
             cat("Account", "ACCOUNT", *account),
             cat("Measures", "SUPPORT_TICKET", ("TICKET_COUNT", "Tickets", "SUM", M),
                 ("FIRST_RESPONSE_HOURS", "First Response (hrs)", "AVERAGE", D1),
                 ("RESOLUTION_HOURS", "Resolution (hrs)", "AVERAGE", D1), ("SLA_MET", "Tickets Within SLA", "SUM", M),
                 ("CSAT_SCORE", "Average CSAT", "AVERAGE", D2), ("REOPENED", "Reopened Tickets", "SUM", M)),
         ]},
        {"id": "USAGE", "name": "Product Usage",
         "description": "One row per account per month: active users, sessions, automations, API calls, AI actions "
                        "and storage.",
         "tables": ["USAGE_MONTHLY", "DIM_MONTH", "ACCOUNT"],
         "joins": [["USAGE_MONTHLY", "MONTH_KEY", "DIM_MONTH", "MONTH_KEY", "N:1"],
                   ["USAGE_MONTHLY", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID", "N:1"]],
         "categories": [
             cat("Month", "DIM_MONTH", *month),
             cat("Account", "ACCOUNT", *account),
             cat("Measures", "USAGE_MONTHLY", ("SEATS", "Seats", "SUM", M),
                 ("MONTHLY_ACTIVE_USERS", "Monthly Active Users", "SUM", M),
                 ("AVG_DAILY_ACTIVE_USERS", "Avg Daily Active Users", "SUM", D1), ("SESSIONS", "Sessions", "SUM", M),
                 ("BOARDS_CREATED", "Boards Created", "SUM", M), ("AUTOMATION_RUNS", "Automation Runs", "SUM", M),
                 ("API_CALLS", "API Calls", "SUM", M), ("AI_ACTIONS", "AI Actions", "SUM", M),
                 ("STORAGE_GB", "Storage (GB)", "SUM", D1),
                 ("SEAT_UTILIZATION", "Seat Utilization", "AVERAGE", "0.0%")),
         ]},
        {"id": "TRIALS", "name": "Trials & Conversion",
         "description": "One row per free trial: channel, geography, company size, activation and conversion.",
         "tables": ["TRIAL", "DIM_DATE", "ACCOUNT"],
         "joins": [["TRIAL", "SIGNUP_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["TRIAL", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID", "0:N"]],
         "categories": [
             cat("Trial", "TRIAL", ("TRIAL_ID", "Trial ID"), "SIGNUP_DATE", "CHANNEL", "REGION", "COUNTRY",
                 "COMPANY_SIZE", "INVITED_USERS", "ACTIVATED", "CONVERTED", "DAYS_TO_CONVERT"),
             cat("Signup Date", "DIM_DATE", *DATE_COLS),
             cat("Converted Account", "ACCOUNT", ("ACCOUNT_NAME", "Account"), ("STATUS", "Account Status")),
             cat("Measures", "TRIAL", ("TRIAL_COUNT", "Trials", "SUM", M), ("ACTIVATED", "Activated Trials", "SUM", M),
                 ("CONVERTED", "Converted Trials", "SUM", M), ("DAYS_TO_CONVERT", "Days to Convert", "AVERAGE", D1)),
         ]},
        {"id": "NPS", "name": "NPS Responses",
         "description": "One row per NPS survey response.",
         "tables": ["NPS_RESPONSE", "DIM_DATE", "ACCOUNT"],
         "joins": [["NPS_RESPONSE", "RESPONSE_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["NPS_RESPONSE", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID", "N:1"]],
         "categories": [
             cat("Response", "NPS_RESPONSE", "SCORE", "NPS_CATEGORY", "RESPONDENT_ROLE"),
             cat("Response Date", "DIM_DATE", *DATE_COLS),
             cat("Account", "ACCOUNT", *account),
             cat("Measures", "NPS_RESPONSE", ("RESPONSE_COUNT", "Responses", "SUM", M),
                 ("SCORE", "Average Score", "AVERAGE", D2)),
         ]},
        {"id": "MARKETING", "name": "Marketing Spend",
         "description": "Monthly marketing spend, impressions and clicks by channel and region.",
         "tables": ["MARKETING_SPEND", "DIM_MONTH"],
         "joins": [["MARKETING_SPEND", "MONTH_KEY", "DIM_MONTH", "MONTH_KEY", "N:1"]],
         "categories": [
             cat("Month", "DIM_MONTH", *month),
             cat("Campaign", "MARKETING_SPEND", "CHANNEL", "REGION"),
             cat("Measures", "MARKETING_SPEND", ("SPEND", "Spend", "SUM", USD), ("IMPRESSIONS", "Impressions", "SUM", M),
                 ("CLICKS", "Clicks", "SUM", M)),
         ]},
    ]
    return {"domainId": "saas", "name": "Flowboard SaaS",
            "description": "Synthetic B2B collaboration SaaS company, Jan 2022 - Nov 2026 (SaaS connection).",
            "connection": "SaaS", "tables": table_defs(s), "models": models}


def retail_spec():
    """CWBA-525. The company's name comes from retail.COMPANY (the one place it is written): only the domain's name and
    description say it; ids and model names say "retail"."""
    s = retail.build(random.Random(1), orders_target=300, customers_target=200)
    product = [("DEPARTMENT", "Department"), ("CATEGORY_NAME", "Category"), ("PRODUCT_NAME", "Product"), "SKU",
               "BRAND", ("IS_PRIVATE_LABEL", "Private Label"), "LIST_PRICE", "LAUNCH_DATE"]
    customer = [("REGION", "Customer Region"), ("STATE", "Customer State"), ("CITY", "Customer City"),
                "LOYALTY_TIER", "ACQUISITION_CHANNEL", "SIGNUP_DATE"]
    store = [("STORE_NAME", "Store"), ("REGION", "Store Region"), ("CITY", "Store City"), ("STATE", "Store State")]
    promo = [("PROMO_NAME", "Promotion"), ("DISCOUNT_PCT", "Promotion Discount")]
    month = [("YEAR_ID", "Year"), ("QTR_NAME", "Quarter"), ("MONTH_NAME", "Month"), ("YEAR_MONTH", "Year-Month"),
             ("MONTH_START", "Month Start")]
    models = [
        {"id": "SALES", "name": "Sales",
         "description": "One row per order line: product, customer, channel, store, promotion, quantity, net sales "
                        "after discounts, cost, and whether the line was returned. Web lines are in the store 'Web shop', and lines "
                        "without a promotion in 'No promotion'.",
         "tables": ["ORDER_LINE", "DIM_DATE", "PRODUCT", "CUSTOMER", "STORE", "PROMOTION"],
         "joins": [["ORDER_LINE", "ORDER_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["ORDER_LINE", "PRODUCT_ID", "PRODUCT", "PRODUCT_ID", "N:1"],
                   ["ORDER_LINE", "CUSTOMER_ID", "CUSTOMER", "CUSTOMER_ID", "N:1"],
                   ["ORDER_LINE", "STORE_ID", "STORE", "STORE_ID", "N:1"],
                   ["ORDER_LINE", "PROMO_ID", "PROMOTION", "PROMO_ID", "N:1"]],
         "categories": [
             cat("Order Date", "DIM_DATE", *DATE_COLS),
             cat("Product", "PRODUCT", *product),
             cat("Customer", "CUSTOMER", *customer),
             cat("Order Line", "ORDER_LINE", ("CHANNEL", "Channel"), ("ORDER_ID", "Order ID"), ("LINE_ID", "Order Line ID")),
             cat("Store", "STORE", *store),
             cat("Promotion", "PROMOTION", *promo),
             cat("Measures", "ORDER_LINE", ("LINE_TOTAL", "Net Sales", "SUM", USD), ("QUANTITY", "Units", "SUM", M),
                 ("DISCOUNT_AMT", "Discounts", "SUM", USD), ("LINE_COST", "Cost", "SUM", USD),
                 ("LINE_ID", "Order Lines", "COUNT", M), ("ORDER_ID", "Orders", "COUNT_DISTINCT", M),
                 ("CUSTOMER_ID", "Customers", "COUNT_DISTINCT", M), ("RETURNED", "Returned Lines", "SUM", M),
                 ("UNIT_PRICE", "Average Unit Price", "AVERAGE", USD2)),
         ]},
        {"id": "ORDERS", "name": "Orders",
         "description": "One row per order: customer, channel, store, promotion, shipping, payment, delivery time "
                        "(web orders) and the order's totals.",
         "tables": ["SALES_ORDER", "DIM_DATE", "CUSTOMER", "STORE", "PROMOTION"],
         "joins": [["SALES_ORDER", "ORDER_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["SALES_ORDER", "CUSTOMER_ID", "CUSTOMER", "CUSTOMER_ID", "N:1"],
                   ["SALES_ORDER", "STORE_ID", "STORE", "STORE_ID", "N:1"],
                   ["SALES_ORDER", "PROMO_ID", "PROMOTION", "PROMO_ID", "N:1"]],
         "categories": [
             cat("Order Date", "DIM_DATE", *DATE_COLS),
             cat("Order", "SALES_ORDER", ("ORDER_NO", "Order Number"), "CHANNEL", "SHIP_METHOD", "PAYMENT_METHOD",
                 "SHIP_DATE", "DELIVERED_DATE"),
             cat("Customer", "CUSTOMER", ("FIRST_NAME", "First Name"), ("LAST_NAME", "Last Name"), *customer),
             cat("Store", "STORE", *store),
             cat("Promotion", "PROMOTION", *promo),
             cat("Measures", "SALES_ORDER", ("ORDER_ID", "Orders", "COUNT", M), ("TOTAL", "Order Total", "SUM", USD),
                 ("SUBTOTAL", "Subtotal", "SUM", USD), ("DISCOUNT", "Discounts", "SUM", USD),
                 ("SHIPPING", "Shipping", "SUM", USD), ("TAX", "Tax", "SUM", USD), ("ITEM_COUNT", "Items", "SUM", M),
                 ("DELIVERY_DAYS", "Average Delivery Days (web)", "AVERAGE", D1)),
         ]},
        {"id": "RETURNS", "name": "Returns",
         "description": "One row per returned order line: return date, reason, refund, whether it was restocked, "
                        "and the line's product, customer and channel.",
         "tables": ["RETURN_LINE", "DIM_DATE", "PRODUCT", "CUSTOMER"],
         "joins": [["RETURN_LINE", "RETURN_DATE_KEY", "DIM_DATE", "DATE_KEY", "N:1"],
                   ["RETURN_LINE", "PRODUCT_ID", "PRODUCT", "PRODUCT_ID", "N:1"],
                   ["RETURN_LINE", "CUSTOMER_ID", "CUSTOMER", "CUSTOMER_ID", "N:1"]],
         "categories": [
             cat("Return Date", "DIM_DATE", *DATE_COLS),
             cat("Return", "RETURN_LINE", ("REASON", "Return Reason"), "RESTOCKED", "CHANNEL"),
             cat("Product", "PRODUCT", *product),
             cat("Customer", "CUSTOMER", *customer),
             cat("Measures", "RETURN_LINE", ("LINE_ID", "Returned Lines", "COUNT", M),
                 ("QUANTITY", "Units Returned", "SUM", M), ("REFUND_AMOUNT", "Refunds", "SUM", USD)),
         ]},
        {"id": "STOCK", "name": "Stock",
         "description": "One row per product, warehouse and month: units received and sold, units on hand at the "
                        "month's end and stock-out days. On hand is a balance: filter to one month before summing it.",
         "tables": ["STOCK_MONTH", "DIM_MONTH", "PRODUCT", "WAREHOUSE"],
         "joins": [["STOCK_MONTH", "MONTH_KEY", "DIM_MONTH", "MONTH_KEY", "N:1"],
                   ["STOCK_MONTH", "PRODUCT_ID", "PRODUCT", "PRODUCT_ID", "N:1"],
                   ["STOCK_MONTH", "WAREHOUSE_ID", "WAREHOUSE", "WAREHOUSE_ID", "N:1"]],
         "categories": [
             cat("Month", "DIM_MONTH", *month),
             cat("Product", "PRODUCT", *product),
             cat("Warehouse", "WAREHOUSE", ("WAREHOUSE_NAME", "Warehouse"), ("REGION", "Warehouse Region")),
             cat("Stock Month", "STOCK_MONTH", ("STOCKOUT_DAYS", "Stock-out Days in Month")),
             cat("Measures", "STOCK_MONTH", ("RECEIVED", "Units Received", "SUM", M), ("SOLD", "Units Sold", "SUM", M),
                 ("ON_HAND_END", "Units on Hand", "SUM", M), ("STOCKOUT_DAYS", "Stock-out Days", "SUM", M)),
         ]},
    ]
    return {"domainId": "retail", "name": retail.COMPANY,
            "description": "Synthetic home, garden and outdoor retailer with stores and a web shop, Jan 2022 - Nov 2026 "
                           "(Retail connection).",
            "connection": "Retail", "tables": table_defs(s), "models": models}


def plain_numbers(spec):
    """Numeric ids and years (..._ID, ...YEAR) that a category lists as they are get the PLAIN mask."""
    types = {t: dict(cols) for t, cols in spec["tables"].items()}
    for model in spec["models"]:
        for c in model["categories"]:
            for col in c["columns"]:
                table, name, _, aggregation, mask = col
                if (not mask and aggregation == "NONE" and types[table].get(name) == "NUMERIC"
                        and (name.endswith("_ID") or name.endswith("YEAR"))):
                    col[4] = PLAIN


if __name__ == "__main__":
    import sys
    out = sys.argv[1]
    for spec in (healthcare_spec(), saas_spec(), retail_spec()):
        # the generator's Mondrian aggregate tables (AGG_*, CWBA-462) stay out of the metadata domains
        spec["tables"] = {t: c for t, c in spec["tables"].items() if not t.startswith("AGG_")}
        plain_numbers(spec)
        with open("%s/%s.json" % (out, spec["domainId"]), "w") as f:
            json.dump(spec, f, indent=1)
        print("wrote", spec["domainId"])
