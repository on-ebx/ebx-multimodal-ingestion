#!/usr/bin/env python3
"""Makes the synthetic sample documents of ebx-multimodal-ingestion (samples/) and their expected values (samples/expected.json).

Every company, person, address, number and product here is invented for demonstrations. Brands AURELE, BRUME and NORDLYS are
the fictional brands of the PIM demo data. No customer document is used. Requires reportlab and Pillow.
"""
import json
import os
import random

from PIL import Image, ImageDraw, ImageFilter, ImageFont
from reportlab import rl_config
from reportlab.lib import colors
from reportlab.lib.pagesizes import LETTER
from reportlab.lib.styles import getSampleStyleSheet
from reportlab.lib.units import inch
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle

# Flate only, like most real PDFs: the ebx-connectors 1.8.1 PDF reader finds no text layer behind ASCII85Decode
rl_config.useA85 = 0
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "samples")
SS = getSampleStyleSheet()
FOOT = "SYNTHETIC SAMPLE for ON EBX demonstrations - every name and number is invented."


def grid(rows, widths, head=True):
    t = Table(rows, colWidths=widths)
    style = [("GRID", (0, 0), (-1, -1), 0.4, colors.grey), ("VALIGN", (0, 0), (-1, -1), "TOP"), ("FONTSIZE", (0, 0), (-1, -1), 9)]
    if head:
        style += [("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#e8eef5")), ("FONTNAME", (0, 0), (-1, 0), "Helvetica-Bold")]
    else:
        style += [("FONTNAME", (0, 0), (0, -1), "Helvetica-Bold"), ("BACKGROUND", (0, 0), (0, -1), colors.HexColor("#f3f5f8"))]
    t.setStyle(TableStyle(style))
    return t


def pdf(name, story):
    path = os.path.join(OUT, name)
    def foot(c, d):
        c.setFont("Helvetica-Oblique", 7)
        c.setFillColor(colors.grey)
        c.drawString(0.75 * inch, 0.5 * inch, FOOT)
        c.drawRightString(7.75 * inch, 0.5 * inch, "Page %d" % d.page)
    SimpleDocTemplate(path, pagesize=LETTER, leftMargin=0.75 * inch, rightMargin=0.75 * inch, topMargin=0.7 * inch,
                      bottomMargin=0.8 * inch, title=name).build(story, onFirstPage=foot, onLaterPages=foot)


def h(t, s="Title"):
    return Paragraph(t, SS[s])


def p(t):
    return Paragraph(t, SS["BodyText"])


# ------------------------------------------------------------------ product spec sheets (PIM)
DRESS = {
    "file": "spec-sheet-NORDLYS-NL-D2041.pdf",
    "type": "PRODUCT_SPEC_DRESS",
    "values": {"id": "NL-D2041", "nameEn": "Fjord linen midi dress", "name": "Robe midi en lin Fjord", "brand": "NORDLYS",
               "composition": "100% linen", "care": "Machine wash cold, line dry", "price": "149.00", "currency": "EUR",
               "countryOfOrigin": "Portugal", "DRESS_LENGTH": "Midi", "SLEEVE": "Short sleeve", "NECKLINE": "V-neck",
               "PATTERN": "Plain", "WASH_TEMP": "30"},
}
KNIT = {
    "file": "spec-sheet-BRUME-BR-K318.pdf",
    "type": "PRODUCT_SPEC_KNIT",
    "values": {"id": "BR-K318", "nameEn": "Harbour merino crew sweater", "name": "Pull col rond Harbour en mérinos", "brand": "BRUME",
               "composition": "80% merino wool, 20% polyamide", "care": "Hand wash, dry flat", "price": "119.00", "currency": "EUR",
               "countryOfOrigin": "Italy", "KNIT_GAUGE": "12", "NECKLINE": "Crew neck", "SLEEVE": "Long sleeve"},
}


