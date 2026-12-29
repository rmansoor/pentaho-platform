# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""The retail sample company (COMPANY below): a synthetic home, garden and outdoor retailer with stores and a web shop, Jan 2022 - Nov 2026.

Customers, products in 20 categories and 6 departments, promotions, orders and order lines (the sales fact), returns,
and monthly stock by warehouse. Built-in shapes: a Nov-Dec peak and a spring garden season; online share growing from
about a fifth of orders to about two fifths; a 6% price increase in March 2023; promotions that lift orders and cut
margin (Black Friday week has the deepest discount, 25%, and lifts orders most); returns that differ by category and
are higher online; a patio-heater supply gap in Aug-Oct 2023 with sales lost; loyalty members who spend far more than
other customers.

All people, places, products and numbers are synthetic.
The size is held under 6 MB: the tables are small on purpose.
"""

import datetime
import math
import random

from sqlscript import Script, add_date_dimension, date_key, month_key

# The company's name is a working name until the owner confirms it (CWBA-525). NAME is the one place it is written:
# the company, its private-label brand and its store names come from it, here and in the metadata domain and the Studio
# samples (metadata_spec.py, studio_samples.py). Identifiers (database, connection, catalog, domain, folder, dataset
# ids) say "retail" and never the name. To rename: change NAME, then run generate.py, metadata_spec.py with
# MetadataBuilder.java, and studio_samples.py (README.md).
NAME = "Larkfield"
COMPANY = NAME + " Outfitters"
PRIVATE_LABEL = NAME + " Home"
# Web orders belong to the store "Web shop" and lines without a promotion to "No promotion", so every order and line
# has a store and a promotion: the metadata models join them with inner joins, which Pentaho Metadata writes as a flat
# join that HSQLDB answers at once (its nested outer joins took 10-15 s a query; CWBA-525).
WEB_STORE_ID = 0
NO_PROMO_ID = 0
SKU_PREFIX = "RT"   # SKUs and order numbers: neutral, so a rename leaves them as they are
START = datetime.date(2022, 1, 1)
END = datetime.date(2026, 11, 30)
SIM_START = datetime.date(2019, 1, 1)   # customers sign up from here, so 2022 opens with an existing base

# department, category, price low, price high, margin, return rate, products
CATEGORIES = [
    ("Garden", "Planters & Pots", 12, 60, 0.52, 0.04, 7),
    ("Garden", "Garden Tools", 10, 90, 0.48, 0.05, 7),
    ("Garden", "Outdoor Lighting", 15, 120, 0.50, 0.07, 7),
    ("Garden", "Seeds & Bulbs", 3, 15, 0.62, 0.02, 6),
    ("Outdoor Living", "Patio Furniture", 80, 600, 0.42, 0.06, 8),
    ("Outdoor Living", "Grills & Smokers", 120, 900, 0.36, 0.08, 7),
    ("Outdoor Living", "Patio Heaters", 150, 500, 0.40, 0.07, 6),
    ("Outdoor Living", "Hammocks & Swings", 40, 250, 0.47, 0.05, 6),
    ("Kitchen", "Cookware", 25, 250, 0.46, 0.05, 8),
    ("Kitchen", "Small Appliances", 30, 300, 0.34, 0.11, 8),
    ("Kitchen", "Knives & Cutlery", 20, 200, 0.50, 0.04, 6),
    ("Kitchen", "Food Storage", 8, 45, 0.55, 0.03, 6),
    ("Home Decor", "Rugs", 40, 400, 0.45, 0.08, 7),
    ("Home Decor", "Wall Art", 20, 180, 0.58, 0.06, 7),
    ("Home Decor", "Candles & Scents", 8, 40, 0.60, 0.03, 6),
    ("Home Decor", "Throws & Pillows", 15, 90, 0.54, 0.05, 7),
    ("Pet", "Dog Beds & Toys", 10, 120, 0.50, 0.05, 6),
    ("Pet", "Cat Trees & Toys", 10, 150, 0.50, 0.05, 5),
    ("Office & Study", "Desk Accessories", 8, 90, 0.52, 0.04, 6),
    ("Office & Study", "Lamps", 20, 150, 0.48, 0.07, 6),
]
# month factors, January to December
BASE_SEASON = [0.80, 0.78, 0.92, 1.00, 1.06, 1.02, 0.96, 0.95, 0.94, 1.02, 1.45, 1.70]
# department: month -> extra factor for that department's products
DEPT_SEASON = {
    "Garden": {3: 1.8, 4: 2.3, 5: 2.3, 6: 1.6, 7: 1.0, 8: 0.7, 9: 0.6, 10: 0.5, 11: 0.5, 12: 0.5, 1: 0.5, 2: 0.7},
    "Outdoor Living": {3: 1.2, 4: 1.7, 5: 2.0, 6: 2.1, 7: 1.8, 8: 1.3, 9: 0.8, 10: 0.5, 11: 0.5, 12: 0.4, 1: 0.4, 2: 0.5},
    "Kitchen": {11: 1.5, 12: 1.6, 1: 0.9, 2: 0.9},
    "Home Decor": {10: 1.2, 11: 1.4, 12: 1.5, 1: 0.9},
    "Office & Study": {8: 1.5, 9: 1.4, 1: 1.2},
}
HEATER_WINTER = {10: 2.5, 11: 3.0, 12: 3.0, 1: 2.0, 2: 1.5, 3: 0.8}   # patio heaters sell in the cold months
PRICE_STEP_DATE = datetime.date(2023, 3, 1)
PRICE_STEP = 1.06
HEATER_GAP = (datetime.date(2023, 8, 1), datetime.date(2023, 10, 31))   # the supply gap

BRANDS = [("Fernhill", 1.0), ("Oakbarrel", 1.0), ("Tidewater", 1.0), ("Kestrel", 1.0), ("Plum & Pine", 1.0),
          ("Marrow Lane", 1.0), ("Hollow Creek", 1.0), (PRIVATE_LABEL, 2.2)]   # the last is the private label
ADJECTIVES = ["Classic", "Heritage", "Everyday", "Studio", "Meadow", "Harbor", "Summit", "Cedar", "Linen", "Slate",
              "Copper", "Willow", "Orchard", "Prairie", "Coastal", "Alpine", "Ember", "Juniper", "Maple", "Sage"]
NOUNS = {
    "Planters & Pots": ["Planter", "Pot Set", "Window Box", "Plant Stand", "Trough Planter", "Hanging Basket", "Urn"],
    "Garden Tools": ["Pruner", "Trowel Set", "Garden Fork", "Hose Reel", "Watering Can", "Hedge Shears", "Wheelbarrow"],
    "Outdoor Lighting": ["Path Light", "String Lights", "Lantern", "Solar Spotlight", "Post Light", "Fire Bowl Light", "Porch Sconce"],
    "Seeds & Bulbs": ["Herb Seed Pack", "Tulip Bulbs", "Wildflower Mix", "Tomato Seeds", "Lavender Seeds", "Sunflower Seeds"],
    "Patio Furniture": ["Dining Set", "Lounge Chair", "Bistro Table", "Sofa Set", "Bench", "Side Table", "Adirondack Chair", "Umbrella"],
    "Grills & Smokers": ["Gas Grill", "Charcoal Kettle", "Pellet Smoker", "Griddle", "Portable Grill", "Grill Cover", "Smoker Box"],
    "Patio Heaters": ["Standing Heater", "Tabletop Heater", "Fire Column", "Wall Heater", "Pyramid Heater", "Propane Heater"],
    "Hammocks & Swings": ["Rope Hammock", "Hammock Stand", "Porch Swing", "Tree Swing", "Hanging Chair", "Quilted Hammock"],
    "Cookware": ["Skillet", "Dutch Oven", "Saucepan Set", "Roasting Pan", "Stockpot", "Sheet Pan Set", "Wok", "Griddle Pan"],
    "Small Appliances": ["Stand Mixer", "Air Fryer", "Slow Cooker", "Blender", "Toaster Oven", "Kettle", "Rice Cooker", "Coffee Maker"],
    "Knives & Cutlery": ["Chef Knife", "Knife Block Set", "Paring Set", "Bread Knife", "Steak Knife Set", "Cleaver"],
    "Food Storage": ["Container Set", "Glass Jar Set", "Bread Box", "Snack Bags", "Pantry Canisters", "Lunch Box"],
    "Rugs": ["Area Rug", "Runner", "Outdoor Rug", "Round Rug", "Shag Rug", "Kitchen Mat", "Entry Mat"],
    "Wall Art": ["Framed Print", "Canvas Print", "Mirror", "Wall Clock", "Tapestry", "Shelf Set", "Metal Sign"],
    "Candles & Scents": ["Soy Candle", "Diffuser", "Candle Trio", "Wax Melts", "Room Spray", "Incense Set"],
    "Throws & Pillows": ["Throw Blanket", "Cushion Cover", "Floor Pillow", "Knit Throw", "Bolster", "Quilt", "Pillow Pair"],
    "Dog Beds & Toys": ["Orthopedic Bed", "Chew Toy Set", "Travel Bowl", "Leash", "Cooling Mat", "Crate Pad"],
    "Cat Trees & Toys": ["Cat Tree", "Scratching Post", "Window Perch", "Toy Mice Set", "Tunnel", "Cat Bed"],
    "Desk Accessories": ["Desk Organizer", "Notebook Set", "Pen Cup", "Monitor Stand", "Desk Mat", "Cable Box"],
    "Lamps": ["Desk Lamp", "Floor Lamp", "Reading Light", "Table Lamp", "Clip Lamp", "Arc Lamp"],
}
# region -> (state, city) places; stores are in the first of each pair
PLACES = {
    "Northeast": [("MA", "Boston"), ("NY", "Albany"), ("PA", "Pittsburgh"), ("NJ", "Newark"), ("CT", "Hartford")],
    "South": [("GA", "Atlanta"), ("TX", "Austin"), ("NC", "Raleigh"), ("FL", "Tampa"), ("TN", "Nashville")],
    "Midwest": [("IL", "Chicago"), ("OH", "Columbus"), ("MN", "Minneapolis"), ("MI", "Detroit"), ("MO", "St. Louis")],
    "West": [("CA", "Sacramento"), ("WA", "Seattle"), ("CO", "Denver"), ("OR", "Portland"), ("AZ", "Tempe")],
}
REGION_W = [("Northeast", 24), ("South", 30), ("Midwest", 22), ("West", 24)]
STORES = [("Boston", "MA", "Northeast", 2012), ("Pittsburgh", "PA", "Northeast", 2015), ("Atlanta", "GA", "South", 2013),
          ("Austin", "TX", "South", 2016), ("Raleigh", "NC", "South", 2019), ("Chicago", "IL", "Midwest", 2012),
          ("Columbus", "OH", "Midwest", 2017), ("Minneapolis", "MN", "Midwest", 2018), ("Sacramento", "CA", "West", 2014),
          ("Denver", "CO", "West", 2020)]
WAREHOUSES = [("Harrisburg DC", "PA", "Northeast", 0.45), ("Dallas DC", "TX", "South", 0.35), ("Reno DC", "NV", "West", 0.20)]
LOYALTY = [("Member", 70, 1.0), ("Silver", 20, 2.4), ("Gold", 8, 5.0), ("Platinum", 2, 11.0)]
ACQ = [("Organic Search", 32), ("Paid Search", 22), ("Social", 14), ("Email", 12), ("Referral", 10), ("Store Walk-in", 10)]
PAYMENT = [("Credit card", 58), ("Debit card", 20), ("Gift card", 7), ("Digital wallet", 15)]
RETURN_REASONS = [("Changed mind", 30, True), ("Not as described", 22, True), ("Damaged in shipping", 16, False),
                  ("Defective", 14, False), ("Arrived late", 10, True), ("Wrong item sent", 8, True)]
FIRST = ["Avery", "Jordan", "Morgan", "Riley", "Casey", "Quinn", "Reese", "Rowan", "Skyler", "Dana", "Emerson",
         "Harper", "Kendall", "Logan", "Parker", "Sage", "Taylor", "Blake", "Cameron", "Drew", "Elliot", "Finley",
         "Hayden", "Jesse", "Kai", "Lane", "Mika", "Noel", "Oakley", "Peyton", "Robin", "Sasha", "Tatum", "Wren",
         "Priya", "Wei", "Mateo", "Amara", "Leila", "Tomas", "Ingrid", "Hiro", "Nia", "Omar", "Elena", "Ravi",
         "Sofia", "Daniel", "Grace", "Marcus", "Olivia", "Ethan", "Hannah", "Lucas", "Maya", "Nora", "Isaac", "Zoe"]
LAST = ["Nguyen", "Patel", "Kim", "Garcia", "Smith", "Johansson", "Müller", "Rossi", "Okafor", "Silva", "Chen", "Brown",
        "Davis", "Lopez", "Wilson", "Anderson", "Thomas", "Moore", "Martin", "Jackson", "Thompson", "White", "Harris",
        "Clark", "Lewis", "Walker", "Hall", "Young", "King", "Wright", "Scott", "Green", "Baker", "Adams", "Nelson",
        "Hill", "Campbell", "Mitchell", "Roberts", "Carter", "Phillips", "Evans", "Turner", "Torres", "Parker", "Collins",
        "Edwards", "Stewart", "Morris", "Murphy", "Cook", "Rogers", "Reed", "Bailey", "Cooper", "Howard", "Ward", "Cox"]
# Names that the old sample users carried: no sample person may be called that (CWBA-525, plan question 8).
RESERVED = {"suzy", "pat", "tiffany", "bob", "joe"}
assert not RESERVED & {n.lower() for n in FIRST + LAST}, "a sample person carries a name of an old sample user"


def wpick(rng, items):
    total = sum(it[1] for it in items)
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


def black_friday(year):
    d = datetime.date(year, 11, 1)
    thursdays = [d + datetime.timedelta(days=i) for i in range(30) if (d + datetime.timedelta(days=i)).weekday() == 3]
    return thursdays[3] + datetime.timedelta(days=1)      # the day after the fourth Thursday


def promotions():
    """(name, start, end, discount, category or None), per year."""
    out = []
    for y in range(2022, 2027):
        bf = black_friday(y)
        out += [
            ("New Year Reset %d" % y, datetime.date(y, 1, 2), datetime.date(y, 1, 15), 0.10, "Food Storage"),
            ("Spring Garden Kickoff %d" % y, datetime.date(y, 3, 15), datetime.date(y, 4, 15), 0.15, "Garden"),
            ("Summer Patio Sale %d" % y, datetime.date(y, 6, 20), datetime.date(y, 7, 10), 0.20, "Outdoor Living"),
            ("Back to Study %d" % y, datetime.date(y, 8, 15), datetime.date(y, 9, 10), 0.10, "Office & Study"),
            ("Black Friday Week %d" % y, bf - datetime.timedelta(days=3), bf + datetime.timedelta(days=3), 0.25, None),
            ("Holiday Decor Event %d" % y, datetime.date(y, 12, 1), datetime.date(y, 12, 15), 0.15, "Home Decor"),
        ]
    return [p for p in out if p[1] <= END]


def build(rng, orders_target=9000, customers_target=3000):
    s = Script("%s sample data (retail database)" % COMPANY,
               """A synthetic home, garden and outdoor retailer with stores and a web shop, Jan 2022 - Nov 2026: customers,
