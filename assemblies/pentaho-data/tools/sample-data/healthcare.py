# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Meridian Health: a synthetic multi-state health system, 2022-01-01 to 2026-11-30.

Patients, encounters (outpatient, telehealth, emergency, observation, inpatient), diagnoses (ICD-10-CM), procedures,
lab results, medication orders and claims. The data carries real-world shapes for analysis: winter respiratory peaks,
COVID waves fading after 2022, telehealth settling after the pandemic, GLP-1 adoption, readmissions concentrated in
heart failure / COPD / sepsis and improving over time, payer mix by age, denials by payer, cost inflation.

No real patients or providers. Names are drawn from common-name lists; IDs, MRNs and NPIs are fake. ICD-10-CM codes are
public; procedure and lab codes are this dataset's own.
"""

import datetime
import math
import random

from sqlscript import Script, add_date_dimension, date_key

START = datetime.date(2022, 1, 1)
END = datetime.date(2026, 11, 30)

FIRST_F = ["Olivia", "Emma", "Ava", "Sophia", "Isabella", "Mia", "Amelia", "Harper", "Evelyn", "Abigail", "Emily",
           "Elizabeth", "Sofia", "Madison", "Avery", "Ella", "Scarlett", "Grace", "Chloe", "Victoria", "Riley", "Aria",
           "Lily", "Aubrey", "Zoey", "Penelope", "Layla", "Nora", "Camila", "Hannah", "Maria", "Linda", "Barbara",
           "Patricia", "Susan", "Margaret", "Dorothy", "Karen", "Nancy", "Betty", "Helen", "Sandra", "Donna", "Carol",
           "Ruth", "Sharon", "Michelle", "Laura", "Sarah", "Kimberly", "Deborah", "Jessica", "Shirley", "Cynthia",
           "Angela", "Melissa", "Brenda", "Amy", "Anna", "Rebecca", "Virginia", "Kathleen", "Pamela", "Martha",
           "Debra", "Amanda", "Stephanie", "Carolyn", "Christine", "Marie", "Janet", "Catherine", "Frances", "Ann",
           "Joyce", "Diane", "Alice", "Julie", "Heather", "Teresa", "Doris", "Gloria", "Evelyn", "Jean", "Cheryl",
           "Mildred", "Katherine", "Joan", "Ashley", "Judith", "Rose", "Janice", "Kelly", "Nicole", "Judy", "Christina",
           "Kathy", "Theresa", "Beverly", "Denise", "Tammy", "Irene", "Jane", "Lori", "Rachel", "Marilyn", "Andrea",
           "Kathryn", "Louise", "Sara", "Anne", "Jacqueline", "Wanda", "Bonnie", "Julia", "Ruby", "Lois", "Tina",
           "Phyllis", "Norma", "Paula", "Diana", "Annie", "Lillian", "Emily", "Robin", "Peggy", "Crystal", "Gladys",
           "Rita", "Dawn", "Connie", "Florence", "Tracy", "Edna", "Tiffany", "Carmen", "Rosa", "Cindy", "Grace",
           "Wendy", "Victoria", "Edith", "Kim", "Sherry", "Sylvia", "Josephine", "Thelma", "Shannon", "Sheila",
           "Ethel", "Ellen", "Elaine", "Marjorie", "Carrie", "Charlotte", "Monica", "Esther", "Pauline", "Emma",
           "Juanita", "Anita", "Rhonda", "Hazel", "Amber", "Eva", "Debbie", "April", "Leslie", "Clara", "Lucille",
           "Jamie", "Joanne", "Eleanor", "Valerie", "Danielle", "Megan", "Alicia", "Suzanne", "Michele", "Gail",
           "Bertha", "Darlene", "Veronica", "Jill", "Erin", "Geraldine", "Lauren", "Cathy", "Joann", "Lorraine",
           "Lynn", "Sally", "Regina", "Erica", "Beatrice", "Dolores", "Bernice", "Audrey", "Yvonne", "Annette", "June",
           "Priya", "Aisha", "Mei", "Yuki", "Fatima", "Ximena", "Guadalupe", "Lucia", "Valentina", "Camila", "Ana",
           "Ngozi", "Amara", "Leilani", "Sakura", "Hana", "Ji-woo", "Minh", "Linh", "Anjali", "Deepa", "Noor"]
FIRST_M = ["Liam", "Noah", "William", "James", "Oliver", "Benjamin", "Elijah", "Lucas", "Mason", "Logan",
           "Alexander", "Ethan", "Jacob", "Michael", "Daniel", "Henry", "Jackson", "Sebastian", "Aiden", "Matthew",
           "Samuel", "David", "Joseph", "Carter", "Owen", "Wyatt", "John", "Jack", "Luke", "Jayden", "Robert",
           "Richard", "Thomas", "Charles", "Christopher", "Anthony", "Mark", "Donald", "Steven", "Paul", "Andrew",
           "Joshua", "Kenneth", "Kevin", "Brian", "George", "Timothy", "Ronald", "Edward", "Jason", "Jeffrey", "Ryan",
           "Gary", "Nicholas", "Eric", "Stephen", "Jonathan", "Larry", "Justin", "Scott", "Brandon", "Frank",
           "Gregory", "Raymond", "Patrick", "Jack", "Dennis", "Jerry", "Tyler", "Aaron", "Jose", "Adam", "Nathan",
           "Henry", "Douglas", "Zachary", "Peter", "Kyle", "Walter", "Harold", "Jeremy", "Ethan", "Carl", "Keith",
           "Roger", "Gerald", "Christian", "Terry", "Sean", "Arthur", "Austin", "Noah", "Lawrence", "Jesse", "Joe",
           "Bryan", "Billy", "Jordan", "Albert", "Dylan", "Bruce", "Willie", "Gabriel", "Alan", "Juan", "Logan",
           "Wayne", "Ralph", "Roy", "Eugene", "Randy", "Vincent", "Russell", "Louis", "Philip", "Bobby", "Johnny",
           "Bradley", "Carlos", "Luis", "Miguel", "Diego", "Javier", "Mateo", "Santiago", "Alejandro", "Rafael",
           "Wei", "Hiroshi", "Kenji", "Raj", "Arjun", "Vikram", "Omar", "Ahmed", "Hassan", "Kwame", "Chidi", "Tuan",
           "Duc", "Min-jun", "Seo-jun", "Ivan", "Dmitri", "Mikhail", "Mohammed", "Ali", "Yusuf", "Kofi", "Thabo"]
LAST = ["Smith", "Johnson", "Williams", "Brown", "Jones", "Garcia", "Miller", "Davis", "Rodriguez", "Martinez",
        "Hernandez", "Lopez", "Gonzalez", "Wilson", "Anderson", "Thomas", "Taylor", "Moore", "Jackson", "Martin",
        "Lee", "Perez", "Thompson", "White", "Harris", "Sanchez", "Clark", "Ramirez", "Lewis", "Robinson", "Walker",
        "Young", "Allen", "King", "Wright", "Scott", "Torres", "Nguyen", "Hill", "Flores", "Green", "Adams", "Nelson",
        "Baker", "Hall", "Rivera", "Campbell", "Mitchell", "Carter", "Roberts", "Gomez", "Phillips", "Evans",
        "Turner", "Diaz", "Parker", "Cruz", "Edwards", "Collins", "Reyes", "Stewart", "Morris", "Morales", "Murphy",
        "Cook", "Rogers", "Gutierrez", "Ortiz", "Morgan", "Cooper", "Peterson", "Bailey", "Reed", "Kelly", "Howard",
        "Ramos", "Kim", "Cox", "Ward", "Richardson", "Watson", "Brooks", "Chavez", "Wood", "James", "Bennett", "Gray",
        "Mendoza", "Ruiz", "Hughes", "Price", "Alvarez", "Castillo", "Sanders", "Patel", "Myers", "Long", "Ross",
        "Foster", "Jimenez", "Powell", "Jenkins", "Perry", "Russell", "Sullivan", "Bell", "Coleman", "Butler",
        "Henderson", "Barnes", "Gonzales", "Fisher", "Vasquez", "Simmons", "Romero", "Jordan", "Patterson",
        "Alexander", "Hamilton", "Graham", "Reynolds", "Griffin", "Wallace", "Moreno", "West", "Cole", "Hayes",
        "Bryant", "Herrera", "Gibson", "Ellis", "Tran", "Medina", "Aguilar", "Stevens", "Murray", "Ford", "Castro",
        "Marshall", "Owens", "Harrison", "Fernandez", "McDonald", "Woods", "Washington", "Kennedy", "Wells",
        "Vargas", "Henry", "Chen", "Freeman", "Webb", "Tucker", "Guzman", "Burns", "Crawford", "Olson", "Simpson",
        "Porter", "Hunter", "Gordon", "Mendez", "Silva", "Shaw", "Snyder", "Mason", "Dixon", "Munoz", "Hunt",
        "Hicks", "Holmes", "Palmer", "Wagner", "Black", "Robertson", "Boyd", "Rose", "Stone", "Salazar", "Fox",
        "Warren", "Mills", "Meyer", "Rice", "Schmidt", "Garza", "Daniels", "Ferguson", "Nichols", "Stephens", "Soto",
        "Weaver", "Ryan", "Gardner", "Payne", "Grant", "Dunn", "Kelley", "Spencer", "Hawkins", "Arnold", "Pierce",
        "Vazquez", "Hansen", "Peters", "Santos", "Hart", "Bradley", "Knight", "Elliott", "Cunningham", "Duncan",
        "Armstrong", "Hudson", "Carroll", "Lane", "Riley", "Andrews", "Alvarado", "Ray", "Delgado", "Berry",
        "Perkins", "Hoffman", "Johnston", "Matthews", "Pena", "Richards", "Contreras", "Willis", "Carpenter",
        "Lawrence", "Sandoval", "Wang", "Li", "Zhang", "Liu", "Singh", "Shah", "Khan", "Ali", "Okafor", "Mensah",
        "Yamamoto", "Tanaka", "Park", "Choi", "Pham", "Le", "Huang", "Wu", "Ivanov", "Kowalski", "Novak", "Rossi",
        "Murphy", "O'Brien", "Kaur", "Gupta", "Haddad", "Nasser", "Abebe", "Kariuki"]

# (id, name, type, beds, city, state, state name, region, lat, lon)
FACILITIES = [
    (1, "Meridian Harbor Medical Center", "Hospital", 612, "Boston", "MA", "Massachusetts", "Northeast", 42.3601, -71.0589),
    (2, "Meridian Back Bay Clinic", "Ambulatory Clinic", 0, "Boston", "MA", "Massachusetts", "Northeast", 42.3503, -71.0810),
    (3, "Meridian Hudson Valley Hospital", "Hospital", 388, "New York", "NY", "New York", "Northeast", 40.7128, -74.0060),
    (4, "Meridian Genesee Clinic", "Ambulatory Clinic", 0, "Rochester", "NY", "New York", "Northeast", 43.1566, -77.6088),
    (5, "Meridian Schuylkill Hospital", "Hospital", 455, "Philadelphia", "PA", "Pennsylvania", "Northeast", 39.9526, -75.1652),
    (6, "Meridian Three Rivers Urgent Care", "Urgent Care", 0, "Pittsburgh", "PA", "Pennsylvania", "Northeast", 40.4406, -79.9959),
    (7, "Meridian Lakeshore Hospital", "Hospital", 520, "Chicago", "IL", "Illinois", "Midwest", 41.8781, -87.6298),
    (8, "Meridian Lakeshore Surgery Center", "Ambulatory Surgery Center", 0, "Chicago", "IL", "Illinois", "Midwest", 41.8902, -87.6340),
    (9, "Meridian Cuyahoga Hospital", "Hospital", 298, "Cleveland", "OH", "Ohio", "Midwest", 41.4993, -81.6944),
    (10, "Meridian Scioto Clinic", "Ambulatory Clinic", 0, "Columbus", "OH", "Ohio", "Midwest", 39.9612, -82.9988),
    (11, "Meridian North Star Hospital", "Hospital", 341, "Minneapolis", "MN", "Minnesota", "Midwest", 44.9778, -93.2650),
    (12, "Meridian Gateway Urgent Care", "Urgent Care", 0, "St. Louis", "MO", "Missouri", "Midwest", 38.6270, -90.1994),
    (13, "Meridian Bayou Medical Center", "Hospital", 575, "Houston", "TX", "Texas", "South", 29.7604, -95.3698),
    (14, "Meridian Trinity Clinic", "Ambulatory Clinic", 0, "Dallas", "TX", "Texas", "South", 32.7767, -96.7970),
    (15, "Meridian Hill Country Hospital", "Hospital", 236, "Austin", "TX", "Texas", "South", 30.2672, -97.7431),
    (16, "Meridian Peachtree Hospital", "Hospital", 410, "Atlanta", "GA", "Georgia", "South", 33.7490, -84.3880),
    (17, "Meridian Biscayne Hospital", "Hospital", 366, "Miami", "FL", "Florida", "South", 25.7617, -80.1918),
    (18, "Meridian Gulf Coast Clinic", "Ambulatory Clinic", 0, "Tampa", "FL", "Florida", "South", 27.9506, -82.4572),
    (19, "Meridian Piedmont Urgent Care", "Urgent Care", 0, "Charlotte", "NC", "North Carolina", "South", 35.2271, -80.8431),
    (20, "Meridian Cumberland Hospital", "Hospital", 312, "Nashville", "TN", "Tennessee", "South", 36.1627, -86.7816),
    (21, "Meridian Front Range Hospital", "Hospital", 287, "Denver", "CO", "Colorado", "West", 39.7392, -104.9903),
    (22, "Meridian Sonoran Clinic", "Ambulatory Clinic", 0, "Phoenix", "AZ", "Arizona", "West", 33.4484, -112.0740),
    (23, "Meridian Puget Sound Hospital", "Hospital", 402, "Seattle", "WA", "Washington", "West", 47.6062, -122.3321),
    (24, "Meridian Pacific Medical Center", "Hospital", 498, "Los Angeles", "CA", "California", "West", 34.0522, -118.2437),
    (25, "Meridian Mission Bay Surgery Center", "Ambulatory Surgery Center", 0, "San Francisco", "CA", "California", "West", 37.7749, -122.4194),
    (26, "Meridian Willamette Clinic", "Ambulatory Clinic", 0, "Portland", "OR", "Oregon", "West", 45.5152, -122.6784),
]
ZIP3 = {"MA": "021", "NY": "100", "PA": "191", "IL": "606", "OH": "441", "MN": "554", "MO": "631", "TX": "770",
        "GA": "303", "FL": "331", "NC": "282", "TN": "372", "CO": "802", "AZ": "850", "WA": "981", "CA": "900",
        "OR": "972"}

# (id, name, service line)
DEPARTMENTS = [
    (1, "Primary Care", "Primary Care"), (2, "Internal Medicine", "Medicine"), (3, "Emergency Medicine", "Emergency"),
    (4, "Cardiology", "Cardiovascular"), (5, "Pulmonology", "Medicine"), (6, "Endocrinology", "Medicine"),
    (7, "Nephrology", "Medicine"), (8, "Oncology", "Oncology"), (9, "Orthopedics", "Surgical"),
    (10, "General Surgery", "Surgical"), (11, "Obstetrics & Gynecology", "Women & Children"),
    (12, "Pediatrics", "Women & Children"), (13, "Neurology", "Neurosciences"),
    (14, "Behavioral Health", "Behavioral Health"), (15, "Gastroenterology", "Medicine"),
    (16, "Infectious Disease", "Medicine"),
]
DEPT = {d[0]: d for d in DEPARTMENTS}
SPECIALTY = {1: "Family Medicine", 2: "Hospital Medicine", 3: "Emergency Medicine", 4: "Cardiology",
             5: "Pulmonary & Critical Care", 6: "Endocrinology", 7: "Nephrology", 8: "Hematology & Oncology",
             9: "Orthopedic Surgery", 10: "General Surgery", 11: "Obstetrics & Gynecology", 12: "Pediatrics",
             13: "Neurology", 14: "Psychiatry", 15: "Gastroenterology", 16: "Infectious Disease"}

# (id, name, payer type, allowed-to-charge ratio, denial rate, patient share)
PAYERS = [
    (1, "Medicare Fee-for-Service", "Medicare", 0.31, 0.055, 0.12),
    (2, "Silverline Medicare Advantage", "Medicare Advantage", 0.34, 0.115, 0.09),
    (3, "Harbor Senior Choice", "Medicare Advantage", 0.33, 0.125, 0.08),
    (4, "State Medicaid", "Medicaid", 0.24, 0.085, 0.01),
    (5, "Medicaid Managed Care - CareBridge", "Medicaid", 0.26, 0.135, 0.01),
    (6, "BluePeak Health", "Commercial", 0.56, 0.075, 0.18),
    (7, "Unity Health Plans", "Commercial", 0.52, 0.095, 0.20),
    (8, "Cascade Insurance", "Commercial", 0.58, 0.07, 0.16),
    (9, "Atlas Employer PPO", "Commercial", 0.61, 0.06, 0.14),
    (10, "Liberty Exchange Plan", "Marketplace", 0.45, 0.11, 0.26),
    (11, "TRICARE", "Military", 0.36, 0.05, 0.05),
    (12, "Self-Pay", "Self-Pay", 0.18, 0.0, 1.0),
]
PAYER = {p[0]: p for p in PAYERS}

# ICD-10-CM: code, description, chapter, category, chronic, dept, settings weight dict, seasonal (winter boost)
DX = [
    ("I10", "Essential (primary) hypertension", "Circulatory system", "Hypertensive diseases", True, 1, {"O": 10}, 0),
    ("E11.9", "Type 2 diabetes mellitus without complications", "Endocrine, nutritional and metabolic", "Diabetes mellitus", True, 6, {"O": 6}, 0),
    ("E11.65", "Type 2 diabetes mellitus with hyperglycemia", "Endocrine, nutritional and metabolic", "Diabetes mellitus", True, 6, {"O": 3, "E": 1}, 0),
    ("E11.22", "Type 2 diabetes mellitus with diabetic chronic kidney disease", "Endocrine, nutritional and metabolic", "Diabetes mellitus", True, 7, {"O": 2}, 0),
    ("E78.5", "Hyperlipidemia, unspecified", "Endocrine, nutritional and metabolic", "Metabolic disorders", True, 1, {"O": 6}, 0),
    ("E66.9", "Obesity, unspecified", "Endocrine, nutritional and metabolic", "Obesity", True, 6, {"O": 3}, 0),
    ("E03.9", "Hypothyroidism, unspecified", "Endocrine, nutritional and metabolic", "Thyroid disorders", True, 6, {"O": 2}, 0),
    ("I50.9", "Heart failure, unspecified", "Circulatory system", "Heart failure", True, 4, {"O": 3, "E": 3, "I": 10}, 0.15),
    ("I25.10", "Atherosclerotic heart disease of native coronary artery", "Circulatory system", "Ischemic heart diseases", True, 4, {"O": 3, "I": 1}, 0),
    ("I21.4", "Non-ST elevation myocardial infarction", "Circulatory system", "Ischemic heart diseases", False, 4, {"E": 1, "I": 3}, 0.1),
    ("I48.91", "Unspecified atrial fibrillation", "Circulatory system", "Other heart disease", True, 4, {"O": 2, "E": 1, "I": 2}, 0),
    ("I63.9", "Cerebral infarction, unspecified", "Circulatory system", "Cerebrovascular diseases", False, 13, {"E": 1, "I": 3}, 0.05),
    ("J44.1", "Chronic obstructive pulmonary disease with acute exacerbation", "Respiratory system", "Chronic lower respiratory diseases", True, 5, {"O": 1, "E": 3, "I": 7}, 0.6),
    ("J45.909", "Unspecified asthma, uncomplicated", "Respiratory system", "Chronic lower respiratory diseases", True, 5, {"O": 3, "E": 1}, 0.2),
    ("J18.9", "Pneumonia, unspecified organism", "Respiratory system", "Influenza and pneumonia", False, 2, {"O": 1, "E": 2, "I": 5}, 1.4),
    ("J06.9", "Acute upper respiratory infection, unspecified", "Respiratory system", "Acute upper respiratory infections", False, 1, {"O": 9, "E": 3, "T": 6}, 1.8),
    ("J11.1", "Influenza with other respiratory manifestations", "Respiratory system", "Influenza and pneumonia", False, 1, {"O": 2, "E": 2, "T": 2, "I": 1}, 6.0),
    ("U07.1", "COVID-19", "Codes for special purposes", "COVID-19", False, 16, {"O": 2, "E": 2, "T": 3, "I": 3}, 0.8),
    ("A41.9", "Sepsis, unspecified organism", "Infectious and parasitic diseases", "Sepsis", False, 16, {"E": 1, "I": 4}, 0.2),
    ("N39.0", "Urinary tract infection, site not specified", "Genitourinary system", "Urinary system disorders", False, 1, {"O": 4, "E": 2, "T": 2, "I": 1}, 0),
    ("N18.3", "Chronic kidney disease, stage 3", "Genitourinary system", "Chronic kidney disease", True, 7, {"O": 3}, 0),
    ("N18.6", "End stage renal disease", "Genitourinary system", "Chronic kidney disease", True, 7, {"O": 2, "I": 1}, 0),
    ("F32.9", "Major depressive disorder, single episode, unspecified", "Mental and behavioral", "Mood disorders", True, 14, {"O": 4, "T": 6}, 0.1),
    ("F41.1", "Generalized anxiety disorder", "Mental and behavioral", "Anxiety disorders", True, 14, {"O": 3, "T": 6}, 0),
    ("F10.20", "Alcohol dependence, uncomplicated", "Mental and behavioral", "Substance use disorders", True, 14, {"O": 1, "E": 1, "T": 1, "I": 1}, 0),
    ("M54.50", "Low back pain, unspecified", "Musculoskeletal system", "Dorsopathies", False, 1, {"O": 6, "E": 1, "T": 1}, 0),
    ("M17.11", "Unilateral primary osteoarthritis, right knee", "Musculoskeletal system", "Arthropathies", True, 9, {"O": 3, "I": 2, "S": 3}, 0),
    ("M16.11", "Unilateral primary osteoarthritis, right hip", "Musculoskeletal system", "Arthropathies", True, 9, {"O": 2, "I": 2, "S": 2}, 0),
    ("S72.001A", "Fracture of unspecified part of neck of right femur, initial encounter", "Injury and poisoning", "Injuries to the hip and thigh", False, 9, {"E": 1, "I": 2}, 0.2),
    ("S93.401A", "Sprain of unspecified ligament of right ankle, initial encounter", "Injury and poisoning", "Injuries to the ankle and foot", False, 9, {"O": 1, "E": 3}, 0),
    ("S06.0X0A", "Concussion without loss of consciousness, initial encounter", "Injury and poisoning", "Intracranial injury", False, 3, {"E": 2}, 0.1),
    ("R07.9", "Chest pain, unspecified", "Symptoms and signs", "Symptoms involving circulatory and respiratory systems", False, 3, {"O": 1, "E": 6, "B": 3}, 0),
    ("R10.9", "Unspecified abdominal pain", "Symptoms and signs", "Symptoms involving digestive system", False, 3, {"O": 2, "E": 5, "B": 2}, 0),
    ("R55", "Syncope and collapse", "Symptoms and signs", "General symptoms", False, 3, {"E": 2, "B": 2}, 0),
    ("K35.80", "Unspecified acute appendicitis", "Digestive system", "Diseases of appendix", False, 10, {"E": 1, "I": 2}, 0),
    ("K80.20", "Calculus of gallbladder without cholecystitis", "Digestive system", "Disorders of gallbladder", False, 10, {"O": 1, "E": 1, "S": 2, "I": 1}, 0),
    ("K21.9", "Gastro-esophageal reflux disease without esophagitis", "Digestive system", "Diseases of esophagus", True, 15, {"O": 3, "T": 1}, 0),
    ("K57.30", "Diverticulosis of large intestine", "Digestive system", "Diseases of intestines", True, 15, {"O": 1, "S": 2}, 0),
    ("C50.911", "Malignant neoplasm of unspecified site of right female breast", "Neoplasms", "Malignant neoplasms", True, 8, {"O": 3, "I": 1}, 0),
    ("C34.90", "Malignant neoplasm of unspecified part of bronchus or lung", "Neoplasms", "Malignant neoplasms", True, 8, {"O": 2, "I": 1}, 0),
    ("C61", "Malignant neoplasm of prostate", "Neoplasms", "Malignant neoplasms", True, 8, {"O": 2}, 0),
    ("C18.9", "Malignant neoplasm of colon, unspecified", "Neoplasms", "Malignant neoplasms", True, 8, {"O": 1, "I": 1}, 0),
    ("G43.909", "Migraine, unspecified, not intractable", "Nervous system", "Episodic disorders", True, 13, {"O": 2, "E": 1, "T": 1}, 0),
    ("G47.33", "Obstructive sleep apnea", "Nervous system", "Sleep disorders", True, 5, {"O": 2}, 0),
    ("O80", "Encounter for full-term uncomplicated delivery", "Pregnancy and childbirth", "Delivery", False, 11, {"I": 4}, 0),
    ("O82", "Encounter for cesarean delivery without indication", "Pregnancy and childbirth", "Delivery", False, 11, {"I": 2}, 0),
    ("Z34.90", "Encounter for supervision of normal pregnancy", "Factors influencing health status", "Pregnancy supervision", False, 11, {"O": 5, "T": 1}, 0),
    ("Z00.00", "Encounter for general adult medical examination without abnormal findings", "Factors influencing health status", "Health examinations", False, 1, {"O": 12}, -0.2),
    ("Z00.129", "Encounter for routine child health examination without abnormal findings", "Factors influencing health status", "Health examinations", False, 12, {"O": 10}, 0),
    ("Z12.31", "Encounter for screening mammogram for malignant neoplasm of breast", "Factors influencing health status", "Screening", False, 1, {"O": 3}, 0),
    ("Z12.11", "Encounter for screening for malignant neoplasm of colon", "Factors influencing health status", "Screening", False, 15, {"S": 3, "O": 1}, 0),
    ("Z23", "Encounter for immunization", "Factors influencing health status", "Immunization", False, 1, {"O": 5}, 1.2),
    ("H66.90", "Otitis media, unspecified", "Ear and mastoid process", "Diseases of middle ear", False, 12, {"O": 3, "E": 1, "T": 1}, 0.8),
    ("L03.115", "Cellulitis of right lower limb", "Skin and subcutaneous tissue", "Infections of skin", False, 1, {"O": 1, "E": 2, "I": 1}, -0.3),
]
DXI = {d[0]: d for d in DX}

# chronic conditions assigned to patients: key, dx code, prevalence function of (age, sex)
CONDITIONS = [
    ("HTN", "I10", lambda a, s: 0.05 + 0.7 * max(0, a - 25) / 60),
    ("DM2", "E11.9", lambda a, s: 0.01 + 0.30 * max(0, a - 25) / 55),
    ("HLD", "E78.5", lambda a, s: 0.03 + 0.5 * max(0, a - 30) / 50),
    ("OBES", "E66.9", lambda a, s: 0.12 + 0.25 * (1 if 25 < a < 70 else 0.3)),
    ("HYPO", "E03.9", lambda a, s: (0.08 if s == "F" else 0.02) * min(1, a / 50)),
    ("CHF", "I50.9", lambda a, s: 0.002 + 0.14 * max(0, a - 50) / 40),
    ("CAD", "I25.10", lambda a, s: 0.003 + (0.22 if s == "M" else 0.13) * max(0, a - 45) / 45),
    ("AFIB", "I48.91", lambda a, s: 0.001 + 0.14 * max(0, a - 55) / 35),
    ("COPD", "J44.1", lambda a, s: 0.002 + 0.13 * max(0, a - 45) / 45),
    ("ASTH", "J45.909", lambda a, s: 0.08),
    ("CKD", "N18.3", lambda a, s: 0.005 + 0.22 * max(0, a - 50) / 40),
    ("DEP", "F32.9", lambda a, s: (0.11 if s == "F" else 0.06) * (1 if a >= 14 else 0.1)),
    ("ANX", "F41.1", lambda a, s: (0.13 if s == "F" else 0.07) * (1 if a >= 12 else 0.2)),
    ("OA", "M17.11", lambda a, s: 0.25 * max(0, a - 45) / 40),
    ("GERD", "K21.9", lambda a, s: 0.12 * min(1, a / 40)),
    ("OSA", "G47.33", lambda a, s: (0.09 if s == "M" else 0.04) * min(1, a / 45)),
    ("BRCA", "C50.911", lambda a, s: (0.025 * max(0, a - 35) / 45) if s == "F" else 0),
    ("PRCA", "C61", lambda a, s: (0.06 * max(0, a - 50) / 35) if s == "M" else 0),
    ("LUCA", "C34.90", lambda a, s: 0.012 * max(0, a - 50) / 35),
    ("MIGR", "G43.909", lambda a, s: (0.12 if s == "F" else 0.04) * (1 if 15 < a < 60 else 0.3)),
]
COND_DX = {c[0]: c[1] for c in CONDITIONS}

# procedures: code, name, category, dept, base charge
PROCS = [
    ("PR1001", "Office visit, established patient", "Evaluation & Management", 1, 210),
    ("PR1002", "Office visit, new patient", "Evaluation & Management", 1, 320),
    ("PR1003", "Telehealth video visit", "Evaluation & Management", 1, 165),
    ("PR1004", "Emergency department visit, moderate severity", "Evaluation & Management", 3, 1450),
    ("PR1005", "Emergency department visit, high severity", "Evaluation & Management", 3, 2850),
    ("PR1006", "Inpatient hospital care, initial", "Evaluation & Management", 2, 640),
    ("PR1007", "Annual wellness visit", "Preventive", 1, 260),
    ("PR2001", "Electrocardiogram, 12-lead", "Cardiology", 4, 180),
    ("PR2002", "Transthoracic echocardiogram", "Cardiology", 4, 1650),
    ("PR2003", "Cardiac stress test", "Cardiology", 4, 1200),
    ("PR2004", "Percutaneous coronary intervention with stent", "Cardiology", 4, 38500),
    ("PR2005", "Cardiac catheterization, diagnostic", "Cardiology", 4, 9800),
    ("PR3001", "Chest X-ray, two views", "Imaging", 3, 310),
    ("PR3002", "CT head without contrast", "Imaging", 3, 2100),
    ("PR3003", "CT abdomen and pelvis with contrast", "Imaging", 3, 3900),
    ("PR3004", "MRI knee without contrast", "Imaging", 9, 2700),
    ("PR3005", "Screening mammogram, bilateral", "Imaging", 1, 420),
    ("PR3006", "CT pulmonary angiography", "Imaging", 3, 3600),
    ("PR3007", "MRI brain with and without contrast", "Imaging", 13, 4200),
    ("PR4001", "Total knee arthroplasty", "Surgery", 9, 52000),
    ("PR4002", "Total hip arthroplasty", "Surgery", 9, 55000),
    ("PR4003", "Laparoscopic appendectomy", "Surgery", 10, 24500),
    ("PR4004", "Laparoscopic cholecystectomy", "Surgery", 10, 27800),
    ("PR4005", "Hip fracture repair, internal fixation", "Surgery", 9, 46000),
    ("PR5001", "Screening colonoscopy", "Endoscopy", 15, 3100),
    ("PR5002", "Upper GI endoscopy with biopsy", "Endoscopy", 15, 2600),
    ("PR6001", "Vaginal delivery", "Obstetrics", 11, 11800),
    ("PR6002", "Cesarean delivery", "Obstetrics", 11, 19500),
    ("PR6003", "Obstetric ultrasound", "Obstetrics", 11, 540),
    ("PR7001", "Influenza vaccine administration", "Preventive", 1, 45),
    ("PR7002", "COVID-19 vaccine administration", "Preventive", 1, 60),
    ("PR7003", "Physical therapy evaluation", "Therapy", 9, 280),
    ("PR7004", "Psychotherapy, 60 minutes", "Therapy", 14, 230),
    ("PR8001", "Hemodialysis session", "Nephrology", 7, 1150),
    ("PR8002", "Chemotherapy infusion, first hour", "Infusion", 8, 4800),
    ("PR8003", "IV hydration and antibiotics", "Infusion", 16, 680),
    ("PR8004", "Mechanical ventilation, first day", "Critical Care", 5, 7400),
    ("PR8005", "Polysomnography sleep study", "Diagnostics", 5, 2350),
    ("PR8006", "Pulmonary function test", "Diagnostics", 5, 390),
]
PRI = {p[0]: p for p in PROCS}

# lab tests: id, code, name, category, unit, low, high, critical low, critical high
LABS = [
    (1, "LB100", "Hemoglobin A1c", "Chemistry", "%", 4.0, 5.6, None, 14.0),
    (2, "LB101", "Glucose, fasting", "Chemistry", "mg/dL", 70, 99, 40, 400),
    (3, "LB102", "LDL cholesterol", "Lipids", "mg/dL", 0, 99, None, 300),
    (4, "LB103", "HDL cholesterol", "Lipids", "mg/dL", 40, 100, None, None),
    (5, "LB104", "Triglycerides", "Lipids", "mg/dL", 0, 149, None, 1000),
    (6, "LB105", "Creatinine", "Renal", "mg/dL", 0.6, 1.3, None, 8.0),
    (7, "LB106", "eGFR", "Renal", "mL/min/1.73m2", 60, 130, 15, None),
    (8, "LB107", "Potassium", "Electrolytes", "mmol/L", 3.5, 5.1, 2.8, 6.2),
    (9, "LB108", "Sodium", "Electrolytes", "mmol/L", 135, 145, 120, 160),
    (10, "LB109", "White blood cell count", "Hematology", "10^3/uL", 4.0, 11.0, 1.5, 30.0),
    (11, "LB110", "Hemoglobin", "Hematology", "g/dL", 12.0, 17.5, 7.0, 20.0),
    (12, "LB111", "Platelet count", "Hematology", "10^3/uL", 150, 400, 20, 1000),
    (13, "LB112", "Troponin I, high sensitivity", "Cardiac", "ng/L", 0, 34, None, 500),
    (14, "LB113", "NT-proBNP", "Cardiac", "pg/mL", 0, 300, None, 15000),
    (15, "LB114", "TSH", "Endocrine", "mIU/L", 0.4, 4.5, 0.01, 50),
    (16, "LB115", "C-reactive protein", "Inflammation", "mg/L", 0, 10, None, 300),
    (17, "LB116", "Lactate", "Chemistry", "mmol/L", 0.5, 2.0, None, 4.0),
    (18, "LB117", "PSA", "Oncology", "ng/mL", 0, 4.0, None, 100),
    (19, "LB118", "Vitamin D, 25-hydroxy", "Chemistry", "ng/mL", 30, 100, 10, None),
    (20, "LB119", "SARS-CoV-2 PCR (Ct value)", "Microbiology", "cycles", 35, 45, None, None),
]
LAB = {l[0]: l for l in LABS}

# drugs: id, generic name, class, route, generic?, unit cost (per day of supply), chronic?
DRUGS = [
    (1, "Metformin", "Biguanide", "Oral", "Y", 0.35, True),
    (2, "Insulin glargine", "Long-acting insulin", "Subcutaneous", "N", 9.80, True),
    (3, "Semaglutide", "GLP-1 receptor agonist", "Subcutaneous", "N", 32.50, True),
    (4, "Tirzepatide", "GIP/GLP-1 receptor agonist", "Subcutaneous", "N", 35.80, True),
    (5, "Empagliflozin", "SGLT2 inhibitor", "Oral", "N", 19.60, True),
    (6, "Lisinopril", "ACE inhibitor", "Oral", "Y", 0.20, True),
    (7, "Losartan", "Angiotensin II receptor blocker", "Oral", "Y", 0.30, True),
    (8, "Amlodipine", "Calcium channel blocker", "Oral", "Y", 0.25, True),
    (9, "Metoprolol succinate", "Beta blocker", "Oral", "Y", 0.45, True),
    (10, "Atorvastatin", "Statin", "Oral", "Y", 0.30, True),
    (11, "Rosuvastatin", "Statin", "Oral", "Y", 0.40, True),
    (12, "Apixaban", "Anticoagulant", "Oral", "N", 18.90, True),
    (13, "Furosemide", "Loop diuretic", "Oral", "Y", 0.20, True),
    (14, "Sacubitril/valsartan", "ARNI", "Oral", "N", 21.40, True),
    (15, "Levothyroxine", "Thyroid hormone", "Oral", "Y", 0.35, True),
    (16, "Albuterol inhaler", "Short-acting beta agonist", "Inhaled", "Y", 1.10, True),
    (17, "Fluticasone/salmeterol inhaler", "Inhaled corticosteroid/LABA", "Inhaled", "Y", 4.20, True),
    (18, "Tiotropium inhaler", "Long-acting anticholinergic", "Inhaled", "N", 15.30, True),
    (19, "Sertraline", "SSRI", "Oral", "Y", 0.30, True),
    (20, "Escitalopram", "SSRI", "Oral", "Y", 0.35, True),
    (21, "Bupropion", "NDRI", "Oral", "Y", 0.70, True),
    (22, "Omeprazole", "Proton pump inhibitor", "Oral", "Y", 0.30, True),
    (23, "Gabapentin", "Anticonvulsant", "Oral", "Y", 0.40, True),
    (24, "Sumatriptan", "Triptan", "Oral", "Y", 1.90, True),
    (25, "Amoxicillin", "Penicillin antibiotic", "Oral", "Y", 0.60, False),
    (26, "Azithromycin", "Macrolide antibiotic", "Oral", "Y", 1.40, False),
    (27, "Nitrofurantoin", "Urinary antibiotic", "Oral", "Y", 1.20, False),
    (28, "Cephalexin", "Cephalosporin antibiotic", "Oral", "Y", 0.80, False),
    (29, "Ceftriaxone", "Cephalosporin antibiotic", "Intravenous", "Y", 14.00, False),
    (30, "Piperacillin/tazobactam", "Penicillin antibiotic", "Intravenous", "Y", 38.00, False),
    (31, "Prednisone", "Corticosteroid", "Oral", "Y", 0.25, False),
    (32, "Ibuprofen", "NSAID", "Oral", "Y", 0.15, False),
    (33, "Ondansetron", "Antiemetic", "Oral", "Y", 0.60, False),
    (34, "Oxycodone", "Opioid analgesic", "Oral", "Y", 1.30, False),
    (35, "Enoxaparin", "Anticoagulant", "Subcutaneous", "Y", 9.50, False),
    (36, "Nirmatrelvir/ritonavir", "COVID-19 antiviral", "Oral", "N", 275.00, False),
    (37, "Oseltamivir", "Influenza antiviral", "Oral", "Y", 9.00, False),
    (38, "Ticagrelor", "Antiplatelet", "Oral", "N", 13.50, True),
    (39, "Pembrolizumab", "Immune checkpoint inhibitor", "Intravenous", "N", 520.00, False),
    (40, "Tamoxifen", "Selective estrogen receptor modulator", "Oral", "Y", 1.10, True),
    (41, "Naltrexone", "Opioid antagonist", "Oral", "Y", 2.40, True),
]
DRUG = {d[0]: d for d in DRUGS}

# chronic condition -> candidate maintenance drugs (with weights); GLP-1 handled by year
COND_DRUGS = {
    "HTN": [(6, 4), (7, 3), (8, 3), (9, 1)], "DM2": [(1, 6), (2, 1.2), (5, 1.5)], "HLD": [(10, 5), (11, 2)],
    "CHF": [(13, 3), (9, 2), (14, 1.5), (5, 1)], "AFIB": [(12, 4), (9, 2)], "CAD": [(10, 3), (38, 1), (9, 1)],
    "COPD": [(18, 3), (17, 2), (16, 2)], "ASTH": [(16, 3), (17, 2)], "HYPO": [(15, 1)],
    "DEP": [(19, 3), (20, 3), (21, 2)], "ANX": [(20, 3), (19, 2)], "GERD": [(22, 1)], "MIGR": [(24, 1)],
    "OA": [(32, 2), (23, 1)], "BRCA": [(40, 1)],
}
DX_ACUTE_DRUGS = {
    "J06.9": [(25, 1), (26, 1)], "J18.9": [(29, 3), (26, 2), (25, 1)], "J11.1": [(37, 1)],
    "U07.1": [(36, 3), (31, 1)], "A41.9": [(30, 3), (29, 2)], "N39.0": [(27, 2), (28, 1), (29, 1)],
    "M54.50": [(32, 3), (31, 1), (23, 1)], "S93.401A": [(32, 1)], "R10.9": [(33, 1)], "L03.115": [(28, 2), (29, 1)],
    "H66.90": [(25, 1)], "J44.1": [(31, 3), (26, 1)], "S72.001A": [(34, 2), (35, 2)], "M17.11": [(34, 1), (35, 2)],
    "M16.11": [(34, 1), (35, 2)], "K35.80": [(29, 1), (34, 1)], "K80.20": [(34, 1)], "C34.90": [(39, 1)],
    "I21.4": [(38, 2), (35, 1)], "I63.9": [(35, 1)], "O82": [(34, 1)], "F10.20": [(41, 1)],
}

RACES = [("White", 0.59), ("Black or African American", 0.13), ("Asian", 0.065), ("Other", 0.06),
         ("Two or more races", 0.04), ("American Indian or Alaska Native", 0.012),
         ("Native Hawaiian or Other Pacific Islander", 0.003), ("Unknown", 0.10)]
DISPOSITIONS_IP = [("Home", 62), ("Home health", 15), ("Skilled nursing facility", 12), ("Inpatient rehabilitation", 4),
                   ("Hospice", 2), ("Left against medical advice", 1.5), ("Expired", 1.8), ("Transfer to another hospital", 1.7)]
DENIAL_REASONS = [("Prior authorization required", 24), ("Medical necessity not established", 21),
                  ("Coding or billing error", 17), ("Patient eligibility", 13), ("Missing documentation", 12),
                  ("Duplicate claim", 6), ("Timely filing limit", 4), ("Non-covered service", 3)]


def wpick(rng, items):
    """items: list of (value, weight)"""
    total = sum(w for _, w in items)
    r = rng.random() * total
    for v, w in items:
        r -= w
        if r <= 0:
            return v
    return items[-1][0]


def age_on(birth, d):
    return d.year - birth.year - ((d.month, d.day) < (birth.month, birth.day))


def age_group(a):
    if a < 18:
        return "0-17"
    if a < 35:
        return "18-34"
    if a < 50:
        return "35-49"
    if a < 65:
        return "50-64"
    if a < 75:
        return "65-74"
    return "75+"


def year_frac(d):
    return (d - START).days / 365.25


def build(rng, patients=3000):
    s = Script("Meridian Health sample data (healthcare database)",
               """A synthetic multi-state health system, Jan 2022 - Nov 2026: patients, encounters, diagnoses (ICD-10-CM),
