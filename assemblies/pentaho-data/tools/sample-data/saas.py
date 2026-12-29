# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Flowboard: a synthetic B2B collaboration SaaS company, Jan 2022 - Nov 2026.

Trials by acquisition channel, accounts, subscriptions and plan changes, a monthly MRR movement fact (new, expansion,
contraction, churn, reactivation), invoices, product usage, support tickets, NPS responses, sales reps and marketing
spend. Built-in shapes: a January 2025 price increase, a strong 2024 Business-plan launch, churn that rises with low
usage, poor support and low NPS, AI-feature adoption from 2024, enterprise expansion, and annual-plan retention.

All companies, people and numbers are synthetic.
"""

import datetime
import math
import random

from sqlscript import Script, add_date_dimension, date_key, month_key

START = datetime.date(2022, 1, 1)
END = datetime.date(2026, 11, 30)
SIM_START = datetime.date(2019, 7, 1)   # simulate earlier so 2022 opens with an existing customer base

# id, name, tier, list price per seat per month (before 2025 / from 2025), min seats, launched
PLANS = [
    (1, "Starter", 1, 10.0, 12.0, 1, datetime.date(2019, 1, 1)),
    (2, "Team", 2, 20.0, 22.0, 3, datetime.date(2019, 1, 1)),
    (3, "Business", 3, 36.0, 39.0, 10, datetime.date(2024, 3, 1)),
    (4, "Enterprise", 4, 55.0, 60.0, 50, datetime.date(2019, 1, 1)),
]
PLAN = {p[0]: p for p in PLANS}
CHANNELS = [("Organic Search", 30, 0.16), ("Paid Search", 20, 0.12), ("Paid Social", 11, 0.08),
            ("Referral", 12, 0.24), ("Partner", 7, 0.22), ("Outbound Sales", 6, 0.28),
            ("Community & Events", 6, 0.15), ("Direct", 8, 0.19)]
CHANNEL_CPA = {"Organic Search": 25, "Paid Search": 140, "Paid Social": 95, "Referral": 40, "Partner": 160,
               "Outbound Sales": 420, "Community & Events": 120, "Direct": 10}
INDUSTRIES = [("Software & Internet", 22), ("Professional Services", 14), ("Marketing & Advertising", 10),
              ("Financial Services", 8), ("Healthcare", 7), ("Education", 7), ("Retail & E-commerce", 8),
              ("Manufacturing", 6), ("Media & Entertainment", 5), ("Nonprofit", 4), ("Government", 2),
              ("Real Estate", 4), ("Logistics", 3)]
# region, countries (country, weight, lat, lon)
GEO = {
    "North America": [("United States", 70, 39.8, -98.6), ("Canada", 12, 56.1, -106.3), ("Mexico", 3, 23.6, -102.5)],
    "EMEA": [("United Kingdom", 14, 55.4, -3.4), ("Germany", 11, 51.2, 10.4), ("France", 7, 46.2, 2.2),
             ("Netherlands", 5, 52.1, 5.3), ("Sweden", 3, 60.1, 18.6), ("Spain", 4, 40.5, -3.7), ("Ireland", 3, 53.4, -8.2),
             ("Israel", 2, 31.0, 34.9), ("United Arab Emirates", 2, 23.4, 53.8), ("South Africa", 2, -30.6, 22.9),
             ("Poland", 3, 51.9, 19.1), ("Italy", 3, 41.9, 12.6)],
    "APAC": [("Australia", 9, -25.3, 133.8), ("India", 10, 20.6, 79.0), ("Japan", 6, 36.2, 138.3),
             ("Singapore", 4, 1.35, 103.8), ("New Zealand", 2, -40.9, 174.9), ("South Korea", 3, 35.9, 127.8)],
    "LATAM": [("Brazil", 9, -14.2, -51.9), ("Argentina", 3, -38.4, -63.6), ("Colombia", 3, 4.6, -74.3),
              ("Chile", 2, -35.7, -71.5)],
}
REGION_W = [("North America", 52), ("EMEA", 28), ("APAC", 13), ("LATAM", 7)]
FEATURES = [(1, "Boards", "Core", datetime.date(2019, 1, 1)), (2, "Docs", "Core", datetime.date(2019, 1, 1)),
            (3, "Automations", "Workflow", datetime.date(2020, 6, 1)), (4, "Integrations", "Workflow", datetime.date(2019, 6, 1)),
            (5, "Dashboards", "Insights", datetime.date(2021, 3, 1)), (6, "Guest Access", "Collaboration", datetime.date(2021, 9, 1)),
            (7, "SSO & SCIM", "Security", datetime.date(2022, 4, 1)), (8, "AI Assistant", "AI", datetime.date(2024, 2, 1)),
            (9, "AI Summaries", "AI", datetime.date(2024, 9, 1)), (10, "Public API", "Platform", datetime.date(2020, 1, 1))]
CHURN_REASONS = [("Budget cuts", 24), ("Switched to competitor", 21), ("Low adoption", 19), ("Company closed or acquired", 9),
                 ("Missing features", 12), ("Poor support experience", 6), ("Consolidated tools", 9)]
TICKET_CATS = [("How-to question", 30), ("Billing", 14), ("Bug report", 20), ("Integrations", 12), ("Account access", 10),
               ("Feature request", 9), ("Performance", 5)]
NAME_A = ["Blue", "North", "Bright", "Silver", "Iron", "Clear", "Swift", "Red", "Green", "Pine", "Cedar", "Summit",
          "Harbor", "River", "Stone", "Lumen", "Nova", "Apex", "Vertex", "Quantum", "Atlas", "Polar", "Sol", "Echo",
          "Orbit", "Prism", "Arc", "Crest", "Delta", "Ember", "Falcon", "Granite", "Horizon", "Indigo", "Juniper",
          "Kestrel", "Lattice", "Maple", "Nimbus", "Onyx", "Pioneer", "Quill", "Raven", "Sierra", "Tidal", "Umbra",
          "Vantage", "Willow", "Zenith", "Bay", "Copper", "Drift", "Fern", "Glacier", "Hollow", "Kite", "Lark", "Mesa"]
NAME_B = ["Labs", "Works", "Systems", "Analytics", "Health", "Logistics", "Media", "Partners", "Studio", "Foods",
          "Energy", "Capital", "Robotics", "Learning", "Design", "Consulting", "Digital", "Networks", "Bio", "Retail",
          "Software", "Group", "Collective", "Ventures", "Dynamics", "Solutions", "Interactive", "Cloud", "Mobility",
          "Games", "Legal", "Security", "Data", "Travel", "Supply", "Home", "Apparel", "Clinics", "Academy", "AI"]
SUFFIX = ["", "", "", " Inc.", " LLC", " Ltd.", " GmbH", " Co.", " Pty Ltd", " S.A.", " BV"]
FIRST = ["Alex", "Sam", "Jordan", "Taylor", "Morgan", "Casey", "Riley", "Jamie", "Avery", "Quinn", "Priya", "Wei",
         "Lucas", "Sofia", "Mateo", "Hannah", "Omar", "Nina", "Kenji", "Elena", "Marcus", "Aisha", "Daniel", "Chloe",
         "Felix", "Ingrid", "Tariq", "Mei", "Diego", "Freya"]
LAST = ["Nguyen", "Patel", "Kim", "Garcia", "Smith", "Johansson", "Müller", "Rossi", "Okafor", "Silva", "Chen",
        "Cohen", "Dubois", "Kowalski", "Tanaka", "Brown", "Haddad", "Novak", "Murphy", "Lopez", "Fischer", "Singh",
        "Andersen", "Costa", "Ivanova", "Walker", "Moreau", "Sato", "Reyes", "O'Neill"]


def wpick(rng, items):
    total = sum(w for _, w, *rest in items)
    r = rng.random() * total
    for it in items:
        r -= it[1]
        if r <= 0:
            return it
    return items[-1]


def month_start(d):
    return datetime.date(d.year, d.month, 1)


def next_month(d):
    return datetime.date(d.year + (d.month == 12), 1 if d.month == 12 else d.month + 1, 1)


def months_between(a, b):
    return (b.year - a.year) * 12 + b.month - a.month


def year_frac(d):
    return (d - START).days / 365.25


def build(rng, trials_target=16000):
    s = Script("Flowboard SaaS sample data (saas database)",
               """A synthetic B2B collaboration SaaS company, Jan 2022 - Nov 2026: trials, accounts, subscriptions, monthly