products, promotions, orders and order lines, returns and monthly stock. Load into the 'retail' HSQLDB database.""")
    add_date_dimension(s, START, END)
    t_month = s.table("DIM_MONTH", [("MONTH_KEY", "INTEGER"), ("MONTH_START", "DATE"), ("YEAR_ID", "INTEGER"),
                                    ("QTR_ID", "INTEGER"), ("QTR_NAME", "VARCHAR(4)"), ("MONTH_ID", "INTEGER"),
                                    ("MONTH_NAME", "CHAR(3)"), ("YEAR_MONTH", "VARCHAR(7)")], "MONTH_KEY")
    months = []
    m = month_start(START)
    while m <= END:
        months.append(m)
        t_month.add(month_key(m), m, m.year, (m.month - 1) // 3 + 1, "QTR%d" % ((m.month - 1) // 3 + 1), m.month,
                    m.strftime("%b"), "%d-%02d" % (m.year, m.month))
        m = next_month(m)

    # ---- categories and products
    t_cat = s.table("CATEGORY", [("CATEGORY_ID", "INTEGER"), ("DEPARTMENT", "VARCHAR(20)"), ("CATEGORY_NAME", "VARCHAR(24)"),
                                 ("RETURN_RATE_PLAN", "DECIMAL(4,3)")], "CATEGORY_ID")
    cats = []
    for i, (dept, name, lo, hi, margin, ret, n) in enumerate(CATEGORIES, 1):
        t_cat.add(i, dept, name, ret)
        cats.append({"id": i, "dept": dept, "name": name, "lo": lo, "hi": hi, "margin": margin, "ret": ret, "n": n})
    cat_by_name = {c["name"]: c for c in cats}

    t_prod = s.table("PRODUCT", [("PRODUCT_ID", "INTEGER"), ("SKU", "VARCHAR(10)"), ("PRODUCT_NAME", "VARCHAR(60)"),
                                 ("CATEGORY_ID", "INTEGER"), ("BRAND", "VARCHAR(24)"), ("IS_PRIVATE_LABEL", "CHAR(1)"),
                                 ("LIST_PRICE", "DECIMAL(8,2)"), ("UNIT_COST", "DECIMAL(8,2)"), ("LAUNCH_DATE", "DATE"),
                                 # the category's names again: a product dimension that needs no join
                                 ("DEPARTMENT", "VARCHAR(20)"), ("CATEGORY_NAME", "VARCHAR(24)")],
                        "PRODUCT_ID")
    products = []
    pid = 0
    for c in cats:
        used = set()
        for k in range(c["n"]):
            pid += 1
            noun = NOUNS[c["name"]][k % len(NOUNS[c["name"]])]
            brand = wpick(rng, BRANDS)[0]
            while True:
                adj = rng.choice(ADJECTIVES)
                if (adj, noun) not in used:
                    used.add((adj, noun))
                    break
            # a skewed price inside the category's range, rounded to a retail price ending in .99 or .00
            price = c["lo"] + (c["hi"] - c["lo"]) * (rng.random() ** 1.7)
            price = float(round(price)) - 0.01 if price >= 20 else round(price * 2) / 2 - 0.01
            price = max(price, c["lo"] - 0.01)
            launch = START - datetime.timedelta(days=rng.randint(200, 1500)) if rng.random() < 0.8 else \
                START + datetime.timedelta(days=rng.randint(30, 1500))
            cost = round(price * (1 - c["margin"] + rng.uniform(-0.04, 0.04)), 2)
            pop = math.exp(rng.gauss(0, 0.7))
            t_prod.add(pid, "%s-%05d" % (SKU_PREFIX, 10000 + pid), "%s %s %s" % (brand, adj, noun), c["id"], brand,
                       "Y" if brand == PRIVATE_LABEL else "N", round(price, 2), cost, launch, c["dept"], c["name"])
            products.append({"id": pid, "cat": c, "price": round(price, 2), "cost": cost, "pop": pop, "launch": launch})

    # ---- stores, warehouses
    t_store = s.table("STORE", [("STORE_ID", "INTEGER"), ("STORE_NAME", "VARCHAR(30)"), ("CITY", "VARCHAR(20)", True),
                                ("STATE", "CHAR(2)", True), ("REGION", "VARCHAR(10)"), ("OPEN_YEAR", "INTEGER")], "STORE_ID")
    t_store.add(WEB_STORE_ID, "Web shop", None, None, "Online", 2019)
    stores = []
    for i, (city, st, region, yr) in enumerate(STORES, 1):
        t_store.add(i, "%s %s" % (NAME, city), city, st, region, yr)
        stores.append({"id": i, "region": region})
    t_wh = s.table("WAREHOUSE", [("WAREHOUSE_ID", "INTEGER"), ("WAREHOUSE_NAME", "VARCHAR(20)"), ("STATE", "CHAR(2)"),
                                 ("REGION", "VARCHAR(10)")], "WAREHOUSE_ID")
    for i, (name, st, region, _) in enumerate(WAREHOUSES, 1):
        t_wh.add(i, name, st, region)

    # ---- promotions
    t_promo = s.table("PROMOTION", [("PROMO_ID", "INTEGER"), ("PROMO_NAME", "VARCHAR(32)"), ("START_DATE", "DATE"),
                                    ("END_DATE", "DATE"), ("DISCOUNT_PCT", "DECIMAL(4,2)"), ("DEPARTMENT", "VARCHAR(20)"),
                                    ("CATEGORY_ID", "INTEGER", True)], "PROMO_ID")
    t_promo.add(NO_PROMO_ID, "No promotion", START, END, 0.0, "All", None)
    promos = []
    for i, (name, a, b, disc, scope) in enumerate(promotions(), 1):
        b = min(b, END)
        dept = scope if scope in {c["dept"] for c in cats} else None
        cat = cat_by_name.get(scope)
        t_promo.add(i, name, a, b, disc, dept or ("All" if scope is None else cat["dept"]), cat["id"] if cat else None)
        promos.append({"id": i, "a": a, "b": b, "disc": disc, "dept": dept, "cat": cat["name"] if cat else None})

    # ---- customers
    t_cust = s.table("CUSTOMER", [("CUSTOMER_ID", "INTEGER"), ("FIRST_NAME", "VARCHAR(16)"), ("LAST_NAME", "VARCHAR(16)"),
                                  ("CITY", "VARCHAR(20)"), ("STATE", "CHAR(2)"), ("REGION", "VARCHAR(10)"),
                                  ("SIGNUP_DATE", "DATE"), ("LOYALTY_TIER", "VARCHAR(10)"),
                                  ("ACQUISITION_CHANNEL", "VARCHAR(16)")], "CUSTOMER_ID")
    customers = []
    for cid in range(1, customers_target + 1):
        region = wpick(rng, REGION_W)[0]
        st, city = rng.choice(PLACES[region])
        tier = wpick(rng, [(n, w, m) for n, w, m in LOYALTY])
        # most sign up before 2022, and the web shop grows the base afterwards
        if rng.random() < 0.55:
            signup = SIM_START + datetime.timedelta(days=rng.randint(0, (START - SIM_START).days - 1))
        else:
            signup = START + datetime.timedelta(days=int((END - START).days * rng.random() ** 1.25))
        t_cust.add(cid, rng.choice(FIRST), rng.choice(LAST), city, st, region, signup, tier[0], wpick(rng, ACQ)[0])
        customers.append({"id": cid, "region": region, "signup": signup, "w": tier[2]})
    stores_by_region = {}
    for st in stores:
        stores_by_region.setdefault(st["region"], []).append(st["id"])

    # ---- orders and order lines
    t_ord = s.table("SALES_ORDER", [
        ("ORDER_ID", "INTEGER"), ("ORDER_NO", "VARCHAR(12)"), ("CUSTOMER_ID", "INTEGER"), ("ORDER_DATE_KEY", "INTEGER"),
        ("CHANNEL", "VARCHAR(5)"), ("STORE_ID", "INTEGER"), ("PROMO_ID", "INTEGER"),
        ("SHIP_METHOD", "VARCHAR(16)"), ("PAYMENT_METHOD", "VARCHAR(16)"), ("SHIP_DATE", "DATE", True),
        ("DELIVERED_DATE", "DATE", True), ("DELIVERY_DAYS", "INTEGER", True), ("ITEM_COUNT", "INTEGER"),
        ("SUBTOTAL", "DECIMAL(10,2)"), ("DISCOUNT", "DECIMAL(10,2)"), ("SHIPPING", "DECIMAL(8,2)"),
        ("TAX", "DECIMAL(8,2)"), ("TOTAL", "DECIMAL(10,2)")], "ORDER_ID")
    s.index("SALES_ORDER", "ORDER_DATE_KEY")
    t_line = s.table("ORDER_LINE", [
        ("LINE_ID", "INTEGER"), ("ORDER_ID", "INTEGER"), ("ORDER_DATE_KEY", "INTEGER"), ("PRODUCT_ID", "INTEGER"),
        ("QUANTITY", "INTEGER"), ("UNIT_PRICE", "DECIMAL(8,2)"), ("DISCOUNT_AMT", "DECIMAL(8,2)"),
        ("LINE_TOTAL", "DECIMAL(10,2)"), ("LINE_COST", "DECIMAL(10,2)"),
        # the order's keys again, so the sales fact needs no join (cubes, metadata models, datasets)
        ("CUSTOMER_ID", "INTEGER"), ("CHANNEL", "VARCHAR(5)"), ("STORE_ID", "INTEGER"),
        ("PROMO_ID", "INTEGER"), ("RETURNED", "INTEGER")], "LINE_ID",
        "Order lines: the sales fact. STORE_ID is the web shop's (0) for web lines; PROMO_ID is the promotion that discounted "
        "this line, or 0 (no promotion); RETURNED is 1 when it came back.")
    s.index("ORDER_LINE", "ORDER_DATE_KEY")
    s.index("ORDER_LINE", "PRODUCT_ID")
    t_ret = s.table("RETURN_LINE", [
        ("LINE_ID", "INTEGER"), ("RETURN_DATE_KEY", "INTEGER"), ("REASON", "VARCHAR(20)"), ("REFUND_AMOUNT", "DECIMAL(10,2)"),
        ("RESTOCKED", "CHAR(1)"),
        # the line's keys again, so the returns fact needs no join
        ("PRODUCT_ID", "INTEGER"), ("CUSTOMER_ID", "INTEGER"), ("CHANNEL", "VARCHAR(5)"), ("QUANTITY", "INTEGER")],
        "LINE_ID", "Returned order lines, one row per line that came back.")
    s.index("RETURN_LINE", "RETURN_DATE_KEY")

    # how many orders each month: a growing base times the season, scaled to the target
    expected = []
    for i, mo in enumerate(months):
        expected.append((1.0 + 0.04 * (i / 12.0)) * BASE_SEASON[mo.month - 1])
    scale = orders_target / sum(expected)

    def online_share(d):
        return min(0.43, 0.20 + 0.215 * ((d - START).days / 365.25) / 4.9 * 1.0)   # about a fifth to two fifths

    def promo_for(d, cat):
        best = None
        for p in promos:
            if p["a"] <= d <= p["b"] and (p["dept"] is None and p["cat"] is None or p["dept"] == cat["dept"] or p["cat"] == cat["name"]):
                if best is None or p["disc"] > best["disc"]:
                    best = p
        return best

    def product_weight(p, d):
        c = p["cat"]
        w = p["pop"] * (1.0 + 0.15 * c["n"] / 8)
        w *= DEPT_SEASON.get(c["dept"], {}).get(d.month, 1.0)
        if c["name"] == "Patio Heaters":
            w *= HEATER_WINTER.get(d.month, 0.35)
            if HEATER_GAP[0] <= d <= HEATER_GAP[1] or d.year == 2023 and d.month == 11:
                w *= 0.12                       # the supply gap: sales lost, then a slow restart
        if p["launch"] > d:
            return 0.0
        return w

    def day_weights(mo):
        ds, w = [], []
        d = mo
        while d < next_month(mo) and d <= END:
            weight = 1.15 if d.weekday() >= 5 else 1.0
            for p in promos:
                if p["a"] <= d <= p["b"]:
                    weight *= 1.0 + 3.0 * p["disc"]
            ds.append(d)
            w.append(weight)
            d += datetime.timedelta(days=1)
        return ds, w

    stock_sold = {}                              # (product, month key) -> units
    order_id = 0
    line_id = 0
    cust_cum = []
    acc = 0.0
    for c in customers:
        acc += c["w"]
        cust_cum.append(acc)
    import bisect

    for mo, exp in zip(months, expected):
        n_orders = max(1, int(round(exp * scale * rng.uniform(0.94, 1.06))))
        ds, dw = day_weights(mo)
        days = sorted(rng.choices(ds, weights=dw, k=n_orders))
        pweights_cache = {}
        for d in days:
            channel = "Web" if rng.random() < online_share(d) else "Store"
            # a customer who has signed up by then, the better tiers more often
            while True:
                ci = bisect.bisect_left(cust_cum, rng.random() * acc)
                cu = customers[min(ci, len(customers) - 1)]
                if cu["signup"] <= d:
                    break
            store_id = WEB_STORE_ID
            if channel == "Store":
                near = stores_by_region.get(cu["region"]) or [st["id"] for st in stores]
                store_id = rng.choice(near) if rng.random() < 0.85 else rng.choice(stores)["id"]
            n_lines = wpick(rng, [(1, 42), (2, 30), (3, 15), (4, 8), (5, 5)])[0]
            key = (d.month, d.year == 2023 and d.month in (8, 9, 10, 11))
            if key not in pweights_cache:
                pweights_cache[key] = [product_weight(p, d) for p in products]
            pw = pweights_cache[key]
            chosen = []
            guard = 0
            while len(chosen) < n_lines and guard < 20:
                guard += 1
                p = rng.choices(products, weights=pw, k=1)[0]
                if p not in chosen:
                    chosen.append(p)
            order_id += 1
            order_promo = None
            lines = []
            subtotal = discount = cost_total = 0.0
            for p in chosen:
                step = PRICE_STEP if d >= PRICE_STEP_DATE else 1.0
                unit = round(p["price"] * step, 2)
                qty = wpick(rng, [(1, 80), (2, 15), (3, 5)])[0]
                pr = promo_for(d, p["cat"])
                disc_amt = 0.0
                line_promo = None
                if pr and rng.random() < 0.8:
                    line_promo = pr["id"]
                    disc_amt = round(unit * qty * pr["disc"], 2)
                    if order_promo is None or pr["disc"] > order_promo["disc"]:
                        order_promo = pr
                gross = round(unit * qty, 2)
                total = round(gross - disc_amt, 2)
                cost = round(p["cost"] * (PRICE_STEP if d >= PRICE_STEP_DATE else 1.0) * qty, 2)
                line_id += 1
                lines.append((line_id, order_id, date_key(d), p["id"], qty, unit, disc_amt, total, cost, p, line_promo))
                subtotal += gross
                discount += disc_amt
                cost_total += cost
                k = (p["id"], month_key(d))
                stock_sold[k] = stock_sold.get(k, 0) + qty
            net = round(subtotal - discount, 2)
            if channel == "Web":
                method = wpick(rng, [("Standard", 62), ("Express", 24), ("Two-Day", 14)])[0]
                shipping = 0.0 if net >= 75 and method == "Standard" else {"Standard": 7.95, "Express": 14.95, "Two-Day": 11.95}[method]
                days_to = {"Standard": rng.randint(4, 7), "Express": rng.randint(1, 3), "Two-Day": 2}[method]
                if d.month == 12 or (d.month == 11 and d.day >= 20):
                    days_to += rng.randint(1, 3)            # the holiday rush slows deliveries
                ship_date = d + datetime.timedelta(days=rng.choice([0, 1, 1, 2]))
                delivered = ship_date + datetime.timedelta(days=days_to)
                total_days = (delivered - d).days
            else:
                method, shipping = "In-store pickup", 0.0
                ship_date = delivered = d
                total_days = None                   # collected in the store: no delivery time
            tax = round(net * rng.choice([0.0, 0.0425, 0.0625, 0.07, 0.0825]), 2)
            t_ord.add(order_id, "%s-%06d" % (SKU_PREFIX, 100000 + order_id), cu["id"], date_key(d), channel, store_id,
                      order_promo["id"] if order_promo else NO_PROMO_ID, method, wpick(rng, PAYMENT)[0],
                      ship_date, delivered, total_days, sum(l[4] for l in lines), round(subtotal, 2), round(discount, 2),
                      shipping, tax, round(net + shipping + tax, 2))
            # returns, decided before the lines are written so each line can say whether it came back
            returned = []
            for l in lines:
                c = l[9]["cat"]
                rate = c["ret"] * (1.45 if channel == "Web" else 1.0) * (1.3 if l[6] > 0 and order_promo and order_promo["disc"] >= 0.25 else 1.0)
                if rng.random() < rate:
                    when = d + datetime.timedelta(days=rng.randint(6, 40))
                    if when > END:
                        continue
                    reason = wpick(rng, RETURN_REASONS)
                    refund = l[7] if rng.random() < 0.82 else round(l[7] * 0.8, 2)
                    returned.append((l[0], date_key(when), reason[0], refund, "Y" if reason[2] else "N", l[3], cu["id"],
                                     channel, l[4]))
            back = {r[0] for r in returned}
            for l in lines:
                t_line.add(*l[:9], cu["id"], channel, store_id, NO_PROMO_ID if l[10] is None else l[10], 1 if l[0] in back else 0)
            for r in returned:
                t_ret.add(*r)

    # ---- stock: month-end on hand by product and warehouse
    t_stock = s.table("STOCK_MONTH", [
        ("PRODUCT_ID", "INTEGER"), ("WAREHOUSE_ID", "INTEGER"), ("MONTH_KEY", "INTEGER"), ("RECEIVED", "INTEGER"),
        ("SOLD", "INTEGER"), ("ON_HAND_END", "INTEGER"), ("STOCKOUT_DAYS", "INTEGER")], ["PRODUCT_ID", "WAREHOUSE_ID", "MONTH_KEY"])
    for p in products:
        avg = [stock_sold.get((p["id"], month_key(mo)), 0) for mo in months]
        mean = max(1.0, sum(avg) / len(avg))
        on_hand = [int(mean * 1.6 * w[3]) for w in WAREHOUSES]
        for mo in months:
            sold_total = stock_sold.get((p["id"], month_key(mo)), 0)
            for wi, w in enumerate(WAREHOUSES):
                sold = int(round(sold_total * w[3]))
                gap = p["cat"]["name"] == "Patio Heaters" and HEATER_GAP[0] <= mo <= HEATER_GAP[1]
                target = int(mean * 1.6 * w[3] * (HEATER_WINTER.get(mo.month, 0.5) if p["cat"]["name"] == "Patio Heaters" else 1.0) + 1)
                received = 0 if gap else max(0, target - max(0, on_hand[wi] - sold) + rng.randint(0, 2))
                end = max(0, on_hand[wi] + received - sold)
                out_days = 0
                if end == 0 and (gap or sold > on_hand[wi] + received):
                    out_days = rng.randint(14, 30) if gap else rng.randint(2, 12)
                elif end <= max(1, int(mean * w[3] * 0.2)) and rng.random() < 0.3:
                    out_days = rng.randint(1, 5)
                t_stock.add(p["id"], wi + 1, month_key(mo), received, sold, end, out_days)
                on_hand[wi] = end

    for tbl, col, ref, rcol in [
        ("PRODUCT", "CATEGORY_ID", "CATEGORY", "CATEGORY_ID"), ("PROMOTION", "CATEGORY_ID", "CATEGORY", "CATEGORY_ID"),
        ("SALES_ORDER", "CUSTOMER_ID", "CUSTOMER", "CUSTOMER_ID"), ("SALES_ORDER", "ORDER_DATE_KEY", "DIM_DATE", "DATE_KEY"),
        ("SALES_ORDER", "STORE_ID", "STORE", "STORE_ID"), ("SALES_ORDER", "PROMO_ID", "PROMOTION", "PROMO_ID"),
        ("ORDER_LINE", "ORDER_ID", "SALES_ORDER", "ORDER_ID"), ("ORDER_LINE", "ORDER_DATE_KEY", "DIM_DATE", "DATE_KEY"),
        ("ORDER_LINE", "PRODUCT_ID", "PRODUCT", "PRODUCT_ID"), ("ORDER_LINE", "CUSTOMER_ID", "CUSTOMER", "CUSTOMER_ID"),
        ("ORDER_LINE", "STORE_ID", "STORE", "STORE_ID"), ("ORDER_LINE", "PROMO_ID", "PROMOTION", "PROMO_ID"),
        ("RETURN_LINE", "LINE_ID", "ORDER_LINE", "LINE_ID"), ("RETURN_LINE", "PRODUCT_ID", "PRODUCT", "PRODUCT_ID"),
        ("RETURN_LINE", "CUSTOMER_ID", "CUSTOMER", "CUSTOMER_ID"),
        ("RETURN_LINE", "RETURN_DATE_KEY", "DIM_DATE", "DATE_KEY"), ("STOCK_MONTH", "PRODUCT_ID", "PRODUCT", "PRODUCT_ID"),
        ("STOCK_MONTH", "WAREHOUSE_ID", "WAREHOUSE", "WAREHOUSE_ID"), ("STOCK_MONTH", "MONTH_KEY", "DIM_MONTH", "MONTH_KEY"),
    ]:
        s.fk(tbl, col, ref, rcol)
    return s