def spec_sheet(d, title_fr, description_en, description_fr, extra):
    v = d["values"]
    story = [h("%s - Product specification" % v["brand"].title()), p("<b>Fiche technique produit / Product spec sheet</b> - Season SS27"),
             Spacer(1, 8),
             grid([["Style number / Référence", v["id"]], ["Product name (EN)", v["nameEn"]], ["Nom du produit (FR)", v["name"]],
                   ["Brand / Marque", v["brand"].title()], ["Country of origin", v["countryOfOrigin"]],
                   ["Retail price", "%s %s" % (v["currency"], v["price"])]], [2.3 * inch, 4.4 * inch], head=False),
             Spacer(1, 12), h("Description", "Heading2"), p(description_en), p("<i>%s</i>" % description_fr),
             Spacer(1, 8), h("Materials and care / Matières et entretien", "Heading2"),
             grid([["Composition", v["composition"]], ["Care / Entretien", v["care"]]] + [[k, x] for k, x in extra],
                  [2.3 * inch, 4.4 * inch], head=False),
             Spacer(1, 12), h("Size chart (cm)", "Heading2"),
             grid([["Size", "XS", "S", "M", "L", "XL"], ["Chest", "84", "88", "92", "98", "104"], ["Length", "112", "114", "116", "118", "120"]],
                  [1.1 * inch] * 6),
             Spacer(1, 10), p("Approved for production by the %s technical team. Revision C." % v["brand"].title())]
    pdf(d["file"], story)


# ------------------------------------------------------------------ supplier setup form
SUPPLIER = {
    "file": "supplier-setup-Harborline-Textiles.pdf",
    "type": "SUPPLIER_SETUP",
    "values": {"legalName": "Harborline Textiles LLC", "dbaName": "Harborline", "entityType": "LLC", "taxId": "12-3456789",
               "registrationId": "0450012345", "formationDate": "2019-03-14", "street": "410 Pier Avenue, Suite 12", "city": "Bayonne",
               "state": "NJ", "postalCode": "07002", "country": "US", "contactName": "Dana Whitcombe",
               "contactEmail": "ap@harborline-textiles.example", "contactPhone": "(201) 555-0148", "paymentMethod": "EFT",
               "domestic": "true", "servicesInUs": "true"},
}


def supplier_form():
    v = SUPPLIER["values"]
    box = lambda on: "[X]" if on else "[ ]"
    story = [h("New Supplier Setup Form"), p("Quillmere Retail Group - Procurement Services. Return to vendor.setup@quillmere.example."),
             Spacer(1, 8), h("1. Company information", "Heading2"),
             grid([["Legal name", v["legalName"]], ["Doing business as", v["dbaName"]],
                   ["Entity type", "%s LLC   %s Corporation   %s Partnership   %s Sole proprietor" % (box(True), box(False), box(False), box(False))],
                   ["Federal tax ID (EIN)", v["taxId"]], ["State registration number", v["registrationId"]],
                   ["Date of formation", "March 14, 2019"]], [2.3 * inch, 4.4 * inch], head=False),
             Spacer(1, 8), h("2. Remit-to address", "Heading2"),
             grid([["Street", v["street"]], ["City / State / ZIP", "%s, %s %s" % (v["city"], v["state"], v["postalCode"])],
                   ["Country", "United States"]], [2.3 * inch, 4.4 * inch], head=False),
             Spacer(1, 8), h("3. Accounts receivable contact", "Heading2"),
             grid([["Name", v["contactName"]], ["Email", v["contactEmail"]], ["Phone", v["contactPhone"]]], [2.3 * inch, 4.4 * inch],
                  head=False),
             Spacer(1, 8), h("4. Payment and tax questions", "Heading2"),
             grid([["Preferred payment method", "%s Electronic funds transfer (ACH)   %s Paper check" % (box(True), box(False))],
                   ["Is your company based in the United States?", "%s Yes   %s No" % (box(True), box(False))],
                   ["Will you perform services in the United States?", "%s Yes   %s No" % (box(True), box(False))]],
                  [3.3 * inch, 3.4 * inch], head=False),
             Spacer(1, 8), p("Bank details are collected separately through the secure supplier portal; do not write them on this form."),
             Spacer(1, 14), p("Signed: Dana Whitcombe, Controller - November 30, 2026")]
    pdf(SUPPLIER["file"], story)