procedures, lab results, medication orders and claims. Load into the 'healthcare' HSQLDB database.""")
    add_date_dimension(s, START, END)

    t_fac = s.table("FACILITY", [
        ("FACILITY_ID", "INTEGER"), ("FACILITY_NAME", "VARCHAR(60)"), ("FACILITY_TYPE", "VARCHAR(30)"),
        ("LICENSED_BEDS", "INTEGER"), ("CITY", "VARCHAR(40)"), ("STATE", "CHAR(2)"), ("STATE_NAME", "VARCHAR(30)"),
        ("REGION", "VARCHAR(20)"), ("COUNTRY", "VARCHAR(30)"), ("LATITUDE", "DECIMAL(9,4)"),
        ("LONGITUDE", "DECIMAL(9,4)"), ("OPENED_YEAR", "INTEGER")], "FACILITY_ID")
    for f in FACILITIES:
        t_fac.add(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], "United States", f[8], f[9],
                  rng.choice([1962, 1971, 1984, 1993, 2001, 2008, 2014, 2019]))
    hospitals = [f for f in FACILITIES if f[2] == "Hospital"]
    by_region = {}
    for f in FACILITIES:
        by_region.setdefault(f[7], []).append(f)

    t_dept = s.table("DEPARTMENT", [("DEPARTMENT_ID", "INTEGER"), ("DEPARTMENT_NAME", "VARCHAR(40)"),
                                    ("SERVICE_LINE", "VARCHAR(30)")], "DEPARTMENT_ID")
    for d in DEPARTMENTS:
        t_dept.add(*d)

    t_payer = s.table("PAYER", [("PAYER_ID", "INTEGER"), ("PAYER_NAME", "VARCHAR(50)"), ("PAYER_TYPE", "VARCHAR(30)")],
                      "PAYER_ID")
    for p in PAYERS:
        t_payer.add(p[0], p[1], p[2])

    t_dx = s.table("DIAGNOSIS", [("ICD10_CODE", "VARCHAR(10)"), ("DIAGNOSIS_DESC", "VARCHAR(100)"),
                                 ("ICD10_CHAPTER", "VARCHAR(50)"), ("DIAGNOSIS_CATEGORY", "VARCHAR(60)"),
                                 ("IS_CHRONIC", "CHAR(1)"), ("SERVICE_LINE", "VARCHAR(30)")], "ICD10_CODE")
    for d in DX:
        t_dx.add(d[0], d[1], d[2], d[3], "Y" if d[4] else "N", DEPT[d[5]][2])

    t_proc = s.table("PROCEDURE_CODE", [("PROCEDURE_CODE", "VARCHAR(10)"), ("PROCEDURE_NAME", "VARCHAR(60)"),
                                        ("PROCEDURE_CATEGORY", "VARCHAR(30)"), ("STANDARD_CHARGE", "DECIMAL(12,2)")],
                     "PROCEDURE_CODE")
    for p in PROCS:
        t_proc.add(p[0], p[1], p[2], p[4])

    t_lab = s.table("LAB_TEST", [("LAB_TEST_ID", "INTEGER"), ("LAB_CODE", "VARCHAR(10)"), ("LAB_TEST_NAME", "VARCHAR(40)"),
                                 ("LAB_CATEGORY", "VARCHAR(20)"), ("UNIT", "VARCHAR(16)"),
                                 ("REF_LOW", "DECIMAL(10,2)", True), ("REF_HIGH", "DECIMAL(10,2)", True)], "LAB_TEST_ID")
    for l in LABS:
        t_lab.add(l[0], l[1], l[2], l[3], l[4], l[5], l[6])

    t_drug = s.table("DRUG", [("DRUG_ID", "INTEGER"), ("GENERIC_NAME", "VARCHAR(40)"), ("DRUG_CLASS", "VARCHAR(50)"),
                              ("ROUTE", "VARCHAR(20)"), ("IS_GENERIC", "CHAR(1)"), ("DAILY_COST", "DECIMAL(10,2)")],
                     "DRUG_ID")
    for d in DRUGS:
        t_drug.add(d[0], d[1], d[2], d[3], d[4], d[5])

    # providers
    t_prov = s.table("PROVIDER", [
        ("PROVIDER_ID", "INTEGER"), ("NPI", "CHAR(10)"), ("FIRST_NAME", "VARCHAR(30)"), ("LAST_NAME", "VARCHAR(30)"),
        ("PROVIDER_NAME", "VARCHAR(70)"), ("CREDENTIAL", "VARCHAR(6)"), ("SPECIALTY", "VARCHAR(40)"),
        ("DEPARTMENT_ID", "INTEGER"), ("FACILITY_ID", "INTEGER"), ("GENDER", "CHAR(1)"), ("HIRE_DATE", "DATE")],
        "PROVIDER_ID")
    providers = []  # (id, dept, facility)
    prov_by = {}
    pid = 1
    for f in FACILITIES:
        if f[2] == "Hospital":
            depts = [(d[0], 3 if d[0] in (1, 2, 3) else 2) for d in DEPARTMENTS]
        elif f[2] == "Ambulatory Clinic":
            depts = [(1, 6), (4, 1), (6, 1), (11, 1), (12, 2), (14, 2), (15, 1), (9, 1), (13, 1), (5, 1)]
        elif f[2] == "Urgent Care":
            depts = [(1, 3), (3, 2), (12, 1)]
        else:
            depts = [(9, 3), (10, 3), (15, 2)]
        for dept, n in depts:
            for _ in range(n + (1 if f[3] > 450 and dept in (2, 3, 4) else 0)):
                g = rng.choice("FM")
                fn = rng.choice(FIRST_F if g == "F" else FIRST_M)
                ln = rng.choice(LAST)
                cred = wpick(rng, [("MD", 62), ("DO", 12), ("NP", 16), ("PA", 10)] if dept not in (9, 10) else
                             [("MD", 80), ("DO", 12), ("PA", 8)])
                hire = START - datetime.timedelta(days=rng.randint(30, 9000))
                if rng.random() < 0.18:
                    hire = START + datetime.timedelta(days=rng.randint(0, (END - START).days - 200))
                npi = "1%09d" % rng.randint(0, 999999999)
                prefix = "Dr. " if cred in ("MD", "DO") else ""
                t_prov.add(pid, npi, fn, ln, "%s%s %s, %s" % (prefix, fn, ln, cred), cred, SPECIALTY[dept], dept, f[0],
                           g, hire)
                providers.append((pid, dept, f[0], hire))
                prov_by.setdefault((f[0], dept), []).append((pid, hire))
                prov_by.setdefault(("dept", dept), []).append((pid, hire))
                pid += 1

    def provider_for(fac_id, dept, d):
        cands = [p for p, h in prov_by.get((fac_id, dept), []) if h <= d] or \
                [p for p, h in prov_by.get((fac_id, dept), [])] or \
                [p for p, h in prov_by.get(("dept", dept), []) if h <= d] or [p for p, h in prov_by[("dept", dept)]]
        return rng.choice(cands)

    # patients
    t_pat = s.table("PATIENT", [
        ("PATIENT_ID", "INTEGER"), ("MRN", "VARCHAR(12)"), ("FIRST_NAME", "VARCHAR(30)"), ("LAST_NAME", "VARCHAR(30)"),
        ("GENDER", "VARCHAR(10)"), ("BIRTH_DATE", "DATE"), ("BIRTH_YEAR", "INTEGER"), ("RACE", "VARCHAR(45)"),
        ("ETHNICITY", "VARCHAR(25)"), ("PREFERRED_LANGUAGE", "VARCHAR(20)"), ("MARITAL_STATUS", "VARCHAR(12)"),
        ("CITY", "VARCHAR(40)"), ("STATE", "CHAR(2)"), ("POSTAL_CODE", "CHAR(5)"), ("REGION", "VARCHAR(20)"),
        ("HOME_FACILITY_ID", "INTEGER"), ("PRIMARY_PAYER_ID", "INTEGER"), ("PCP_PROVIDER_ID", "INTEGER", True),
        ("SMOKING_STATUS", "VARCHAR(15)"), ("RISK_SCORE", "DECIMAL(6,3)"), ("RISK_TIER", "VARCHAR(10)"),
        ("CHRONIC_CONDITION_COUNT", "INTEGER"), ("FIRST_VISIT_DATE", "DATE"), ("DECEASED_DATE", "DATE", True)],
        "PATIENT_ID")
    t_pc = s.table("PATIENT_CONDITION", [("PATIENT_ID", "INTEGER"), ("ICD10_CODE", "VARCHAR(10)"),
                                         ("ONSET_DATE", "DATE")], ["PATIENT_ID", "ICD10_CODE"])
    pats = []
    fac_weights = [(f, (f[3] or 120) + 150) for f in FACILITIES]
    for i in range(1, patients + 1):
        sex = "F" if rng.random() < 0.53 else "M"
        # hospital population skews older
        age2022 = int(min(98, max(0, rng.choice([
            rng.gauss(8, 5), rng.gauss(30, 8), rng.gauss(47, 9), rng.gauss(62, 7), rng.gauss(75, 7),
            rng.gauss(85, 5)]) if rng.random() < 0.9 else rng.uniform(0, 95))))
        birth = datetime.date(2022 - age2022, 1, 1) + datetime.timedelta(days=rng.randint(-364, 0))
        home = wpick(rng, fac_weights)
        race = wpick(rng, RACES)
        hisp = rng.random() < (0.38 if home[5] in ("TX", "CA", "AZ", "FL") else 0.12)
        eth = "Hispanic or Latino" if hisp else ("Unknown" if rng.random() < 0.04 else "Not Hispanic or Latino")
        lang = "Spanish" if hisp and rng.random() < 0.42 else wpick(rng, [
            ("English", 93), ("Chinese", 1.2), ("Vietnamese", 0.8), ("Arabic", 0.6), ("Russian", 0.5), ("Korean", 0.5),
            ("Haitian Creole", 0.4), ("Portuguese", 0.5), ("Tagalog", 0.5), ("Somali", 0.3)])
        conds = []
        for key, code, fn in CONDITIONS:
            p = fn(age2022, sex)
            if key in ("CHF", "CAD") and "HTN" in conds:
                p *= 1.6
            if key == "DM2" and "OBES" in conds:
                p *= 1.8
            if key == "CKD" and "DM2" in conds:
                p *= 2.0
            if rng.random() < p:
                conds.append(key)
        smoker = wpick(rng, [("Never", 58), ("Former", 25), ("Current", 12), ("Unknown", 5)]) if age2022 >= 14 else "Never"
        if smoker == "Current" and age2022 > 45 and rng.random() < 0.25 and "COPD" not in conds:
            conds.append("COPD")
        weights = {"CHF": 0.33, "COPD": 0.33, "CKD": 0.29, "DM2": 0.30, "CAD": 0.14, "AFIB": 0.27, "LUCA": 1.0,
                   "BRCA": 0.15, "PRCA": 0.15, "DEP": 0.31, "HTN": 0.04, "OBES": 0.25, "ASTH": 0.10}
        risk = 0.25 + age2022 * 0.006 + sum(weights.get(c, 0.05) for c in conds) + rng.gauss(0, 0.08)
        risk = round(max(0.12, risk), 3)
        tier = "Low" if risk < 0.8 else "Moderate" if risk < 1.5 else "High" if risk < 2.5 else "Very High"
        # payer by age
        if age2022 >= 64:
            payer = wpick(rng, [(1, 46), (2, 27), (3, 19), (4, 4), (11, 2), (12, 2)])
        else:
            payer = wpick(rng, [(6, 16), (7, 15), (8, 12), (9, 11), (4, 10), (5, 13), (10, 9), (11, 4), (12, 7)])
        if age2022 < 18 and payer in (10,):
            payer = 5
        first = START + datetime.timedelta(days=int(min((END - START).days - 30,
                                                        abs(rng.gauss(0, 420)) if rng.random() < 0.55
                                                        else rng.uniform(0, (END - START).days - 30))))
        deceased = None
        if risk > 1.6 and age2022 > 65 and rng.random() < 0.10 + 0.04 * (risk - 1.6):
            deceased = first + datetime.timedelta(days=rng.randint(120, max(130, (END - first).days)))
            if deceased > END:
                deceased = None
        marital = "Single" if age2022 < 24 else wpick(rng, [("Married", 50), ("Single", 26), ("Divorced", 12),
                                                            ("Widowed", 8 + age2022 / 10), ("Partnered", 4)])
        mrn = "MRN%08d" % (10000000 + i * 37 % 9000000 + i)
        fn = rng.choice(FIRST_F if sex == "F" else FIRST_M)
        ln = rng.choice(LAST)
        zipc = ZIP3[home[5]] + "%02d" % rng.randint(1, 99)
        onset = {}
        for c in conds:
            onset[c] = first - datetime.timedelta(days=rng.randint(60, 4000))
            t_pc.add(i, COND_DX[c], onset[c])
        pats.append(dict(id=i, sex=sex, birth=birth, home=home, payer=payer, conds=conds, risk=risk, first=first,
                         deceased=deceased, smoker=smoker, row=[i, mrn, fn, ln, "Female" if sex == "F" else "Male",
                                                                 birth, birth.year, race, eth, lang, marital, home[4],
                                                                 home[5], zipc, home[7], home[0], payer, None, smoker,
                                                                 risk, tier, len(conds), first, deceased]))

    # PCP assignment (primary care provider at/near home facility)
    for p in pats:
        dept = 12 if age_on(p["birth"], p["first"]) < 18 else 1
        cands = prov_by.get((p["home"][0], dept)) or prov_by.get((p["home"][0], 1)) or prov_by[("dept", dept)]
        p["pcp"] = rng.choice(cands)[0]
        p["row"][17] = p["pcp"] if rng.random() < 0.88 else None
    for p in pats:
        t_pat.add(*p["row"])

    # encounters
    t_enc = s.table("ENCOUNTER", [
        ("ENCOUNTER_ID", "INTEGER"), ("PATIENT_ID", "INTEGER"), ("ENCOUNTER_TYPE", "VARCHAR(15)"),
        ("ADMIT_SOURCE", "VARCHAR(20)"), ("ADMIT_DATE_KEY", "INTEGER"), ("ADMIT_DATE", "TIMESTAMP"),
        ("DISCHARGE_DATE", "TIMESTAMP"), ("DISCHARGE_DATE_KEY", "INTEGER"), ("LENGTH_OF_STAY", "INTEGER"),
        ("FACILITY_ID", "INTEGER"), ("DEPARTMENT_ID", "INTEGER"), ("PROVIDER_ID", "INTEGER"), ("PAYER_ID", "INTEGER"),
        ("PRIMARY_ICD10_CODE", "VARCHAR(10)"), ("DISCHARGE_DISPOSITION", "VARCHAR(30)"),
        ("PATIENT_AGE", "INTEGER"), ("AGE_GROUP", "VARCHAR(6)"), ("GENDER", "VARCHAR(10)"),
        ("ACUITY_LEVEL", "INTEGER", True), ("ED_WAIT_MINUTES", "INTEGER", True), ("ICU_DAYS", "INTEGER"),
        ("IS_READMISSION_30D", "INTEGER"), ("IS_READMITTED_30D", "INTEGER"), ("SURVEY_SCORE", "INTEGER", True),
        ("TOTAL_CHARGES", "DECIMAL(12,2)"), ("ALLOWED_AMOUNT", "DECIMAL(12,2)"), ("PAID_AMOUNT", "DECIMAL(12,2)"),
        ("PATIENT_RESPONSIBILITY", "DECIMAL(12,2)"), ("DIRECT_COST", "DECIMAL(12,2)"),
        ("CLAIM_STATUS", "VARCHAR(12)"), ("DENIAL_REASON", "VARCHAR(40)", True), ("DAYS_TO_PAYMENT", "INTEGER", True),
        ("ENCOUNTER_COUNT", "INTEGER")], "ENCOUNTER_ID")
    s.index("ENCOUNTER", "ADMIT_DATE_KEY")
    s.index("ENCOUNTER", "PATIENT_ID")
    t_edx = s.table("ENCOUNTER_DIAGNOSIS", [("ENCOUNTER_ID", "INTEGER"), ("DX_SEQ", "INTEGER"),
                                            ("ICD10_CODE", "VARCHAR(10)"), ("IS_PRIMARY", "CHAR(1)"),
                                            ("POA_INDICATOR", "CHAR(1)")], ["ENCOUNTER_ID", "DX_SEQ"])
    t_eproc = s.table("ENCOUNTER_PROCEDURE", [
        ("ENCOUNTER_ID", "INTEGER"), ("PROC_SEQ", "INTEGER"), ("PROCEDURE_CODE", "VARCHAR(10)"),
        ("PROCEDURE_DATE_KEY", "INTEGER"), ("PROVIDER_ID", "INTEGER"), ("FACILITY_ID", "INTEGER"),
        ("CHARGE_AMOUNT", "DECIMAL(12,2)"), ("PROCEDURE_COUNT", "INTEGER")], ["ENCOUNTER_ID", "PROC_SEQ"])
    t_labr = s.table("LAB_RESULT", [
        ("LAB_RESULT_ID", "INTEGER"), ("ENCOUNTER_ID", "INTEGER"), ("PATIENT_ID", "INTEGER"), ("LAB_TEST_ID", "INTEGER"),
        ("RESULT_DATE_KEY", "INTEGER"), ("FACILITY_ID", "INTEGER"), ("RESULT_VALUE", "DECIMAL(10,2)"),
        ("ABNORMAL_FLAG", "VARCHAR(8)"), ("IS_ABNORMAL", "INTEGER"), ("IS_CRITICAL", "INTEGER"),
        ("TURNAROUND_HOURS", "DECIMAL(6,1)"), ("PATIENT_AGE_GROUP", "VARCHAR(6)"), ("GENDER", "VARCHAR(10)"),
        ("RESULT_COUNT", "INTEGER")], "LAB_RESULT_ID")
    s.index("LAB_RESULT", "RESULT_DATE_KEY")
    # CWBA-462: LAB_RESULT summed by month and test, for an analysis model with an aggregate table. The name doesn't
    # match Mondrian's own rule (AGG_..._LAB_RESULT), so only a model that names the table reads it.
    t_labm = s.table("AGG_LAB_RESULT_MONTH", [
        ("MONTH_KEY", "INTEGER"), ("YEAR_ID", "INTEGER"), ("QTR_NAME", "VARCHAR(4)"), ("MONTH_ID", "INTEGER"),
        ("LAB_TEST_ID", "INTEGER"), ("RESULT_COUNT", "INTEGER"), ("IS_ABNORMAL", "INTEGER"), ("IS_CRITICAL", "INTEGER"),
        ("TURNAROUND_HOURS", "DECIMAL(12,1)"), ("FACT_COUNT", "INTEGER")], ["MONTH_KEY", "LAB_TEST_ID"])
    t_med = s.table("MEDICATION_ORDER", [
        ("MED_ORDER_ID", "INTEGER"), ("ENCOUNTER_ID", "INTEGER"), ("PATIENT_ID", "INTEGER"), ("DRUG_ID", "INTEGER"),
        ("PROVIDER_ID", "INTEGER"), ("FACILITY_ID", "INTEGER"), ("PAYER_ID", "INTEGER"), ("ORDER_DATE_KEY", "INTEGER"),
        ("ORDER_SETTING", "VARCHAR(15)"), ("DAYS_SUPPLY", "INTEGER"), ("REFILLS", "INTEGER"),
        ("IS_NEW_START", "INTEGER"), ("DRUG_COST", "DECIMAL(12,2)"), ("ORDER_COUNT", "INTEGER")], "MED_ORDER_ID")
    s.index("MEDICATION_ORDER", "ORDER_DATE_KEY")

    enc_list = []  # dicts, sorted later
    counters = {"enc": 0, "lab": 0, "med": 0}
    drug_started = set()

    def seasonal(d, boost):
        # winter peak around mid-January
        return 1 + boost * (0.5 + 0.5 * math.cos(2 * math.pi * (d.timetuple().tm_yday - 15) / 365.25))

    def covid_factor(d):
        y = year_frac(d)
        base = 2.2 * math.exp(-y * 1.6) + 0.25
        wave = 1 + 0.9 * max(0, math.cos(2 * math.pi * (d.timetuple().tm_yday - 20) / 365.25))
        return base * wave

    def pick_dx(p, setting, d, age):
        cands = []
        for code, desc, ch, cat, chronic, dept, sw, seas in DX:
            w = sw.get(setting, 0)
            if w == 0:
                continue
            if chronic and code not in [COND_DX[c] for c in p["conds"]]:
                related = {"E11.65": "DM2", "E11.22": "DM2", "N18.6": "CKD", "I21.4": "CAD", "I63.9": "AFIB",
                           "M16.11": "OA", "C18.9": "BRCA", "K57.30": "GERD", "F10.20": "DEP"}
                if related.get(code) in p["conds"]:
                    w *= 0.4
                elif code in ("I50.9", "J44.1", "N18.3", "I25.10", "I48.91", "E11.9", "I10", "E78.5", "E66.9",
                              "E03.9", "F32.9", "F41.1", "M17.11", "K21.9", "G47.33", "C50.911", "C61", "C34.90",
                              "G43.909", "J45.909"):
                    w *= 0.03 if setting in ("O", "T") else 0.08
                else:
                    w *= 0.15
            else:
                if chronic:
                    w *= 3.0
            if code in ("O80", "O82", "Z34.90"):
                if p["sex"] != "F" or not (17 <= age <= 44):
                    continue
                w *= 1.2 if 22 <= age <= 38 else 0.4
            if code in ("Z00.129", "H66.90") and age >= 18:
                continue
            if code in ("Z00.00",) and age < 18:
                continue
            if code == "Z12.31" and (p["sex"] != "F" or age < 40):
                continue
            if code == "Z12.11" and age < 45:
                continue
            if code in ("C50.911",) and p["sex"] != "F":
                continue
            if code == "C61" and p["sex"] != "M":
                continue
            if code in ("S72.001A", "I21.4", "I63.9", "A41.9", "N18.6") and age < 45:
                w *= 0.1
            if code in ("S72.001A",) and age >= 75:
                w *= 4
            if code == "U07.1":
                w *= covid_factor(d)
            if code in ("J11.1",):
                w *= 0.6 + 0.4 * math.exp(-max(0, year_frac(d) - 0.8))
            if seas:
                w *= seasonal(d, seas)
            if age < 18 and code in ("I10", "E78.5", "I50.9", "I25.10", "J44.1", "N18.3", "M17.11"):
                continue
            cands.append((code, w))
        return wpick(rng, cands)

    def secondary_dx(p, primary, n):
        pool = [COND_DX[c] for c in p["conds"] if COND_DX[c] != primary]
        rng.shuffle(pool)
        return pool[:n]

    def charges_for(setting, primary, los, d, acuity):
        infl = 1.045 ** year_frac(d)
        if setting == "O":
            base = rng.uniform(190, 420)
        elif setting == "T":
            base = rng.uniform(140, 210)
        elif setting == "E":
            base = 1100 + acuity * rng.uniform(500, 1400)
        elif setting == "B":
            base = rng.uniform(6500, 11000)
        elif setting == "S":
            base = rng.uniform(4200, 9000)
        else:
            per_day = rng.uniform(3900, 6200)
            base = per_day * max(1, los) + rng.uniform(2500, 9000)
        return base * infl

    def add_encounter(p, setting, d, source="Clinic referral", primary=None, readmit=False):
        age = age_on(p["birth"], d)
        if p["deceased"] and d > p["deceased"]:
            return None
        primary = primary or pick_dx(p, setting, d, age)
        dxrow = DXI[primary]
        dept = dxrow[5]
        if setting == "E":
            dept = 3
        if setting in ("O", "T") and dept in (3, 2):
            dept = 12 if age < 18 else 1
        if setting == "T" and dept in (9, 10, 15):
            dept = 1
        if age < 18 and dept in (1, 2):
            dept = 12
        # facility
        if setting in ("E", "I", "B"):
            fac = p["home"] if p["home"][2] == "Hospital" else rng.choice(
                [f for f in hospitals if f[7] == p["home"][7]])
            if setting == "E" and p["home"][2] == "Urgent Care" and rng.random() < 0.35:
                fac = p["home"]
        elif setting == "S":
            ascs = [f for f in by_region[p["home"][7]] if f[2] == "Ambulatory Surgery Center"]
            fac = rng.choice(ascs) if ascs and rng.random() < 0.7 else rng.choice(
                [f for f in hospitals if f[7] == p["home"][7]])
        else:
            fac = p["home"] if rng.random() < 0.82 else rng.choice(by_region[p["home"][7]])
        if setting == "O" and dept == 1 and fac[0] == p["home"][0] and rng.random() < 0.8:
            prov = p["pcp"]
        else:
            prov = provider_for(fac[0], dept, d)
        # times
        hour = rng.choice([7, 8, 8, 9, 9, 10, 10, 11, 13, 13, 14, 14, 15, 16]) if setting in ("O", "T", "S") \
            else int(rng.triangular(0, 23.99, 15))
        admit = datetime.datetime(d.year, d.month, d.day, hour, rng.choice([0, 15, 30, 45]))
        los = 0
        icu = 0
        acuity = None
        wait = None
        if setting == "I":
            base = {"I50.9": 4.6, "J44.1": 4.1, "J18.9": 4.3, "A41.9": 6.4, "I63.9": 4.9, "I21.4": 3.8,
                    "S72.001A": 5.2, "O80": 2.1, "O82": 3.2, "M17.11": 1.8, "M16.11": 2.0, "U07.1": 6.2,
                    "K35.80": 2.2, "C34.90": 6.0, "C50.911": 3.0, "N18.6": 4.4, "L03.115": 3.6}.get(primary, 3.8)
            if primary == "U07.1":
                base *= 1.0 - 0.12 * min(3, year_frac(d))
            base *= 1 - 0.025 * year_frac(d)  # length-of-stay programs
            los = max(1, int(round(rng.lognormvariate(math.log(base), 0.45))))
            if primary in ("A41.9", "I21.4", "I63.9", "U07.1", "J18.9", "C34.90") and rng.random() < 0.28:
                icu = max(1, min(los, int(rng.lognormvariate(math.log(2.5), 0.5))))
            disch = admit + datetime.timedelta(days=los, hours=rng.randint(-6, 6))
        elif setting == "B":
            los = 1
            disch = admit + datetime.timedelta(hours=rng.randint(18, 40))
        elif setting == "E":
            acuity = wpick(rng, [(1, 1), (2, 12), (3, 44), (4, 33), (5, 10)])
            region_adj = {"Northeast": 1.15, "South": 1.08, "Midwest": 0.95, "West": 1.0}[fac[7]]
            winter = seasonal(d, 0.35)
            trend = 1 - 0.05 * year_frac(d)
            wait = int(max(3, rng.lognormvariate(math.log(24 * region_adj * winter * trend * (1.5 if acuity >= 4 else 0.6)), 0.55)))
            disch = admit + datetime.timedelta(minutes=wait + rng.randint(90, 420))
        else:
            disch = admit + datetime.timedelta(minutes=rng.choice([20, 30, 40, 60, 90]) if setting != "S"
                                               else rng.randint(180, 420))
        disch_d = disch.date()
        if disch_d > END:
            disch_d = END
            disch = datetime.datetime(END.year, END.month, END.day, 18, 0)
        if setting == "I":
            disp = wpick(rng, [(k, w * (1.8 if k in ("Skilled nursing facility", "Hospice", "Expired") and age > 75
                                         else 1)) for k, w in DISPOSITIONS_IP])
            if primary in ("O80", "O82", "M17.11", "M16.11", "K35.80"):
                disp = "Home" if rng.random() < 0.9 else "Home health"
        elif setting == "E":
            disp = "Home" if rng.random() < 0.93 else wpick(rng, [("Left without being seen", 5),
                                                                  ("Transfer to another hospital", 2)])
        elif setting == "B":
            disp = "Home"
        else:
            disp = "Home"
        if disp == "Expired":
            if p["deceased"] is None or p["deceased"] > disch_d:
                p["deceased"] = disch_d
                p["row"][23] = disch_d
        payer = p["payer"]
        if age >= 65 and payer not in (1, 2, 3, 4, 11, 12):
            payer = wpick(rng, [(1, 5), (2, 3), (3, 2)])
            p["payer"] = payer
        charges = charges_for(setting, primary, los, d, acuity or 3)
        counters["enc"] += 1
        e = dict(id=counters["enc"], p=p, setting=setting, d=d, admit=admit, disch=disch, disch_d=disch_d, los=los,
                 fac=fac, dept=dept, prov=prov, payer=payer, primary=primary, disp=disp, age=age, acuity=acuity,
                 wait=wait, icu=icu, source=source, readmit=readmit, charges=charges, procs=[], dxs=[])
        enc_list.append(e)
        # diagnoses
        sec = secondary_dx(p, primary, {"I": 4, "B": 2, "E": 1, "O": 1, "T": 1, "S": 1}[setting])
        e["dxs"] = [primary] + sec
        # procedures
        add_procedures(e)
        # labs
        add_labs(e)
        # meds
        add_meds(e)
        # ED -> admission
        if setting == "E" and primary in ("I50.9", "J44.1", "J18.9", "A41.9", "I63.9", "I21.4", "S72.001A",
                                          "U07.1", "R07.9", "R55", "K35.80", "L03.115") and acuity <= 3:
            p_admit = {"A41.9": 0.85, "I21.4": 0.9, "I63.9": 0.9, "S72.001A": 0.9, "K35.80": 0.8, "I50.9": 0.55,
                       "J44.1": 0.45, "J18.9": 0.45, "U07.1": 0.35, "R07.9": 0.1, "R55": 0.15, "L03.115": 0.2}[primary]
            if rng.random() < p_admit:
                e["disp"] = "Admitted"
                ip_primary = {"R07.9": "I21.4" if rng.random() < 0.3 else "I25.10", "R55": "I48.91"}.get(primary,
                                                                                                         primary)
                if ip_primary == "I25.10":
                    add_encounter(p, "B", d, source="Emergency", primary="R07.9")
                else:
                    add_encounter(p, "I", d, source="Emergency", primary=ip_primary)
        return e

    def add_procedures(e):
        s_, pr, d = e["setting"], e["primary"], e["d"]
        out = []
        em = {"O": "PR1001", "T": "PR1003", "E": "PR1005" if (e["acuity"] or 3) <= 2 else "PR1004",
              "I": "PR1006", "B": "PR1006"}.get(s_)
        if s_ == "O" and pr in ("Z00.00", "Z00.129"):
            em = "PR1007"
        elif s_ == "O" and rng.random() < 0.12:
            em = "PR1002"
        if em:
            out.append(em)
        rules = {
            "R07.9": ["PR2001", "PR3001"], "I21.4": ["PR2001", "PR2005", "PR2004"], "I50.9": ["PR2001", "PR2002"],
            "I48.91": ["PR2001"], "I25.10": ["PR2003"], "I63.9": ["PR3002", "PR3007"], "S06.0X0A": ["PR3002"],
            "R10.9": ["PR3003"], "K35.80": ["PR3003", "PR4003"], "K80.20": ["PR4004"], "M17.11": ["PR4001"],
            "M16.11": ["PR4002"], "S72.001A": ["PR3001", "PR4005"], "J18.9": ["PR3001", "PR8003"],
            "J44.1": ["PR3001", "PR8006"], "A41.9": ["PR8003", "PR3001"], "U07.1": ["PR3001"],
            "Z12.31": ["PR3005"], "Z12.11": ["PR5001"], "K21.9": ["PR5002"], "O80": ["PR6001"], "O82": ["PR6002"],
            "Z34.90": ["PR6003"], "Z23": ["PR7001" if d.month in (9, 10, 11, 12, 1) else "PR7002"],
            "N18.6": ["PR8001"], "C34.90": ["PR8002"], "C50.911": ["PR8002"], "C18.9": ["PR8002"],
            "G47.33": ["PR8005"], "F32.9": ["PR7004"], "F41.1": ["PR7004"], "M54.50": ["PR7003"],
            "S93.401A": ["PR3001"], "R55": ["PR2001", "PR3002"],
        }
        for code in rules.get(pr, []):
            if code in ("PR4001", "PR4002") and s_ not in ("I", "S"):
                continue
            if code in ("PR4003", "PR4004", "PR4005", "PR2004", "PR2005", "PR6001", "PR6002") and s_ not in ("I", "S", "B"):
                continue
            if code == "PR2004" and rng.random() < 0.35:
                continue
            if code == "PR8002" and s_ == "T":
                continue
            if code in ("PR7004",) and s_ not in ("O", "T"):
                continue
            if rng.random() < 0.9:
                out.append(code)
        if e["icu"] and e["primary"] in ("A41.9", "U07.1", "J18.9") and rng.random() < 0.4:
            out.append("PR8004")
        if s_ == "O" and d.month in (9, 10, 11) and rng.random() < 0.18:
            out.append("PR7001")
        total = 0
        infl = 1.045 ** year_frac(d)
        for i, code in enumerate(out, 1):
            ch = round(PRI[code][4] * infl * rng.uniform(0.9, 1.15), 2)
            total += ch
            pdate = e["d"] if s_ != "I" else e["d"] + datetime.timedelta(days=min(e["los"] - 1, rng.randint(0, 1)) if e["los"] > 1 else 0)
            e["procs"].append((i, code, date_key(min(pdate, END)), ch))
        e["charges"] += total * (0.6 if s_ in ("I",) else 0.35)

    def add_labs(e):
        p, s_, pr = e["p"], e["setting"], e["primary"]
        tests = []
        conds = p["conds"]
        if s_ in ("O",) and pr not in ("Z23", "Z12.31", "Z34.90"):
            if "DM2" in conds and rng.random() < 0.55:
                tests += [1, 2]
            if ("HLD" in conds or "CAD" in conds or pr == "Z00.00") and rng.random() < 0.35:
                tests += [3, 4, 5]
            if ("CKD" in conds or "HTN" in conds or "CHF" in conds or "DM2" in conds) and rng.random() < 0.4:
                tests += [6, 7, 8, 9]
            if "HYPO" in conds and rng.random() < 0.4:
                tests += [15]
            if pr == "Z00.00" and rng.random() < 0.6:
                tests += [10, 11, 12, 2, 19]
            if "PRCA" in conds and rng.random() < 0.5:
                tests += [18]
            if pr == "U07.1":
                tests += [20]
        elif s_ == "E":
            tests += [10, 11, 12, 6, 8, 9]
            if pr in ("R07.9", "I21.4", "I50.9"):
                tests += [13]
            if pr in ("I50.9",):
                tests += [14]
            if pr in ("A41.9", "J18.9", "L03.115"):
                tests += [16, 17]
            if pr in ("U07.1", "J11.1", "J18.9"):
                tests += [20]
        elif s_ in ("I", "B"):
            days = max(1, e["los"])
            tests += [10, 11, 6, 8, 9]
            for k in range(1, min(days, 4)):
                tests += [10, 6, 8]
            if pr in ("I50.9",):
                tests += [14, 14]
            if pr in ("I21.4", "R07.9"):
                tests += [13, 13, 13]
            if pr in ("A41.9",):
                tests += [17, 17, 16]
            if "DM2" in conds:
                tests += [1]
        for tid in tests:
            v = lab_value(tid, e)
            l = LAB[tid]
            flag, abn, crit = "Normal", 0, 0
            if l[5] is not None and v < l[5]:
                flag, abn = "Low", 1
            if l[6] is not None and v > l[6]:
                flag, abn = "High", 1
            if tid == 20:
                flag, abn = ("Positive", 1) if v < 35 else ("Negative", 0)
            if (l[7] is not None and v < l[7]) or (l[8] is not None and v > l[8]):
                flag, crit = "Critical", 1
                abn = 1
            counters["lab"] += 1
            tat = round(rng.lognormvariate(math.log(1.2 if s_ in ("E", "I", "B") else 18), 0.6), 1)
            rd = e["d"] if s_ != "I" else min(END, e["d"] + datetime.timedelta(days=rng.randint(0, max(0, e["los"] - 1))))
            t_labr.add(counters["lab"], e["id"], p["id"], tid, date_key(rd), e["fac"][0], round(v, 2), flag, abn, crit,
                       tat, age_group(e["age"]), "Female" if p["sex"] == "F" else "Male", 1)

    def lab_value(tid, e):
        p, conds, d, pr = e["p"], e["p"]["conds"], e["d"], e["primary"]
        yf = year_frac(d)
        g = rng.gauss
        if tid == 1:
            if "DM2" in conds:
                glp = 1 if (p["id"], "glp1") in drug_started else 0
                return max(5.2, g(8.1 - 0.12 * yf - 0.9 * glp, 1.3))
            return max(4.2, g(5.4 + (0.3 if "OBES" in conds else 0), 0.35))
        if tid == 2:
            return max(55, g(160 if "DM2" in conds else 92, 38 if "DM2" in conds else 10))
        if tid == 3:
            statin = "HLD" in conds or "CAD" in conds
            return max(30, g(98 if statin else 118, 28))
        if tid == 4:
            return max(22, g(52 if p["sex"] == "F" else 44, 11))
        if tid == 5:
            return max(40, g(175 if ("DM2" in conds or "OBES" in conds) else 120, 55))
        if tid == 6:
            if "N18.6" in e["dxs"] or pr == "N18.6":
                return max(3, g(6.5, 1.5))
            if "CKD" in conds:
                return max(1.1, g(1.7, 0.35))
            return max(0.4, g(0.95 if p["sex"] == "F" else 1.05, 0.18) + (0.4 if pr == "A41.9" else 0))
        if tid == 7:
            if "CKD" in conds:
                return max(8, g(44, 10))
            return max(20, min(125, g(92 - max(0, e["age"] - 40) * 0.6, 14)))
        if tid == 8:
            return g(4.2 + (0.35 if "CKD" in conds else 0), 0.45)
        if tid == 9:
            return g(139 - (3 if pr in ("I50.9", "A41.9") else 0), 3)
        if tid == 10:
            if pr in ("A41.9", "J18.9", "L03.115", "K35.80"):
                return max(3, g(15.5, 4.5))
            return max(2.5, g(7.2, 1.8))
        if tid == 11:
            base = 13.2 if p["sex"] == "F" else 14.8
            if "CKD" in conds or pr in ("C34.90", "C50.911", "C18.9"):
                base -= 2.2
            return max(6, g(base, 1.3))
        if tid == 12:
            return max(40, g(255, 65))
        if tid == 13:
            if pr == "I21.4":
                return max(40, rng.lognormvariate(math.log(380), 0.9))
            return max(1, rng.lognormvariate(math.log(8), 0.8))
        if tid == 14:
            if pr == "I50.9" or "CHF" in conds:
                return max(300, rng.lognormvariate(math.log(2400), 0.8))
            return max(10, rng.lognormvariate(math.log(120), 0.7))
        if tid == 15:
            return max(0.05, rng.lognormvariate(math.log(2.4 if "HYPO" not in conds else 3.6), 0.55))
        if tid == 16:
            if pr in ("A41.9", "J18.9", "L03.115", "U07.1"):
                return max(5, rng.lognormvariate(math.log(95), 0.6))
            return max(0.2, rng.lognormvariate(math.log(3), 0.9))
        if tid == 17:
            return max(0.5, rng.lognormvariate(math.log(3.1 if pr == "A41.9" else 1.2), 0.45))
        if tid == 18:
            return max(0.1, rng.lognormvariate(math.log(6.5 if "PRCA" in conds else 1.3), 0.7))
        if tid == 19:
            return max(6, g(27 + (4 if d.month in (7, 8, 9) else -2), 9))
        if tid == 20:
            return g(24, 5) if pr == "U07.1" else 40 + rng.random() * 5
        return 0

    def add_meds(e):
        p, s_, pr, d = e["p"], e["setting"], e["primary"], e["d"]
        orders = []
        yf = year_frac(d)
        if s_ in ("O", "T"):
            for c in p["conds"]:
                if COND_DX.get(c) == pr or (rng.random() < 0.18 and c in COND_DRUGS):
                    if c in COND_DRUGS:
                        orders.append((wpick(rng, COND_DRUGS[c]), 90))
            # GLP-1 / GIP adoption for diabetes and obesity, accelerating over time
            if ("DM2" in p["conds"] or ("OBES" in p["conds"] and e["age"] >= 18)) and pr in ("E11.9", "E11.65", "E66.9", "Z00.00"):
                pglp = (0.05 + 0.09 * yf) * (1.0 if "DM2" in p["conds"] else 0.6)
                if rng.random() < pglp:
                    orders.append((4 if (d >= datetime.date(2023, 6, 1) and rng.random() < 0.15 + 0.1 * yf) else 3, 30))
                    drug_started.add((p["id"], "glp1"))
        for drug in DX_ACUTE_DRUGS.get(pr, []):
            if rng.random() < 0.7:
                did = drug[0]
                if did == 36 and (s_ not in ("O", "T", "E") or e["age"] < 12):
                    continue
                if did == 34 and rng.random() < 0.2 + 0.12 * yf:   # opioid stewardship: fewer opioid orders over time
                    continue
                orders.append((did, 5 if s_ in ("O", "T", "E") else max(1, e["los"])))
        if s_ == "I" and rng.random() < 0.55:
            orders.append((35, max(1, e["los"])))
        if s_ == "I" and pr == "I50.9":
            orders.append((13, max(1, e["los"])))
            if rng.random() < 0.25 + 0.08 * yf:
                orders.append((14, 30))      # guideline-directed therapy rising
            if rng.random() < 0.2 + 0.1 * yf:
                orders.append((5, 30))
        seen = set()
        for did, days in orders:
            if did in seen:
                continue
            seen.add(did)
            drug = DRUG[did]
            setting = {"O": "Ambulatory", "T": "Ambulatory", "E": "Emergency", "I": "Inpatient", "B": "Inpatient",
                       "S": "Ambulatory"}[s_]
            refills = rng.choice([0, 1, 2, 3, 5, 11]) if drug[6] and s_ in ("O", "T") else 0
            key = (p["id"], did)
            new = 0 if key in drug_started else 1
            drug_started.add(key)
            counters["med"] += 1
            cost = round(drug[5] * days * rng.uniform(0.85, 1.15) * (1.03 ** yf), 2)
            t_med.add(counters["med"], e["id"], p["id"], did, e["prov"], e["fac"][0], e["payer"], date_key(d), setting,
                      days, refills, new, cost, 1)

    # encounter generation per patient
    for p in pats:
        d = p["first"]
        risk = p["risk"]
        # first visit
        first_setting = wpick(rng, [("O", 70), ("E", 18), ("T", 8), ("I", 4)])
        add_encounter(p, first_setting, d, source="Clinic referral" if first_setting != "E" else "Walk-in")
        while True:
            age = age_on(p["birth"], d)
            yf = year_frac(d)
            out_rate = 0.85 + 1.0 * risk + (1.2 if age < 2 else 0) + (0.3 if age > 70 else 0)
            tele_share = max(0.08, 0.20 - 0.05 * yf)
            ed_rate = 0.07 + 0.11 * risk + (0.08 if age < 5 else 0)
            ip_rate = 0.02 + 0.10 * max(0, risk - 0.4) ** 1.4
            surg_rate = 0.012 + (0.05 if "OA" in p["conds"] and age > 50 else 0) + (0.02 if age > 45 else 0)
            winter = seasonal(d, 0.25)
            out_rate *= winter
            ed_rate *= winter
            ip_rate *= winter
            total = out_rate + ed_rate + ip_rate + surg_rate
            gap = rng.expovariate(total / 365.25)
            d = d + datetime.timedelta(days=max(1, int(gap)))
            if d > END:
                break
            if p["deceased"] and d > p["deceased"]:
                break
            r = rng.random() * total
            if r < out_rate:
                setting = "T" if rng.random() < tele_share else "O"
            elif r < out_rate + ed_rate:
                setting = "E"
            elif r < out_rate + ed_rate + ip_rate:
                setting = "I"
            else:
                setting = "S"
            src = "Walk-in" if setting == "E" else ("Physician referral" if setting in ("I", "S") else "Scheduled")
            e = add_encounter(p, setting, d, source=src)
            # readmission scheduling after inpatient stay
            if e and setting in ("I",) or (e and e.get("disp") == "Admitted"):
                last = [x for x in enc_list if x["p"] is p and x["setting"] == "I"]
                if last:
                    ip = last[-1]
                    base = {"I50.9": 0.40, "J44.1": 0.36, "A41.9": 0.33, "J18.9": 0.27, "N18.6": 0.38,
                            "I21.4": 0.26, "U07.1": 0.20, "S72.001A": 0.19}.get(ip["primary"], 0.15)
                    base *= (1 - 0.06 * year_frac(ip["d"]))  # transitional care program
                    if ip["disp"] in ("Left against medical advice",):
                        base *= 1.8
                    if ip["disp"] not in ("Expired", "Hospice") and rng.random() < base:
                        rd = ip["disch_d"] + datetime.timedelta(days=int(rng.triangular(2, 30, 6)))
                        if rd <= END:
                            re_primary = ip["primary"] if rng.random() < 0.55 else None
                            add_encounter(p, "I", rd, source="Emergency", primary=re_primary or None, readmit=True)
                            d = rd

    # readmission flags: any inpatient admission within 30 days of a prior inpatient discharge
    enc_list.sort(key=lambda x: (x["admit"], x["id"]))
    renum = {}
    for i, e in enumerate(enc_list, 1):
        renum[e["id"]] = i
    last_ip = {}
    for e in enc_list:
        e["is_readmission"] = 0
        e["readmitted"] = 0
    for e in enc_list:
        if e["setting"] != "I":
            continue
        pid_ = e["p"]["id"]
        prev = last_ip.get(pid_)
        if prev and 0 <= (e["d"] - prev["disch_d"]).days <= 30 and prev["disp"] not in ("Expired", "Transfer to another hospital"):
            e["is_readmission"] = 1
            prev["readmitted"] = 1
        last_ip[pid_] = e

    today = END
    type_name = {"O": "Outpatient", "T": "Telehealth", "E": "Emergency", "I": "Inpatient", "B": "Observation",
                 "S": "Day Surgery"}
    for e in enc_list:
        p = e["p"]
        payer = PAYER[e["payer"]]
        charges = round(e["charges"], 2)
        age = e["age"]
        if p["deceased"] and e["d"] > p["deceased"]:
            pass
        ratio = payer[3] * rng.uniform(0.9, 1.1)
        allowed = round(charges * ratio, 2)
        if payer[2] == "Self-Pay":
            pr_share = 1.0
        else:
            pr_share = payer[5] * (0.5 if e["setting"] in ("I", "B") else 1.0) * rng.uniform(0.6, 1.3)
        patient_resp = round(min(allowed, allowed * pr_share if payer[2] != "Self-Pay" else allowed), 2)
        denial_rate = payer[4] * (1.25 if e["setting"] in ("I", "B") else 1.0) * (1 + 0.04 * year_frac(e["d"]))
        days_old = (today - e["disch_d"]).days
        status, reason, dtp = "Paid", None, None
        if payer[2] == "Self-Pay":
            collected = rng.random() < 0.38
            status = "Paid" if collected else ("Pending" if days_old < 120 else "Written Off")
        elif days_old < rng.randint(18, 75):
            status = "Pending"
        elif rng.random() < denial_rate:
            reason = wpick(rng, DENIAL_REASONS)
            status = "Denied" if rng.random() < 0.6 else "Appealed"
            if status == "Appealed" and days_old > 90 and rng.random() < 0.55:
                status = "Paid"
        if status == "Paid":
            dtp = int(max(5, rng.lognormvariate(math.log({"Medicare": 18, "Medicare Advantage": 34, "Medicaid": 41,
                                                          "Commercial": 27, "Marketplace": 33, "Military": 24,
                                                          "Self-Pay": 52}[payer[2]]), 0.45)))
            paid = round(allowed - patient_resp, 2) if payer[2] != "Self-Pay" else round(allowed * rng.uniform(0.5, 1.0), 2)
        else:
            paid = 0.0
        if payer[2] == "Self-Pay":
            patient_resp = round(allowed, 2)
        cost = round(charges * rng.uniform(0.27, 0.36) * (1.02 ** year_frac(e["d"])), 2)
        survey = None
        if rng.random() < (0.32 if e["setting"] in ("I", "E") else 0.22):
            base = 8.6 - (0.9 if e["wait"] and e["wait"] > 60 else 0) - (0.6 if e["los"] > 6 else 0) \
                + 0.1 * year_frac(e["d"]) - (0.5 if e["is_readmission"] else 0)
            survey = int(max(0, min(10, round(rng.gauss(base, 1.6)))))
        t_enc.add(renum[e["id"]], p["id"], type_name[e["setting"]], e["source"], date_key(e["d"]), e["admit"], e["disch"],
                  date_key(e["disch_d"]), e["los"], e["fac"][0], e["dept"], e["prov"], e["payer"], e["primary"],
                  e["disp"], age, age_group(age), "Female" if p["sex"] == "F" else "Male", e["acuity"], e["wait"],
                  e["icu"], e["is_readmission"], e["readmitted"], survey, charges, allowed, paid, patient_resp, cost,
                  status, reason, dtp, 1)
        for i, code in enumerate(e["dxs"], 1):
            t_edx.add(renum[e["id"]], i, code, "Y" if i == 1 else "N",
                      "Y" if (e["setting"] in ("I", "B") and (i == 1 or rng.random() < 0.85)) else
                      ("N" if e["setting"] in ("I", "B") else "U"))
        for seq, code, dk, ch in e["procs"]:
            t_eproc.add(renum[e["id"]], seq, code, dk, e["prov"], e["fac"][0], ch, 1)
    # lab/med rows were written with provisional encounter ids: remap
    remap_col(t_labr, 1, renum)
    remap_col(t_med, 1, renum)
    t_labr.rows.sort(key=lambda r: (r[4], r[1], r[0]))
    t_med.rows.sort(key=lambda r: (r[7], r[1], r[0]))
    t_labr.rows = [(i,) + tuple(r[1:]) for i, r in enumerate(t_labr.rows, 1)]
    for row in lab_months(t_labr.rows):
        t_labm.add(*row)
    t_med.rows = [(i,) + tuple(r[1:]) for i, r in enumerate(t_med.rows, 1)]
    t_enc.rows.sort(key=lambda r: r[0])
    t_edx.rows.sort(key=lambda r: (r[0], r[1]))
    t_eproc.rows.sort(key=lambda r: (r[0], r[1]))

    # patient rows were added before deaths during encounters were known: rebuild deceased date
    t_pat.rows = [tuple(p["row"]) for p in pats]

    for tbl, col, ref, rcol in [
        ("PROVIDER", "DEPARTMENT_ID", "DEPARTMENT", "DEPARTMENT_ID"), ("PROVIDER", "FACILITY_ID", "FACILITY", "FACILITY_ID"),
        ("PATIENT", "HOME_FACILITY_ID", "FACILITY", "FACILITY_ID"), ("PATIENT", "PRIMARY_PAYER_ID", "PAYER", "PAYER_ID"),
        ("PATIENT_CONDITION", "PATIENT_ID", "PATIENT", "PATIENT_ID"),
        ("PATIENT_CONDITION", "ICD10_CODE", "DIAGNOSIS", "ICD10_CODE"),
        ("ENCOUNTER", "PATIENT_ID", "PATIENT", "PATIENT_ID"), ("ENCOUNTER", "FACILITY_ID", "FACILITY", "FACILITY_ID"),
        ("ENCOUNTER", "DEPARTMENT_ID", "DEPARTMENT", "DEPARTMENT_ID"), ("ENCOUNTER", "PROVIDER_ID", "PROVIDER", "PROVIDER_ID"),
        ("ENCOUNTER", "PAYER_ID", "PAYER", "PAYER_ID"), ("ENCOUNTER", "PRIMARY_ICD10_CODE", "DIAGNOSIS", "ICD10_CODE"),
        ("ENCOUNTER", "ADMIT_DATE_KEY", "DIM_DATE", "DATE_KEY"),
        ("ENCOUNTER_DIAGNOSIS", "ENCOUNTER_ID", "ENCOUNTER", "ENCOUNTER_ID"),
        ("ENCOUNTER_DIAGNOSIS", "ICD10_CODE", "DIAGNOSIS", "ICD10_CODE"),
        ("ENCOUNTER_PROCEDURE", "ENCOUNTER_ID", "ENCOUNTER", "ENCOUNTER_ID"),
        ("ENCOUNTER_PROCEDURE", "PROCEDURE_CODE", "PROCEDURE_CODE", "PROCEDURE_CODE"),
        ("LAB_RESULT", "ENCOUNTER_ID", "ENCOUNTER", "ENCOUNTER_ID"), ("LAB_RESULT", "LAB_TEST_ID", "LAB_TEST", "LAB_TEST_ID"),
        ("AGG_LAB_RESULT_MONTH", "LAB_TEST_ID", "LAB_TEST", "LAB_TEST_ID"),
        ("MEDICATION_ORDER", "ENCOUNTER_ID", "ENCOUNTER", "ENCOUNTER_ID"), ("MEDICATION_ORDER", "DRUG_ID", "DRUG", "DRUG_ID"),
    ]:
        s.fk(tbl, col, ref, rcol)
    return s


def lab_months(results):
    """One row of AGG_LAB_RESULT_MONTH for each month and test that has results in LAB_RESULT's rows."""
    sums = {}
    for r in results:
        test, day, abnormal, critical, hours, count = r[3], r[4], r[8], r[9], r[10], r[13]
        t = sums.setdefault((day // 100, test), [0, 0, 0, 0, 0])
        for i, v in enumerate((count, abnormal, critical, round(hours * 10), 1)):
            t[i] += v
    for (month, test), (count, abnormal, critical, tenths, rows) in sorted(sums.items()):
        m = month % 100
        yield month, month // 100, "QTR%d" % ((m - 1) // 3 + 1), m, test, count, abnormal, critical, tenths / 10, rows


def remap_col(table, idx, mapping):
    table.rows = [tuple(mapping[v] if j == idx else v for j, v in enumerate(r)) for r in table.rows]
