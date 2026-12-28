import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from namesound import key
# نفس القيم في NameSoundTest.kt
CASES = {"Lana Rhoades": "LN RDS", "لانا رودس": "LN RDS", "Johnny Sins": "JN SNS", "جوني سينز": "JN SNS",
         "Adriana Chechik": "DRN XK", "ادريانا تشيشيك": "DRN XK", "James Dean": "JMS DN", "جيمس دين": "JMS DN",
         "Melody Marks": "MLD MRKS", "ميلودي ماركس": "MLD MRKS", "Angela White": "NJL WT", "Alexis Texas": "LKS TKS"}
bad = {k: (key(k), v) for k, v in CASES.items() if key(k) != v}
assert not bad, bad
print("namesound ok")
