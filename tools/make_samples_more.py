#!/usr/bin/env python3
"""Second batch of synthetic sample documents (samples/batch2/), each testing a different case.

Every company, person, address and number is invented. Brands AURELE, BRUME and NORDLYS are the fictional brands of the
PIM demo data. Reuses the helpers of make_samples.py.
"""
import importlib.util
import json
import os
import random

from PIL import Image, ImageDraw, ImageFilter, ImageFont
from reportlab.lib.units import inch
from reportlab.platypus import Spacer

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ms", os.path.join(HERE, "make_samples.py"))
ms = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ms)
OUT = os.path.join(HERE, "..", "samples", "batch2")
ms.OUT = OUT
grid, h, p, pdf = ms.grid, ms.h, ms.p, ms.pdf

DOCS = []


def doc(file, type_, case, values, **extra):
    d = {"file": file, "type": type_, "case": case, "values": values}
    d.update(extra)
    DOCS.append(d)
    return d


# 1. French only: the English name and description must come back empty, the French ones filled
FR = doc("fiche-technique-AURELE-AU-D1188-fr.pdf", "PRODUCT_SPEC_DRESS", "French-only sheet: English fields stay empty",
         {"id": "AU-D1188", "name": "Robe chemise Céleste en popeline", "brand": "AURELE", "composition": "100 % coton",
          "care": "Lavage en machine à 30 °C", "price": "165.00", "currency": "EUR", "countryOfOrigin": "France",
          "DRESS_LENGTH": "Midi", "SLEEVE": "Manches longues", "NECKLINE": "Col chemise"})


def french_sheet():
    v = FR["values"]
    story = [h("Maison Aurèle - Fiche technique"), p("Collection Printemps-Été 2027 - document interne fournisseur"), Spacer(1, 8),
             grid([["Référence", v["id"]], ["Nom du produit", v["name"]], ["Marque", "Maison Aurèle"], ["Pays de fabrication", "France"],
                   ["Prix de vente conseillé", "165,00 €"]], [2.3 * inch, 4.4 * inch], head=False),
             Spacer(1, 10), h("Description", "Heading2"),
             p("Robe chemise en popeline de coton, longueur midi, boutonnée sur toute la hauteur, ceinture à nouer."),
             Spacer(1, 8), h("Matières et entretien", "Heading2"),
             grid([["Composition", v["composition"]], ["Entretien", v["care"]], ["Longueur", "Midi"], ["Manches", v["SLEEVE"]],
                   ["Encolure", v["NECKLINE"]]], [2.3 * inch, 4.4 * inch], head=False)]
    pdf(FR["file"], story)


# 2. Second knitwear sheet, values laid out in a paragraph rather than a table
KNIT = doc("spec-sheet-NORDLYS-NL-K0512.pdf", "PRODUCT_SPEC_KNIT", "Values in running text, not in a table",
           {"id": "NL-K0512", "nameEn": "Skagen cable-knit cardigan", "brand": "NORDLYS", "composition": "70% wool, 30% alpaca",
            "care": "Hand wash cold", "price": "189.00", "currency": "EUR", "countryOfOrigin": "Portugal", "KNIT_GAUGE": "7",
            "NECKLINE": "V-neck", "SLEEVE": "Long sleeve"})


def knit_text():
    v = KNIT["values"]
    story = [h("Nordlys - Autumn/Winter 2027 line sheet"),
             p("<b>Skagen cable-knit cardigan</b>, style number <b>NL-K0512</b>. A chunky 7-gauge cardigan in a 70% wool, "
               "30% alpaca blend, with a deep V-neck, long sleeves and horn-look buttons. Knitted in Portugal."),
             p("Care: hand wash cold, dry flat. Recommended retail price EUR 189.00. Delivery window: weeks 30 to 34."),
             Spacer(1, 10), h("Colours", "Heading2"), p("Oat melange, charcoal, forest green.")]
    pdf(KNIT["file"], story)


# 3. A scanned supplier form: a PDF made of one image, no text layer (needs vision=true on the documents connection)
SCAN = doc("supplier-setup-Kestrel-Fabrics-scan.pdf", "SUPPLIER_SETUP", "Scanned PDF, no text layer: read from the page image",
           {"legalName": "Kestrel Fabrics Inc.", "entityType": "CORP", "taxId": "98-7654321", "street": "1200 Loom Street",
            "city": "Paterson", "state": "NJ", "postalCode": "07501", "country": "US", "contactName": "Robin Achebe",
            "contactEmail": "billing@kestrel-fabrics.example", "contactPhone": "(973) 555-0172", "paymentMethod": "CHECK",
            "domestic": "true"})