MRR movements, invoices, product usage, support tickets, NPS and marketing spend. Load into the 'saas' HSQLDB database.""")
    add_date_dimension(s, START, END)
    t_month = s.table("DIM_MONTH", [("MONTH_KEY", "INTEGER"), ("MONTH_START", "DATE"), ("YEAR_ID", "INTEGER"),
                                    ("QTR_ID", "INTEGER"), ("QTR_NAME", "VARCHAR(4)"), ("MONTH_ID", "INTEGER"),
                                    ("MONTH_NAME", "CHAR(3)"), ("YEAR_MONTH", "VARCHAR(7)"), ("FISCAL_YEAR", "VARCHAR(7)")],
                      "MONTH_KEY")
    m = month_start(START)
    months = []
    while m <= END:
        months.append(m)
        fy = m.year + 1 if m.month >= 2 else m.year   # fiscal year starts in February
        t_month.add(month_key(m), m, m.year, (m.month - 1) // 3 + 1, "QTR%d" % ((m.month - 1) // 3 + 1), m.month,
                    m.strftime("%b"), "%d-%02d" % (m.year, m.month), "FY%d" % fy)
        m = next_month(m)

    t_plan = s.table("PLAN", [("PLAN_ID", "INTEGER"), ("PLAN_NAME", "VARCHAR(20)"), ("PLAN_TIER", "INTEGER"),
                              ("PRICE_PER_SEAT_2024", "DECIMAL(8,2)"), ("PRICE_PER_SEAT_2025", "DECIMAL(8,2)"),
                              ("MIN_SEATS", "INTEGER"), ("LAUNCH_DATE", "DATE")], "PLAN_ID")
    for p in PLANS:
        t_plan.add(*p)
    t_feat = s.table("FEATURE", [("FEATURE_ID", "INTEGER"), ("FEATURE_NAME", "VARCHAR(30)"),
                                 ("FEATURE_GROUP", "VARCHAR(20)"), ("RELEASE_DATE", "DATE")], "FEATURE_ID")
    for f in FEATURES:
        t_feat.add(*f)

    # sales reps
    t_rep = s.table("SALES_REP", [("REP_ID", "INTEGER"), ("REP_NAME", "VARCHAR(40)"), ("TEAM", "VARCHAR(20)"),
                                  ("REGION", "VARCHAR(20)"), ("HIRE_DATE", "DATE"), ("ANNUAL_QUOTA", "DECIMAL(12,2)")],
                    "REP_ID")
    reps = {}
    rid = 1
    for region, n in [("North America", 10), ("EMEA", 7), ("APAC", 4), ("LATAM", 2)]:
        for i in range(n):
            team = "Enterprise" if i < max(1, n // 3) else "Mid-Market"
            hire = START + datetime.timedelta(days=rng.randint(-900, 1100))
            t_rep.add(rid, "%s %s" % (rng.choice(FIRST), rng.choice(LAST)), team, region, hire,
                      900000 if team == "Enterprise" else 520000)
            reps.setdefault((region, team), []).append((rid, hire))
            rid += 1

    t_trial = s.table("TRIAL", [
        ("TRIAL_ID", "INTEGER"), ("SIGNUP_DATE_KEY", "INTEGER"), ("SIGNUP_DATE", "DATE"), ("CHANNEL", "VARCHAR(25)"),
        ("REGION", "VARCHAR(20)"), ("COUNTRY", "VARCHAR(30)"), ("COMPANY_SIZE", "VARCHAR(15)"),
        ("INVITED_USERS", "INTEGER"), ("ACTIVATED", "INTEGER"), ("CONVERTED", "INTEGER"),
        ("DAYS_TO_CONVERT", "INTEGER", True), ("ACCOUNT_ID", "INTEGER", True), ("TRIAL_COUNT", "INTEGER")], "TRIAL_ID")
    s.index("TRIAL", "SIGNUP_DATE_KEY")
    t_acct = s.table("ACCOUNT", [
        ("ACCOUNT_ID", "INTEGER"), ("ACCOUNT_NAME", "VARCHAR(60)"), ("INDUSTRY", "VARCHAR(30)"),
        ("COMPANY_SIZE", "VARCHAR(15)"), ("SEGMENT", "VARCHAR(15)"), ("REGION", "VARCHAR(20)"),
        ("COUNTRY", "VARCHAR(30)"), ("LATITUDE", "DECIMAL(8,3)"), ("LONGITUDE", "DECIMAL(8,3)"),
        ("ACQUISITION_CHANNEL", "VARCHAR(25)"), ("SALES_REP_ID", "INTEGER", True), ("SIGNUP_DATE", "DATE"),
        ("CONVERSION_DATE", "DATE"), ("COHORT_MONTH_KEY", "INTEGER"), ("COHORT_YEAR", "INTEGER"),
        ("COHORT_QUARTER", "VARCHAR(7)"), ("BILLING_PERIOD", "VARCHAR(10)"), ("STATUS", "VARCHAR(10)"),
        ("CHURN_DATE", "DATE", True), ("CHURN_REASON", "VARCHAR(30)", True), ("HEALTH_SCORE", "INTEGER"),
        ("CURRENT_PLAN_ID", "INTEGER", True), ("CURRENT_SEATS", "INTEGER"), ("CURRENT_MRR", "DECIMAL(12,2)"),
        ("LIFETIME_REVENUE", "DECIMAL(14,2)"), ("ACCOUNT_COUNT", "INTEGER")], "ACCOUNT_ID")
    t_sub = s.table("SUBSCRIPTION_EVENT", [
        ("EVENT_ID", "INTEGER"), ("ACCOUNT_ID", "INTEGER"), ("EVENT_DATE_KEY", "INTEGER"), ("EVENT_DATE", "DATE"),
        ("EVENT_TYPE", "VARCHAR(15)"), ("FROM_PLAN_ID", "INTEGER", True), ("TO_PLAN_ID", "INTEGER", True),
        ("FROM_SEATS", "INTEGER"), ("TO_SEATS", "INTEGER"), ("MRR_CHANGE", "DECIMAL(12,2)"),
        ("EVENT_COUNT", "INTEGER")], "EVENT_ID")
    t_mrr = s.table("MRR_MONTHLY", [
        ("ACCOUNT_ID", "INTEGER"), ("MONTH_KEY", "INTEGER"), ("PLAN_ID", "INTEGER"), ("SEATS", "INTEGER"),
        ("BILLING_PERIOD", "VARCHAR(10)"), ("MRR", "DECIMAL(12,2)"), ("ARR", "DECIMAL(14,2)"),
        ("NEW_MRR", "DECIMAL(12,2)"), ("EXPANSION_MRR", "DECIMAL(12,2)"), ("CONTRACTION_MRR", "DECIMAL(12,2)"),
        ("CHURNED_MRR", "DECIMAL(12,2)"), ("REACTIVATION_MRR", "DECIMAL(12,2)"), ("NET_NEW_MRR", "DECIMAL(12,2)"),
        ("DISCOUNT_PCT", "DECIMAL(5,2)"), ("IS_ACTIVE", "INTEGER"), ("IS_NEW", "INTEGER"), ("IS_CHURNED", "INTEGER"),
        ("TENURE_MONTHS", "INTEGER"), ("COHORT_MONTH_KEY", "INTEGER")], ["ACCOUNT_ID", "MONTH_KEY"])
    s.index("MRR_MONTHLY", "MONTH_KEY")
    t_inv = s.table("INVOICE", [
        ("INVOICE_ID", "INTEGER"), ("INVOICE_NUMBER", "VARCHAR(14)"), ("ACCOUNT_ID", "INTEGER"),
        ("INVOICE_DATE_KEY", "INTEGER"), ("INVOICE_DATE", "DATE"), ("DUE_DATE", "DATE"), ("PLAN_ID", "INTEGER"),
        ("BILLING_PERIOD", "VARCHAR(10)"), ("SUBTOTAL", "DECIMAL(12,2)"), ("DISCOUNT", "DECIMAL(12,2)"),
        ("TAX", "DECIMAL(12,2)"), ("TOTAL", "DECIMAL(12,2)"), ("CURRENCY", "CHAR(3)"), ("STATUS", "VARCHAR(12)"),
        ("PAYMENT_METHOD", "VARCHAR(15)"), ("PAID_DATE", "DATE", True), ("DAYS_TO_PAY", "INTEGER", True),
        ("INVOICE_COUNT", "INTEGER")], "INVOICE_ID")
    s.index("INVOICE", "INVOICE_DATE_KEY")
    t_use = s.table("USAGE_MONTHLY", [
        ("ACCOUNT_ID", "INTEGER"), ("MONTH_KEY", "INTEGER"), ("SEATS", "INTEGER"), ("MONTHLY_ACTIVE_USERS", "INTEGER"),
        ("AVG_DAILY_ACTIVE_USERS", "DECIMAL(8,1)"), ("SESSIONS", "INTEGER"), ("BOARDS_CREATED", "INTEGER"),
        ("AUTOMATION_RUNS", "INTEGER"), ("API_CALLS", "INTEGER"), ("AI_ACTIONS", "INTEGER"),
        ("STORAGE_GB", "DECIMAL(10,2)"), ("SEAT_UTILIZATION", "DECIMAL(5,3)")], ["ACCOUNT_ID", "MONTH_KEY"])
    s.index("USAGE_MONTHLY", "MONTH_KEY")
    t_adopt = s.table("FEATURE_ADOPTION", [("ACCOUNT_ID", "INTEGER"), ("FEATURE_ID", "INTEGER"),
                                           ("FIRST_USED_DATE", "DATE"), ("FIRST_USED_MONTH_KEY", "INTEGER")],
                      ["ACCOUNT_ID", "FEATURE_ID"])
    t_tix = s.table("SUPPORT_TICKET", [
        ("TICKET_ID", "INTEGER"), ("ACCOUNT_ID", "INTEGER"), ("CREATED_DATE_KEY", "INTEGER"), ("CREATED_AT", "TIMESTAMP"),
        ("CHANNEL", "VARCHAR(10)"), ("CATEGORY", "VARCHAR(20)"), ("PRIORITY", "VARCHAR(8)"), ("STATUS", "VARCHAR(10)"),
        ("AGENT_NAME", "VARCHAR(30)"), ("FIRST_RESPONSE_HOURS", "DECIMAL(8,2)"), ("RESOLUTION_HOURS", "DECIMAL(8,2)", True),
        ("SLA_MET", "INTEGER"), ("CSAT_SCORE", "INTEGER", True), ("REOPENED", "INTEGER"), ("TICKET_COUNT", "INTEGER")],
        "TICKET_ID")
    s.index("SUPPORT_TICKET", "CREATED_DATE_KEY")
    t_nps = s.table("NPS_RESPONSE", [
        ("RESPONSE_ID", "INTEGER"), ("ACCOUNT_ID", "INTEGER"), ("RESPONSE_DATE_KEY", "INTEGER"), ("SCORE", "INTEGER"),
        ("NPS_CATEGORY", "VARCHAR(10)"), ("RESPONDENT_ROLE", "VARCHAR(20)"), ("RESPONSE_COUNT", "INTEGER")],
        "RESPONSE_ID")
    t_spend = s.table("MARKETING_SPEND", [
        ("MONTH_KEY", "INTEGER"), ("CHANNEL", "VARCHAR(25)"), ("REGION", "VARCHAR(20)"), ("SPEND", "DECIMAL(12,2)"),
        ("IMPRESSIONS", "INTEGER"), ("CLICKS", "INTEGER")], ["MONTH_KEY", "CHANNEL", "REGION"])

    agents = ["%s %s" % (rng.choice(FIRST), rng.choice(LAST)) for _ in range(18)]

    # trials -> accounts
    days = (END - SIM_START).days
    trial_rows = []
    acct_specs = []
    tid = 0
    names_used = set()
    for day in range(days + 1):
        d = SIM_START + datetime.timedelta(days=day)
        yf = (d - START).days / 365.25
        growth = 1.0 * (1.25 ** yf)
        weekday = 0.62 if d.weekday() >= 5 else 1.08
        season = 1 - 0.18 * (1 if d.month in (7, 8, 12) else 0) + (0.12 if d.month in (1, 9) else 0)
        lam = trials_target / ((END - START).days * 1.9) * growth * weekday * season
        n = poisson(rng, lam)
        for _ in range(n):
            tid += 1
            ch = wpick(rng, CHANNELS)
            region = wpick(rng, REGION_W)[0]
            country = wpick(rng, GEO[region])
            size = wpick(rng, [("1-10", 34), ("11-50", 30), ("51-200", 20), ("201-1000", 11), ("1001+", 5)])[0]
            if ch[0] == "Outbound Sales":
                size = wpick(rng, [("51-200", 30), ("201-1000", 45), ("1001+", 25)])[0]
            invited = max(0, int(rng.lognormvariate(math.log({"1-10": 2, "11-50": 4, "51-200": 6, "201-1000": 9,
                                                               "1001+": 12}[size]), 0.7)) - 1)
            activated = 1 if rng.random() < min(0.92, 0.42 + 0.06 * invited + 0.05 * yf) else 0
            pconv = ch[2] * (1.05 if activated else 0.15) * (1 + 0.04 * min(invited, 8)) * (1 + 0.05 * yf)
            if d >= datetime.date(2025, 1, 1):
                pconv *= 0.93        # price increase dented conversion a little
            dtc = int(min(60, max(1, rng.lognormvariate(math.log(13), 0.5))))
            converted = 1 if (rng.random() < pconv and d + datetime.timedelta(days=dtc) <= END) else 0
            aid = None
            if not converted:
                dtc = None
            else:
                acct_specs.append(dict(trial=tid, signup=d, conv=d + datetime.timedelta(days=dtc), channel=ch[0],
                                       region=region, country=country, size=size, invited=invited))
                aid = len(acct_specs)
            if d >= START:
                trial_rows.append([tid, date_key(d), d, ch[0], region, country[0], size, invited, activated, converted,
                                   dtc, aid, 1])
    for i, r in enumerate(trial_rows, 1):
        r[0] = i
        t_trial.add(*r)

    # simulate each account month by month
    ev_id = 0
    inv_id = 0
    tix_id = 0
    nps_id = 0
    acct_mrr_by_month = {}
    for aid, a in enumerate(acct_specs, 1):
        size = a["size"]
        segment = "SMB" if size in ("1-10", "11-50") else ("Mid-Market" if size in ("51-200", "201-1000") else "Enterprise")
        while True:
            nm = "%s %s%s" % (rng.choice(NAME_A), rng.choice(NAME_B), rng.choice(SUFFIX))
            if nm not in names_used:
                names_used.add(nm)
                break
        industry = wpick(rng, INDUSTRIES)[0]
        rep = None
        if segment != "SMB" or a["channel"] == "Outbound Sales":
            team = "Enterprise" if segment == "Enterprise" else "Mid-Market"
            cands = [r for r, h in reps[(a["region"], team)] if h <= a["conv"]] or [r for r, h in reps[(a["region"], team)]]
            rep = rng.choice(cands)
        conv = a["conv"]
        # initial plan & seats
        base_seats = {"1-10": 4, "11-50": 14, "51-200": 38, "201-1000": 110, "1001+": 320}[size]
        seats = max(1, int(rng.lognormvariate(math.log(base_seats), 0.5)))
        if segment == "Enterprise":
            plan = 4 if rng.random() < 0.7 else (3 if conv >= PLAN[3][6] else 2)
        elif segment == "Mid-Market":
            plan = wpick(rng, [(2, 50), (3, 40 if conv >= PLAN[3][6] else 0), (4, 10)])[0]
        else:
            plan = wpick(rng, [(1, 55), (2, 40), (3, 5 if conv >= PLAN[3][6] else 0)])[0]
        seats = max(seats, PLAN[plan][5])
        annual = rng.random() < {"SMB": 0.28, "Mid-Market": 0.55, "Enterprise": 0.85}[segment]
        discount = 0.0
        if segment == "Enterprise":
            discount = round(rng.uniform(0.10, 0.28), 2)
        elif segment == "Mid-Market" and rng.random() < 0.4:
            discount = round(rng.uniform(0.05, 0.15), 2)
        if annual:
            discount = round(min(0.35, discount + 0.15), 2)
        # latent engagement drives usage, NPS, churn
        engagement = min(1.0, max(0.05, rng.gauss(0.62 + (0.08 if annual else 0) + (0.06 if a["invited"] > 3 else 0), 0.17)))
        support_quality = rng.gauss(0, 1)

        def price(plan_id, d):
            p = PLAN[plan_id]
            return p[4] if d >= datetime.date(2025, 1, 1) else p[3]

        def mrr_of(plan_id, seats_, d, disc):
            return round(price(plan_id, d) * seats_ * (1 - disc), 2)

        mstart = month_start(conv)
        active = True
        churn_date = None
        churn_reason = None
        prev_mrr = 0.0
        ever_churned = False
        renewal_month = conv.month
        lifetime = 0.0
        feature_seen = {}
        cur = mstart
        tenure = 0
        locked_price_date = conv
        events = []
        ev_id += 1
        mrr0 = mrr_of(plan, seats, conv, discount)
        t_sub.add(ev_id, aid, date_key(conv), conv, "New", None, plan, 0, seats, mrr0, 1)
        last_nps = None
        while cur <= month_start(END):
            yf = year_frac(cur)
            if active:
                # seat growth / plan moves
                if tenure > 0:
                    growth_p = 0.05 * engagement * (1.3 if segment == "Enterprise" else 1.0)
                    if rng.random() < growth_p:
                        add = max(1, int(seats * rng.uniform(0.03, 0.15)))
                        ev_id += 1
                        old = mrr_of(plan, seats, locked_price_date, discount)
                        ed = min(END, cur + datetime.timedelta(days=rng.randint(0, 27)))
                        t_sub.add(ev_id, aid, date_key(ed), ed, "Seat Expansion", plan, plan, seats,
                                  seats + add, round(mrr_of(plan, seats + add, locked_price_date, discount) - old, 2), 1)
                        seats += add
                    elif rng.random() < 0.035 * (1.3 - engagement):
                        rem = max(1, int(seats * rng.uniform(0.05, 0.3)))
                        if seats - rem >= PLAN[plan][5]:
                            ev_id += 1
                            old = mrr_of(plan, seats, locked_price_date, discount)
                            t_sub.add(ev_id, aid, date_key(cur), cur, "Seat Reduction", plan, plan, seats, seats - rem,
                                      round(mrr_of(plan, seats - rem, locked_price_date, discount) - old, 2), 1)
                            seats -= rem
                    up_p = 0.018 * engagement * (2.5 if (plan == 2 and cur >= PLAN[3][6] and cur < datetime.date(2025, 3, 1)) else 1)
                    if plan < 4 and rng.random() < up_p:
                        to = plan + 1
                        if to == 3 and cur < PLAN[3][6]:
                            to = 4 if seats >= 50 else plan
                        if to != plan:
                            ev_id += 1
                            old = mrr_of(plan, seats, locked_price_date, discount)
                            ns = max(seats, PLAN[to][5])
                            t_sub.add(ev_id, aid, date_key(cur), cur, "Upgrade", plan, to, seats, ns,
                                      round(mrr_of(to, ns, cur, discount) - old, 2), 1)
                            plan, seats, locked_price_date = to, ns, cur
                    elif plan > 1 and rng.random() < 0.008 * (1.4 - engagement):
                        to = plan - 1
                        if to == 3 and cur < PLAN[3][6]:
                            to = 2
                        ev_id += 1
                        old = mrr_of(plan, seats, locked_price_date, discount)
                        t_sub.add(ev_id, aid, date_key(cur), cur, "Downgrade", plan, to, seats, seats,
                                  round(mrr_of(to, seats, cur, discount) - old, 2), 1)
                        plan, locked_price_date = to, cur
                # price increase takes effect at renewal
                if cur >= datetime.date(2025, 1, 1) and locked_price_date < datetime.date(2025, 1, 1):
                    if (not annual) or cur.month == renewal_month:
                        locked_price_date = cur
                mrr = mrr_of(plan, seats, locked_price_date, discount)
                # engagement drift
                engagement = min(1.0, max(0.02, engagement + rng.gauss(-0.004, 0.035) +
                                          (0.01 if cur >= datetime.date(2024, 2, 1) and rng.random() < 0.3 else 0)))
                # usage
                util = min(1.0, max(0.03, engagement * rng.uniform(0.85, 1.1)))
                mau = max(1, int(round(seats * util)))
                dau = round(mau * rng.uniform(0.35, 0.62), 1)
                sessions = int(mau * rng.uniform(14, 32))
                ai = 0
                if cur >= datetime.date(2024, 2, 1):
                    ai_adopt = min(0.85, 0.12 + 0.03 * months_between(datetime.date(2024, 2, 1), cur))
                    ai = int(mau * ai_adopt * rng.uniform(3, 18) * (1.3 if plan >= 3 else 0.8))
                automation = int(mau * (rng.uniform(4, 30) if plan >= 2 else 0) * engagement)
                api = int((rng.lognormvariate(math.log(800), 1.0) * (seats / 10)) if plan >= 3 else
                          (rng.uniform(0, 200) if plan == 2 else 0))
                boards = int(mau * rng.uniform(0.3, 1.8))
                storage = round(seats * rng.uniform(0.4, 1.6) * (1 + 0.04 * tenure), 2)
                t_use.add(aid, month_key(cur), seats, mau, dau, sessions, boards, automation, api, ai, storage,
                          round(util, 3))
                # feature adoption
                for fid, fname, fgroup, rel in FEATURES:
                    if fid in feature_seen or rel > cur:
                        continue
                    need_plan = {7: 4, 3: 2, 10: 3, 9: 2}.get(fid, 1)
                    if plan < need_plan:
                        continue
                    pa = {1: 0.95, 2: 0.6, 3: 0.12, 4: 0.18, 5: 0.10, 6: 0.08, 7: 0.25, 8: 0.09, 9: 0.08, 10: 0.10}[fid] * (0.5 + engagement)
                    if rng.random() < pa:
                        fd = cur + datetime.timedelta(days=rng.randint(0, 27))
                        if fd > END:
                            fd = END
                        feature_seen[fid] = fd
                        t_adopt.add(aid, fid, fd, month_key(fd))
                # support tickets
                tix_rate = 0.03 + math.sqrt(seats) * 0.03 + (1.4 - engagement) * 0.08
                for _ in range(poisson(rng, min(9, tix_rate))):
                    tix_id += 1
                    cd = cur + datetime.timedelta(days=rng.randint(0, 27))
                    if cd > END:
                        continue
                    created = datetime.datetime(cd.year, cd.month, cd.day, rng.randint(6, 22), rng.randint(0, 59))
                    cat = wpick(rng, TICKET_CATS)[0]
                    prio = wpick(rng, [("Low", 30), ("Normal", 48), ("High", 17), ("Urgent", 5)])[0]
                    if segment == "Enterprise" and prio == "Low":
                        prio = "Normal"
                    channel = wpick(rng, [("Email", 40), ("Chat", 38), ("Phone", 7), ("Portal", 15)])[0]
                    staff_trend = 1.0 - 0.05 * yf + (0.35 if datetime.date(2024, 10, 1) <= cd <= datetime.date(2025, 2, 28) else 0)
                    fr = max(0.05, rng.lognormvariate(math.log({"Urgent": 0.6, "High": 2.0, "Normal": 5.5, "Low": 12}[prio] *
                                                                 staff_trend * (0.7 if channel == "Chat" else 1)), 0.6))
                    open_ = (END - cd).days < 4 and rng.random() < 0.5
                    res = None if open_ else round(fr + rng.lognormvariate(math.log(14 if cat != "Bug report" else 52), 0.9), 2)
                    sla = {"Urgent": 1, "High": 4, "Normal": 8, "Low": 24}[prio]
                    csat = None
                    if not open_ and rng.random() < 0.42:
                        csat = int(max(1, min(5, round(rng.gauss(4.3 - 0.25 * (fr > sla) - 0.3 * (res and res > 72) +
                                                                0.15 * support_quality, 0.8)))))
                        if csat <= 2:
                            engagement = max(0.02, engagement - 0.05)
                    t_tix.add(tix_id, aid, date_key(cd), created, channel, cat, prio, "Open" if open_ else "Solved",
                              rng.choice(agents), round(fr, 2), res, 1 if fr <= sla else 0, csat,
                              1 if (not open_ and rng.random() < 0.06) else 0, 1)
                # NPS: twice a year
                if (tenure % 12 == 3 and rng.random() < 0.6) or (segment != "SMB" and tenure % 12 == 9 and rng.random() < 0.6):
                    for _ in range(1 if segment != "Enterprise" else rng.randint(1, 3)):
                        nps_id += 1
                        score = int(max(0, min(10, round(rng.gauss(4 + 6 * engagement + 0.3 * support_quality, 1.6)))))
                        cat = "Promoter" if score >= 9 else ("Passive" if score >= 7 else "Detractor")
                        rd = cur + datetime.timedelta(days=rng.randint(0, 27))
                        if rd <= END:
                            t_nps.add(nps_id, aid, date_key(rd), score, cat,
                                      wpick(rng, [("Admin", 30), ("Team lead", 30), ("Member", 30), ("Executive", 10)])[0], 1)
                        last_nps = score
                # churn hazard
                hazard = {"SMB": 0.034, "Mid-Market": 0.014, "Enterprise": 0.006}[segment]
                hazard *= (2.6 - 2.2 * engagement)
                hazard *= 0.55 if annual else 1.0
                if last_nps is not None and last_nps <= 6:
                    hazard *= 1.5
                if tenure < 3:
                    hazard *= 1.5
                if datetime.date(2025, 1, 1) <= cur <= datetime.date(2025, 6, 1):
                    hazard *= 1.25      # price increase
                if datetime.date(2023, 1, 1) <= cur <= datetime.date(2023, 9, 1):
                    hazard *= 1.2       # 2023 budget tightening
                can_churn = (not annual) or (cur.month == renewal_month and tenure > 0)
                new_flag = 1 if tenure == 0 else 0
                react = 0.0
                if ever_churned and prev_mrr == 0 and tenure > 0:
                    react = mrr
                if can_churn and tenure > 0 and rng.random() < (hazard * (12 if annual else 1) * (0.7 if annual else 1)):
                    # churn at end of this month: recorded next month
                    active = False
                    churn_date = cur + datetime.timedelta(days=rng.randint(0, 27))
                    if churn_date > END:
                        churn_date = END
                    churn_reason = wpick(rng, CHURN_REASONS)[0]
                    if engagement < 0.35:
                        churn_reason = "Low adoption" if rng.random() < 0.6 else churn_reason
                    ev_id += 1
                    t_sub.add(ev_id, aid, date_key(churn_date), churn_date, "Churn", plan, None, seats, 0, -mrr, 1)
                delta = mrr - prev_mrr
                new_mrr = mrr if new_flag else 0.0
                exp = delta if (delta > 0 and not new_flag and not react) else 0.0
                con = -delta if (delta < 0) else 0.0
                t_mrr.add(aid, month_key(cur), plan, seats, "Annual" if annual else "Monthly", mrr, round(mrr * 12, 2),
                          round(new_mrr, 2), round(exp, 2), round(-con, 2), 0.0, round(react, 2),
                          round(new_mrr + exp - con + react, 2), discount * 100, 1, new_flag, 0, tenure,
                          month_key(mstart))
                acct_mrr_by_month[(aid, month_key(cur))] = mrr
                # invoices
                if (not annual) or cur.month == renewal_month or tenure == 0:
                    inv_id += 1
                    idate = cur + datetime.timedelta(days=(conv.day - 1) if conv.day <= 28 else 27)
                    if idate > END:
                        idate = END
                    months_billed = 12 if annual else 1
                    subtotal = round(price(plan, locked_price_date) * seats * months_billed, 2)
                    disc_amt = round(subtotal * discount, 2)
                    tax = round((subtotal - disc_amt) * (0.0 if a["region"] == "North America" else 0.08 if a["region"] == "APAC" else 0.12 if a["region"] == "LATAM" else 0.2) * (0 if a["region"] == "EMEA" and rng.random() < 0.5 else 1), 2)
                    total = round(subtotal - disc_amt + tax, 2)
                    method = "Invoice" if (segment == "Enterprise" or total > 15000) else wpick(rng, [("Card", 78), ("ACH", 12), ("PayPal", 10)])[0]
                    status = "Paid"
                    r = rng.random()
                    if method == "Card" and r < 0.035:
                        status = "Failed"
                    elif r < 0.008:
                        status = "Refunded"
                    due = idate + datetime.timedelta(days=30 if method == "Invoice" else 0)
                    dtp = None
                    paid = None
                    if status in ("Paid", "Refunded"):
                        dtp = int(max(0, rng.lognormvariate(math.log(24), 0.5))) if method == "Invoice" else rng.choice([0, 0, 0, 1, 2])
                        paid = idate + datetime.timedelta(days=dtp)
                        if paid > END:
                            status, paid, dtp = ("Open" if method == "Invoice" else "Paid"), (None if method == "Invoice" else END), (None if method == "Invoice" else 0)
                    if status == "Paid" and method == "Invoice" and paid and (paid - due).days > 0:
                        pass
                    if status == "Open" and (END - due).days > 0:
                        status = "Overdue"
                    t_inv.add(inv_id, "INV-%07d" % (100000 + inv_id), aid, date_key(idate), idate, due, plan,
                              "Annual" if annual else "Monthly", subtotal, disc_amt, tax, total, "USD", status, method,
                              paid, dtp, 1)
                    if status in ("Paid",):
                        lifetime += total - tax
                prev_mrr = mrr
            else:
                # churned month: record the churn movement once, then maybe reactivate in a later month
                just_churned = prev_mrr > 0
                if just_churned:
                    t_mrr.add(aid, month_key(cur), plan, 0, "Annual" if annual else "Monthly", 0.0, 0.0, 0.0, 0.0, 0.0,
                              round(-prev_mrr, 2), 0.0, round(-prev_mrr, 2), discount * 100, 0, 0, 1, tenure,
                              month_key(mstart))
                    prev_mrr = 0.0
                    ever_churned = True
                if not just_churned and churn_reason in ("Budget cuts", "Missing features", "Low adoption") \
                        and rng.random() < 0.012:
                    active = True
                    engagement = max(engagement, 0.45)
                    seats = max(PLAN[plan][5], int(seats * rng.uniform(0.4, 0.9)))
                    locked_price_date = cur
                    ev_id += 1
                    t_sub.add(ev_id, aid, date_key(cur), cur, "Reactivation", None, plan, 0, seats,
                              mrr_of(plan, seats, cur, discount), 1)
                    churn_date, churn_reason = None, None
                    continue  # emit this month as active
            cur = next_month(cur)
            tenure += 1
        status = "Active" if active else "Churned"
        health = int(max(1, min(100, round(engagement * 100 + rng.gauss(0, 6))))) if active else int(max(1, round(engagement * 50)))
        lat, lon = a["country"][2] + rng.uniform(-2, 2), a["country"][3] + rng.uniform(-2, 2)
        t_acct.add(aid, nm, industry, size, segment, a["region"], a["country"][0], round(lat, 3), round(lon, 3),
                   a["channel"], rep, a["signup"], conv, month_key(conv), conv.year, "%d-Q%d" % (conv.year, (conv.month - 1) // 3 + 1),
                   "Annual" if annual else "Monthly", status, churn_date, churn_reason, health, plan if active else None,
                   seats if active else 0, mrr_of(plan, seats, locked_price_date, discount) if active else 0.0,
                   round(lifetime, 2), 1)

    # marketing spend
    for mo in months:
        yf = year_frac(mo)
        for ch, w, rate in CHANNELS:
            for region, rw in REGION_W:
                trials_est = 16000 / 59 * (w / 100) * (rw / 100) * (0.75 * 1.55 ** yf)
                spend = round(trials_est * CHANNEL_CPA[ch] * rng.uniform(0.85, 1.2) * (1.06 ** yf), 2)
                if ch in ("Organic Search", "Direct"):
                    spend = round(spend * 0.6, 2)   # content & brand cost
                ctr = {"Paid Search": 0.045, "Paid Social": 0.011, "Organic Search": 0.03}.get(ch, 0.02)
                impressions = int(spend * rng.uniform(55, 140)) if ch in ("Paid Search", "Paid Social") else int(trials_est * rng.uniform(300, 900))
                t_spend.add(month_key(mo), ch, region, spend, impressions, int(impressions * ctr * rng.uniform(0.8, 1.2)))

    # keep only what falls inside the published window (Jan 2022 on)
    k0 = month_key(START)
    t_mrr.rows = [r for r in t_mrr.rows if r[1] >= k0]
    t_use.rows = [r for r in t_use.rows if r[1] >= k0]
    t_sub.rows = [r for r in t_sub.rows if r[3] >= START]
    t_tix.rows = [r for r in t_tix.rows if r[3].date() >= START]
    t_nps.rows = [r for r in t_nps.rows if r[2] >= date_key(START)]
    t_inv.rows = [r for r in t_inv.rows if r[4] >= START]
    gone = {r[0] for r in t_acct.rows if r[18] is not None and r[18] < START}   # churned before the window
    t_acct.rows = [r for r in t_acct.rows if r[0] not in gone]
    t_adopt.rows = [r for r in t_adopt.rows if r[0] not in gone]
    t_mrr.rows = [r for r in t_mrr.rows if r[0] not in gone]
    t_mrr.rows.sort(key=lambda r: (r[1], r[0]))
    t_use.rows.sort(key=lambda r: (r[1], r[0]))
    t_sub.rows.sort(key=lambda r: (r[3], r[0]))
    t_sub.rows = [(i,) + tuple(r[1:]) for i, r in enumerate(t_sub.rows, 1)]
    t_tix.rows.sort(key=lambda r: (r[3], r[0]))
    t_tix.rows = [(i,) + tuple(r[1:]) for i, r in enumerate(t_tix.rows, 1)]
    t_nps.rows.sort(key=lambda r: (r[2], r[0]))
    t_nps.rows = [(i,) + tuple(r[1:]) for i, r in enumerate(t_nps.rows, 1)]
    t_inv.rows.sort(key=lambda r: (r[4], r[0]))
    t_inv.rows = [(i, "INV-%07d" % (100000 + i)) + tuple(r[2:]) for i, r in enumerate(t_inv.rows, 1)]

    for tbl, col, ref, rcol in [
        ("TRIAL", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"), ("ACCOUNT", "SALES_REP_ID", "SALES_REP", "REP_ID"),
        ("ACCOUNT", "CURRENT_PLAN_ID", "PLAN", "PLAN_ID"), ("SUBSCRIPTION_EVENT", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"),
        ("MRR_MONTHLY", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"), ("MRR_MONTHLY", "PLAN_ID", "PLAN", "PLAN_ID"),
        ("MRR_MONTHLY", "MONTH_KEY", "DIM_MONTH", "MONTH_KEY"), ("INVOICE", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"),
        ("USAGE_MONTHLY", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"), ("FEATURE_ADOPTION", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"),
        ("FEATURE_ADOPTION", "FEATURE_ID", "FEATURE", "FEATURE_ID"), ("SUPPORT_TICKET", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"),
        ("NPS_RESPONSE", "ACCOUNT_ID", "ACCOUNT", "ACCOUNT_ID"),
    ]:
        s.fk(tbl, col, ref, rcol)
    return s


def poisson(rng, lam):
    if lam <= 0:
        return 0
    if lam > 30:
        return max(0, int(round(rng.gauss(lam, math.sqrt(lam)))))
    l, k, p = math.exp(-lam), 0, 1.0
    while True:
        p *= rng.random()
        if p <= l:
            return k
        k += 1