# ------------------------------------------------------------------ NDA
NDA = {
    "file": "nda-Quillmere-Brightwater.pdf",
    "type": "NDA",
    "values": {"title": "NDA - Quillmere Retail Group / Brightwater Supply Co.", "contractType": "NDA",
               "firstParty": "Quillmere Retail Group Inc.", "secondParty": "Brightwater Supply Co.", "effectiveDate": "2026-10-01",
               "termMonths": "24", "confidentialityYears": "3", "governingLaw": "State of New York", "mutual": "true",
               "signedBy": "Morgan Ellery; Priya Castellanos"},
}


def nda():
    v = NDA["values"]
    clauses = [
        ("Parties", "This Mutual Non-Disclosure Agreement (the \"Agreement\") is made effective as of October 1, 2026 (the \"Effective "
         "Date\") between Quillmere Retail Group Inc., a Delaware corporation, and Brightwater Supply Co., a New York corporation "
         "(each a \"Party\")."),
        ("Purpose", "The Parties wish to evaluate a possible supply relationship for private-label apparel and will exchange "
         "confidential information for that purpose only."),
        ("Mutual obligations", "Each Party may disclose and receive Confidential Information. The receiving Party shall protect it "
         "with at least reasonable care and use it only for the purpose above."),
        ("Term", "This Agreement remains in force for twenty-four (24) months from the Effective Date. The obligations of "
         "confidentiality survive for three (3) years after its expiry or termination."),
        ("Governing law", "This Agreement is governed by the laws of the State of New York, without regard to its conflict of laws "
         "rules."),
    ]
    story = [h("Mutual Non-Disclosure Agreement")]
    for i, (t, x) in enumerate(clauses, 1):
        story += [h("%d. %s" % (i, t), "Heading3"), p(x)]
    story += [Spacer(1, 20), grid([["Quillmere Retail Group Inc.", "Brightwater Supply Co."], ["By: Morgan Ellery", "By: Priya Castellanos"],
                                   ["Title: General Counsel", "Title: Chief Executive Officer"], ["Date: October 1, 2026", "Date: October 1, 2026"]],
                                  [3.35 * inch, 3.35 * inch])]
    pdf(NDA["file"], story)


# ------------------------------------------------------------------ quote
QUOTE = {
    "file": "quote-Q-2026-0412-Brightwater.pdf",
    "type": "QUOTE",
    "values": {"number": "Q-2026-0412", "customer": "Quillmere Retail Group Inc.", "issuedBy": "Brightwater Supply Co.",
               "quoteDate": "2026-12-02", "expiryDate": "2027-01-31", "currency": "USD", "total": "18772.50", "paymentTerms": "Net 45"},
    "lines": [["1", "Linen midi dress, private label, sizes XS-XL", "600", "21.50", "12900.00"],
              ["2", "Merino crew sweater, private label", "250", "19.80", "4950.00"],
              ["3", "Hang tags and care labels, printed", "850", "0.65", "552.50"],
              ["4", "Pre-production samples (set of 10)", "1", "370.00", "370.00"]],
}


def quote():
    v = QUOTE["values"]
    story = [h("Quotation"), p("<b>Brightwater Supply Co.</b> - 88 Mill Street, Troy, NY 12180 - sales@brightwater-supply.example"),
             Spacer(1, 8),
             grid([["Quote number", v["number"]], ["Prepared for", v["customer"]], ["Quote date", "December 2, 2026"],
                   ["Valid until", "January 31, 2027"], ["Currency", "US dollars (USD)"], ["Payment terms", v["paymentTerms"]]],
                  [2.0 * inch, 4.7 * inch], head=False),
             Spacer(1, 12),
             grid([["#", "Item", "Qty", "Unit price", "Amount"]] + QUOTE["lines"] + [["", "", "", "Total", "$18,772.50"]],
                  [0.4 * inch, 3.5 * inch, 0.7 * inch, 1.0 * inch, 1.1 * inch]),
             Spacer(1, 10), p("Prices exclude sales tax. Delivery FOB Troy, NY, eight weeks after order confirmation.")]
    pdf(QUOTE["file"], story)


# ------------------------------------------------------------------ a phone photo of a spec sheet (read from an image)
PHOTO = {"file": "spec-sheet-AURELE-AU-D0907-photo.jpg", "type": "PRODUCT_SPEC_DRESS",
         "values": {"id": "AU-D0907", "nameEn": "Soleil wrap dress", "brand": "AURELE", "composition": "100% viscose",
                    "price": "189.00", "currency": "EUR", "countryOfOrigin": "France", "DRESS_LENGTH": "Maxi", "NECKLINE": "Wrap"}}