def scanned_form():
    random.seed(11)
    W, H = 1275, 1650
    img = Image.new("L", (W, H), 238)
    d = ImageDraw.Draw(img)
    try:
        big = ImageFont.truetype("DejaVuSans-Bold.ttf", 40)
        f = ImageFont.truetype("DejaVuSans.ttf", 27)
        hand = ImageFont.truetype("DejaVuSans-Oblique.ttf", 29)
        small = ImageFont.truetype("DejaVuSans.ttf", 18)
    except OSError:
        big = f = hand = small = ImageFont.load_default()
    v = SCAN["values"]
    d.text((90, 80), "NEW SUPPLIER SETUP FORM", fill=20, font=big)
    d.text((90, 140), "Quillmere Retail Group - Procurement Services", fill=60, font=f)
    rows = [("Legal name", v["legalName"]), ("Entity type", "[ ] LLC   [X] Corporation   [ ] Partnership"),
            ("Federal tax ID (EIN)", v["taxId"]), ("Street", v["street"]), ("City / State / ZIP", "Paterson, NJ 07501"),
            ("Contact name", v["contactName"]), ("Email", v["contactEmail"]), ("Phone", v["contactPhone"]),
            ("Payment method", "[ ] EFT (ACH)   [X] Paper check"), ("Based in the United States?", "[X] Yes   [ ] No")]
    y = 230
    for k, x in rows:
        d.rectangle([90, y - 12, W - 90, y + 62], outline=110, width=2)
        d.text((108, y + 4), k, fill=40, font=f)
        d.text((560, y + 2), x, fill=15, font=hand)
        y += 88
    d.text((90, y + 40), "Signature: R. Achebe        Date: 12/04/2026", fill=30, font=hand)
    d.text((90, H - 80), ms.FOOT, fill=110, font=small)
    img = img.rotate(0.9, resample=Image.BICUBIC, fillcolor=200)
    px = img.load()
    for _ in range(40000):
        x, yy = random.randrange(W), random.randrange(H)
        px[x, yy] = max(0, min(255, px[x, yy] + random.randint(-25, 25)))
    img = img.filter(ImageFilter.GaussianBlur(0.7))
    img.convert("RGB").save(os.path.join(OUT, SCAN["file"]), "PDF", resolution=150)


# 4. One-way NDA: mutual must come back false, the term in years not months
NDA = doc("nda-oneway-Northgate-Larkspur.pdf", "NDA", "One-way NDA: mutual = false; term written in years",
          {"title": "NDA - Northgate Outfitters / Larkspur Design Studio", "contractType": "NDA", "firstParty": "Northgate Outfitters LLC",
           "secondParty": "Larkspur Design Studio", "effectiveDate": "2026-11-16", "termMonths": "12", "confidentialityYears": "5",
           "governingLaw": "State of New Jersey", "mutual": "false", "signedBy": "Avery Lindqvist; Jordan Mbeki"})


def nda_oneway():
    clauses = [("Parties", "This Non-Disclosure Agreement is entered into on November 16, 2026 between Northgate Outfitters LLC "
                "(the \"Disclosing Party\") and Larkspur Design Studio (the \"Recipient\")."),
               ("One-way disclosure", "Only the Disclosing Party will share Confidential Information under this Agreement. The Recipient "
                "shares none and receives no rights in what it is shown."),
               ("Term", "This Agreement lasts one (1) year. The Recipient's duty of confidentiality continues for five (5) years after "
                "the Agreement ends."),
               ("Governing law", "The laws of the State of New Jersey govern this Agreement.")]
    story = [h("Non-Disclosure Agreement")]
    for i, (t, x) in enumerate(clauses, 1):
        story += [h("%d. %s" % (i, t), "Heading3"), p(x)]
    story += [Spacer(1, 20), grid([["Northgate Outfitters LLC", "Larkspur Design Studio"], ["By: Avery Lindqvist", "By: Jordan Mbeki"],
                                   ["Title: Managing Member", "Title: Founder"]], [3.35 * inch, 3.35 * inch])]
    pdf(NDA["file"], story)


# 5. Second quote, euros, dates written day-first
QUOTE = doc("quote-Q-2026-0587-Harborline.pdf", "QUOTE", "Euro amounts with comma decimals; dates written day-first",
            {"number": "Q-2026-0587", "customer": "Maison Aurèle SAS", "issuedBy": "Harborline Textiles LLC", "quoteDate": "2026-12-09",
             "expiryDate": "2027-02-09", "currency": "EUR", "total": "7140.00", "paymentTerms": "30 days end of month"},
            lines=[["1", "Washed linen fabric, natural, 150 cm wide (metres)", "1200", "4,80", "5 760,00"],
                   ["2", "Cotton poplin, white, 145 cm wide (metres)", "400", "3,10", "1 240,00"],
                   ["3", "Swatch cards", "20", "7,00", "140,00"]])


def quote_eur():
    v = QUOTE["values"]
    story = [h("Quotation / Devis"), p("<b>Harborline Textiles LLC</b> - 410 Pier Avenue, Suite 12, Bayonne, NJ 07002"), Spacer(1, 8),
             grid([["Quote no.", v["number"]], ["Customer", v["customer"]], ["Date", "09/12/2026"], ["Valid until", "09/02/2027"],
                   ["Currency", "EUR"], ["Payment terms", v["paymentTerms"]]], [2.0 * inch, 4.7 * inch], head=False),
             Spacer(1, 12),
             grid([["#", "Item", "Qty", "Unit price", "Amount"]] + QUOTE["lines"] + [["", "", "", "Total", "7 140,00 €"]],
                  [0.4 * inch, 3.5 * inch, 0.7 * inch, 1.0 * inch, 1.1 * inch]),
             Spacer(1, 10), p("Prices ex works Bayonne, excluding VAT.")]
    pdf(QUOTE["file"], story)


def main():
    os.makedirs(OUT, exist_ok=True)
    french_sheet()
    knit_text()
    scanned_form()
    nda_oneway()
    quote_eur()
    with open(os.path.join(OUT, "expected.json"), "w", encoding="utf-8") as f:
        json.dump({d["file"]: {k: x for k, x in d.items() if k != "file"} for d in DOCS}, f, ensure_ascii=False, indent=1)
    with open(os.path.join(OUT, "README.md"), "w", encoding="utf-8") as f:
        f.write("# Synthetic samples, batch 2\n\nMade by `tools/make_samples_more.py`. Every name and number is invented.\n\n"
                "| File | Document type to choose | What it tests |\n|---|---|---|\n"
                + "".join("| %s | %s | %s |\n" % (d["file"], d["type"], d["case"]) for d in DOCS))
    print("wrote", len(DOCS), "samples to", os.path.relpath(OUT))


if __name__ == "__main__":
    main()