def photo():
    random.seed(7)
    W, H = 1240, 1650
    img = Image.new("RGB", (W, H), (246, 243, 236))
    d = ImageDraw.Draw(img)
    try:
        big = ImageFont.truetype("DejaVuSans-Bold.ttf", 44)
        f = ImageFont.truetype("DejaVuSans.ttf", 30)
        small = ImageFont.truetype("DejaVuSans-Oblique.ttf", 20)
    except OSError:
        big = f = small = ImageFont.load_default()
    v = PHOTO["values"]
    y = 90
    d.text((90, y), "Maison Aurele - Fiche technique", fill=(25, 25, 25), font=big); y += 110
    rows = [("Reference", v["id"]), ("Product name", v["nameEn"]), ("Composition", v["composition"]),
            ("Origin", v["countryOfOrigin"]), ("Length", v["DRESS_LENGTH"]), ("Neckline", v["NECKLINE"] + " neckline"),
            ("Retail price", "EUR 189.00"), ("Care", "Dry clean only")]
    for k, x in rows:
        d.rectangle([90, y - 10, W - 90, y + 58], outline=(150, 150, 150), width=2)
        d.text((110, y), k, fill=(60, 60, 60), font=f)
        d.text((500, y), x, fill=(10, 10, 10), font=f)
        y += 72
    d.text((90, H - 90), FOOT, fill=(120, 120, 120), font=small)
    img = img.rotate(-2.2, resample=Image.BICUBIC, expand=False, fillcolor=(90, 84, 76))
    px = img.load()
    for _ in range(25000):  # sensor noise
        x, yy = random.randrange(W), random.randrange(H)
        c = px[x, yy]
        n = random.randint(-18, 18)
        px[x, yy] = tuple(max(0, min(255, ch + n)) for ch in c)
    img = img.filter(ImageFilter.GaussianBlur(0.8))
    img.save(os.path.join(OUT, PHOTO["file"]), quality=82)


def main():
    os.makedirs(OUT, exist_ok=True)
    spec_sheet(DRESS, "", "A relaxed midi dress cut from washed European linen, with a soft V-neck, short sleeves and side pockets.",
               "Robe midi décontractée en lin européen lavé, encolure en V, manches courtes et poches latérales.",
               [("Dress length", "Midi"), ("Sleeve", "Short sleeve"), ("Neckline", "V-neck"), ("Pattern", "Plain"),
                ("Max. wash temperature", "30 °C")])
    spec_sheet(KNIT, "", "A fine-gauge crew-neck sweater in soft merino, ribbed at the cuffs and hem.",
               "Pull col rond en mérinos fin, bords côtes aux poignets et à la taille.",
               [("Gauge", "12 gg"), ("Neckline", "Crew neck"), ("Sleeve", "Long sleeve")])
    supplier_form()
    nda()
    quote()
    photo()
    expected = {d["file"]: {"type": d["type"], "values": d["values"]} for d in (DRESS, KNIT, SUPPLIER, NDA, QUOTE, PHOTO)}
    expected[QUOTE["file"]]["lines"] = QUOTE["lines"]
    with open(os.path.join(OUT, "expected.json"), "w", encoding="utf-8") as f:
        json.dump(expected, f, ensure_ascii=False, indent=1)
    with open(os.path.join(OUT, "README.md"), "w", encoding="utf-8") as f:
        f.write("# Synthetic sample documents\n\nMade by `tools/make_samples.py`. Every company, person, address and number is invented; "
                "brands AURELE, BRUME and NORDLYS are the fictional brands of the PIM demo data. No customer or confidential "
                "document is used.\n\n`expected.json` holds the values each document should give, for the accuracy runs.\n\n"
                "| File | Document type |\n|---|---|\n" + "".join("| %s | %s |\n" % (k, x["type"]) for k, x in expected.items()))
    print("wrote", len(expected), "samples to", os.path.relpath(OUT))


if __name__ == "__main__":
    main()
