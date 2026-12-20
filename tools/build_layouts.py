#!/usr/bin/env python3
"""Generates the Layout Designer record forms and the documents explorer of ebx-multimodal-ingestion.

Output: src/main/resources/com/on/ebx/multimodalingestion/layouts/<Model>.<Table>.json and
MultimodalIngestion.Document.explorer.json. LayoutInstaller writes them into the Layout Designer's tables at start.
Raise REVISION when a layout changes so installed rows written by this module are replaced (rows renamed in the
Designer are kept).
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "src", "main", "resources", "com", "on", "ebx", "multimodalingestion", "layouts")
REVISION = 2
MODULE = "ebx-multimodal-ingestion"


def L(en, fr):
    return {"en-US": en, "fr-FR": fr}


def fields(*names, **wide):
    out = []
    for n in names:
        f = {"p": "/" + n}
        if n in wide.get("area", ()):
            f["w"] = "area"
            f["wide"] = True
        out.append(f)
    return out


def panel(id, title, names, ro=False, note=None, area=()):
    p = {"type": "panel", "id": id, "title": title, "fields": fields(*names, area=area)}
    if ro:
        p["ro"] = True
    if note:
        p["note"] = note
    return p


def hero(title, sub=(), chips=()):
    return {"type": "hero", "id": "hero", "title": "/" + title, "sub": ["/" + s for s in sub], "chips": ["/" + c for c in chips],
            "hideCreate": True}


def actions(id, title, items):
    return {"type": "actions", "id": id, "title": title, "hideCreate": True, "items": items}


def service(label, name, tone=None):
    i = {"label": label, "service": MODULE + "@" + name}
    if tone:
        i["tone"] = tone
    return i


def grid(id, title, assoc):
    return {"type": "grid", "id": id, "title": title, "a": "/" + assoc, "style": "native"}


def chart(id, title, assoc, by):
    return {"type": "chart", "id": id, "title": title, "a": "/" + assoc, "by": "/" + by, "measure": {"fn": "count"}, "shape": "donut",
            "hideCreate": True}


def row1(*blocks):
    return {"columns": 1, "blocks": [list(blocks)]}


def row2(left, right):
    """A wide left column (field panels) and a narrow right one (actions, chart, small panels)."""
    return {"columns": 2, "blocks": [left, right], "ratio": "21"}


HISTORY = {"id": "history", "label": L("History", "Historique"), "count": [],
           "rows": [row1({"type": "recordInfo", "id": "info", "style": "grid", "relative": True, "hideCreate": True})]}


def form(model, table, name, tabs):
    return {"format": "ebx-form-layout/1", "name": name, "model": "${model}", "table": "/root/" + table, "locales": ["en-US"],
            "tabs": tabs + [HISTORY], "x-revision": REVISION}


FORMS = {}

# ------------------------------------------------------------------ the module's own tables
FORMS[("MultimodalIngestion", "Document")] = form("MultimodalIngestion", "Document", "Documents", [
    {"id": "doc", "label": L("Document", "Document"), "count": ["/drafts"], "rows": [
        row1(hero("fileName", ("typeName", "uploadedBy", "uploadedOn"), ("status",))),
        row2([panel("read", L("What was read", "Ce qui a été lu"),
                    ["valuesFound", "valuesAsked", "valuesToCheck", "averageConfidence", "result", "message"], ro=True, area=("message",),
                    note=L("Open Review to check the values against the document, side by side, and approve them into the master.",
                           "Ouvrez Vérifier pour contrôler les valeurs face au document et les approuver dans le référentiel."))],
             [actions("next", L("Next step", "Étape suivante"), [
                 service(L("Review and approve", "Vérifier et approuver"), "Review", "accent"),
                 service(L("Upload more documents", "Déposer d'autres documents"), "Upload")]),
              panel("file", L("File", "Fichier"), ["type", "typeDetected", "format", "pages", "sizeBytes", "fromImage"], ro=True)]),
        row1(grid("drafts", L("Records proposed", "Enregistrements proposés"), "drafts")),
        row1(panel("timing", L("Reading", "Lecture"), ["id", "readOn", "durationMs"], ro=True)),
    ]}])

FORMS[("MultimodalIngestion", "Draft")] = form("MultimodalIngestion", "Draft", "Records proposed", [
    {"id": "draft", "label": L("Record proposed", "Enregistrement proposé"), "count": ["/values"], "rows": [
        row1(hero("title", ("document", "action"), ("status",))),
        row2([panel("target", L("In the master", "Dans le référentiel"), ["action", "matchedRecord", "resultRecord", "approvedBy", "approvedOn"],
                    ro=True)],
             [chart("decisions", L("Values by decision", "Valeurs par décision"), "values", "decision")]),
        row1(grid("values", L("Values read", "Valeurs lues"), "values")),
        row1(panel("meta", L("Details", "Détails"), ["id", "document", "sortOrder"], ro=True)),
    ]}])

FORMS[("MultimodalIngestion", "DraftValue")] = form("MultimodalIngestion", "DraftValue", "Values read", [
    {"id": "value", "label": L("Value read", "Valeur lue"), "count": [], "rows": [
        row1(hero("field", ("language", "confidence", "page"), ("decision",))),
        row2([panel("value", L("Value", "Valeur"), ["proposedValue", "finalValue", "currentValue", "decision"], area=("proposedValue", "finalValue"),
                    note=L("The value goes into the master only when it is accepted or corrected and its record is approved.",
                           "La valeur n'entre dans le référentiel qu'acceptée ou corrigée, une fois son enregistrement approuvé."))],
             [panel("evidence", L("Where it was found", "Où elle a été trouvée"), ["page", "quoteVerified", "confidence"], ro=True)]),
        row1(panel("quote", L("Words in the document", "Mots du document"), ["quote"], ro=True, area=("quote",))),
        row1(panel("who", L("Decision", "Décision"), ["decidedBy", "decidedOn", "draft", "id"], ro=True)),
    ]}])

FORMS[("MultimodalIngestion", "DocumentType")] = form("MultimodalIngestion", "DocumentType", "Document types", [
    {"id": "type", "label": L("Document type", "Type de document"), "count": ["/fields", "/documents"], "rows": [
        row1(hero("name", ("code", "targetKind", "targetDataset"), ("active",))),
        row2([panel("what", L("What it is", "Ce que c'est"), ["code", "name", "description", "active"], area=("description",)),
              panel("target", L("What it fills", "Ce qu'il remplit"), ["targetKind", "targetDataspace", "targetDataset", "targetTable", "pimFamily"],
                    note=L("A PIM product always goes to /root/Product with the attributes of its family and parent families.",
                           "Un produit du PIM va toujours dans /root/Product avec les attributs de sa famille et de ses parents."))],
             [actions("next", L("Next step", "Étape suivante"), [
                 service(L("Fill in the fields", "Remplir les champs"), "FillFields", "accent"),
                 service(L("Upload a document", "Déposer un document"), "Upload")]),
              panel("reading", L("Reading", "Lecture"), ["languages", "threshold"])]),
        row1(grid("fields", L("Fields read", "Champs lus"), "fields")),
    ]},
    {"id": "docs", "label": L("Documents", "Documents"), "count": ["/documents"], "rows": [
        row1(grid("documents", L("Documents of this type", "Documents de ce type"), "documents")),
        row1(grid("runs", L("Accuracy runs", "Mesures de précision"), "accuracyRuns")),
    ]}])

FORMS[("MultimodalIngestion", "DocumentTypeField")] = form("MultimodalIngestion", "DocumentTypeField", "Fields read", [
    {"id": "field", "label": L("Field read", "Champ lu"), "count": [], "rows": [
        row1(hero("label", ("type", "dataType", "target"), ("included",))),
        row2([panel("ai", L("What the AI looks for", "Ce que l'IA cherche"), ["label", "name", "hint", "dataType", "options", "unit"],
                    area=("hint", "options"))],
             [panel("use", L("How it is used", "Comment il sert"), ["included", "required", "keyField", "translatable", "sortOrder"])]),
        row1(panel("where", L("Where the value goes", "Où va la valeur"), ["target", "type", "id"],
                   note=L("field:<path> for a field of the table, attribute:<code> for a PIM attribute.",
                          "field:<chemin> pour un champ de la table, attribute:<code> pour un attribut du PIM."))),
    ]}])

FORMS[("MultimodalIngestion", "TestDocument")] = form("MultimodalIngestion", "TestDocument", "Test documents", [
    {"id": "test", "label": L("Test document", "Document de test"), "count": ["/results"], "rows": [
        row1(hero("document", ("description",))),
        row1(panel("expected", L("Expected values", "Valeurs attendues"), ["document", "description", "expected"], area=("description", "expected"),
                   note=L("One line per field: name=value. Only synthetic or approved test documents.",
                          "Une ligne par champ : nom=valeur. Uniquement des documents de test fictifs ou autorisés."))),
        row1(grid("results", L("Results", "Résultats"), "results")),
    ]}])

FORMS[("MultimodalIngestion", "AccuracyRun")] = form("MultimodalIngestion", "AccuracyRun", "Accuracy runs", [
    {"id": "run", "label": L("Accuracy run", "Mesure de précision"), "count": ["/results"], "rows": [
        row1(hero("type", ("model", "startedOn"), ("status",))),
        row2([panel("score", L("Score", "Score"), ["accuracy", "fieldsRight", "fieldsWrong", "fieldsMissed", "documents", "durationMs"], ro=True)],
             [chart("outcomes", L("Fields by outcome", "Champs par résultat"), "results", "outcome")]),
        row1(grid("results", L("Results by field", "Résultats par champ"), "results")),
    ]}])

FORMS[("MultimodalIngestion", "AccuracyResult")] = form("MultimodalIngestion", "AccuracyResult", "Accuracy results", [
    {"id": "result", "label": L("Result", "Résultat"), "count": [], "rows": [
        row1(hero("fieldName", ("run", "testDocument"), ("outcome",))),
        row1(panel("compare", L("Expected and read", "Attendu et lu"), ["expected", "actual", "outcome", "quote"], ro=True, area=("quote",))),
    ]}])

# ------------------------------------------------------------------ demo targets
FORMS[("MultimodalIngestionDemo", "Supplier")] = form("MultimodalIngestionDemo", "Supplier", "Suppliers", [
    {"id": "supplier", "label": L("Supplier", "Fournisseur"), "count": [], "rows": [
        row1(hero("legalName", ("dbaName", "taxId", "city"), ("status",))),
        row2([panel("identity", L("Identity", "Identité"), ["code", "legalName", "dbaName", "entityType", "taxId", "registrationId", "formationDate"]),
              panel("address", L("Address", "Adresse"), ["street", "city", "state", "postalCode", "country"])],
             [panel("contact", L("Billing contact", "Contact facturation"), ["contactName", "contactEmail", "contactPhone"]),
              panel("pay", L("Payment and status", "Paiement et statut"), ["paymentMethod", "domestic", "servicesInUs", "status"])]),
    ]}])

FORMS[("MultimodalIngestionDemo", "Contract")] = form("MultimodalIngestionDemo", "Contract", "Contracts", [
    {"id": "contract", "label": L("Contract", "Contrat"), "count": [], "rows": [
        row1(hero("title", ("contractType", "effectiveDate"), ("mutual",))),
        row2([panel("parties", L("Parties", "Parties"), ["title", "contractType", "firstParty", "secondParty", "signedBy"])],
             [panel("terms", L("Terms", "Conditions"), ["effectiveDate", "termMonths", "confidentialityYears", "governingLaw", "mutual"])]),
    ]}])

FORMS[("MultimodalIngestionDemo", "Quote")] = form("MultimodalIngestionDemo", "Quote", "Quotes", [
    {"id": "quote", "label": L("Quote", "Devis"), "count": ["/lines"], "rows": [
        row1(hero("number", ("customer", "quoteDate", "total"), ("currency",))),
        row2([panel("header", L("Quote", "Devis"), ["number", "customer", "issuedBy", "quoteDate", "expiryDate"])],
             [panel("money", L("Amount", "Montant"), ["currency", "total", "paymentTerms"])]),
        row1(grid("lines", L("Lines", "Lignes"), "lines")),
    ]}])

FORMS[("MultimodalIngestionDemo", "QuoteLine")] = form("MultimodalIngestionDemo", "QuoteLine", "Quote lines", [
    {"id": "line", "label": L("Quote line", "Ligne de devis"), "count": [], "rows": [
        row1(hero("item", ("quote", "lineNumber"))),
        row1(panel("line", L("Line", "Ligne"), ["quote", "lineNumber", "item", "quantity", "unitPrice", "amount"])),
    ]}])


# ------------------------------------------------------------------ the landing explorer
def flag(id, en, fr, tone, when):
    return {"id": id, "label": L(en, fr), "tone": tone, "when": when}


EXPLORER = {
    "x-revision": REVISION,
    "x-label": "Documents",
    "format": "ebx-layout-designer/explorer",
    "version": 1,
    "title": L("Documents", "Documents"),
    "openTo": [],
    "freshness": {"mode": "auto"},
    "variants": [{
        "id": "std",
        "name": L("Standard", "Standard"),
        "roles": [],
        "layout": {
            "search": {"fields": ["/fileName", "/typeName", "/uploadedBy", "/result"],
                       "placeholder": L("Find a document: file name, kind, who uploaded it, record created…",
                                        "Trouver un document : nom du fichier, nature, déposant, enregistrement créé…")},
            "header": {"links": [
                {"label": L("Upload documents", "Déposer des documents"), "service": MODULE + "@Upload"},
                {"label": L("Document types", "Types de documents"), "table": "/root/DocumentType"},
                {"label": L("Accuracy runs", "Mesures de précision"), "table": "/root/AccuracyRun"},
                {"label": L("All documents as a table", "Tous les documents en table"), "table": "/root/Document"},
            ]},
            "facets": [
                {"id": "state", "kind": "flags", "title": L("Where it stands", "Où il en est"), "open": True, "flags": [
                    flag("toReview", "Ready to review", "Prêt à vérifier", "accent", {"field": "/status", "in": ["READY"]}),
                    flag("toCheck", "Values to check", "Valeurs à vérifier", "warn",
                         {"all": [{"field": "/status", "in": ["READY"]}, {"field": "/valuesToCheck", "gt": 0}]}),
                    flag("reading", "Being read", "En lecture", "info", {"field": "/status", "in": ["RECEIVED", "READING"]}),
                    flag("failed", "Not read", "Non lu", "bad", {"field": "/status", "in": ["FAILED"]}),
                    flag("approved", "In the master", "Dans le référentiel", "ok", {"field": "/status", "in": ["APPROVED"]}),
                    flag("image", "Read from a scan or photo", "Lu depuis un scan ou une photo", "muted", {"field": "/fromImage", "in": ["true"]}),
                ]},
                {"id": "kind", "kind": "field", "field": "/typeName", "title": L("Kind of document", "Nature du document"), "widget": "checks",
                 "open": True},
                {"id": "status", "kind": "field", "field": "/status", "title": L("Status", "Statut"), "widget": "chips", "open": False},
                {"id": "who", "kind": "field", "field": "/uploadedBy", "title": L("Uploaded by", "Déposé par"), "widget": "checks", "open": False},
                {"id": "format", "kind": "field", "field": "/format", "title": L("File format", "Format du fichier"), "widget": "chips",
                 "open": False},
            ],
            "tiles": [
                {"id": "toReview", "label": L("Ready to review", "Prêts à vérifier"), "tone": "accent", "flag": "toReview"},
                {"id": "reading", "label": L("Being read", "En lecture"), "tone": "info", "flag": "reading"},
                {"id": "failed", "label": L("Not read", "Non lus"), "tone": "bad", "flag": "failed"},
                {"id": "approved", "label": L("In the master", "Dans le référentiel"), "tone": "ok", "flag": "approved"},
            ],
            "sorts": [
                {"field": "/uploadedOn", "dir": "desc", "label": L("Newest first", "Plus récents")},
                {"field": "/valuesToCheck", "dir": "desc", "label": L("Most to check", "Le plus à vérifier")},
                {"field": "/averageConfidence", "dir": "asc", "label": L("Least sure first", "Les moins sûrs d'abord")},
                {"field": "/fileName", "dir": "asc", "label": L("File name", "Nom du fichier")},
            ],
            "pageSize": 48,
            "card": {
                "layout": "vertical",
                "layouts": ["vertical", "compact"],
                "minWidth": 300,
                "edge": "pill",
                "title": "/fileName",
                "overline": [{"field": "/typeName", "widget": "text"}, {"field": "/format", "widget": "mono"}],
                "pill": {"field": "/status",
                         "colors": {"READY": "accent", "READING": "info", "RECEIVED": "info", "FAILED": "bad", "APPROVED": "ok",
                                    "REJECTED": "muted"},
                         "default": "muted"},
                "lines": [
                    {"field": "/result", "widget": "text", "options": {"nolabel": True}},
                    {"field": "/message", "widget": "text", "options": {"nolabel": True}},
                    {"field": "/uploadedBy", "widget": "text", "label": L("Uploaded by", "Déposé par")},
                    {"field": "/uploadedOn", "widget": "relative", "label": L("Uploaded", "Déposé")},
                ],
                "tags": [{"flags": "state", "widget": "flags"}],
                "kpis": [
                    {"field": "/valuesFound", "widget": "num", "label": L("Values found", "Valeurs trouvées")},
                    {"field": "/valuesToCheck", "widget": "num", "label": L("To check", "À vérifier")},
                    {"field": "/averageConfidence", "widget": "ring", "options": {"max": 100, "green": 90, "amber": 70},
                     "label": L("Confidence", "Confiance")},
                ],
                "actions": [
                    {"service": MODULE + "@Review", "label": L("Review", "Vérifier")},
                    {"action": "open"},
                ],
            },
        },
    }],
}


def main():
    os.makedirs(OUT, exist_ok=True)
    for (model, table), layout in FORMS.items():
        with open(os.path.join(OUT, "%s.%s.json" % (model, table)), "w", encoding="utf-8") as f:
            json.dump(layout, f, ensure_ascii=False, indent=1)
    with open(os.path.join(OUT, "MultimodalIngestion.Document.explorer.json"), "w", encoding="utf-8") as f:
        json.dump(EXPLORER, f, ensure_ascii=False, indent=1)
    print("wrote %d forms and 1 explorer to %s" % (len(FORMS), os.path.relpath(OUT)))


if __name__ == "__main__":
    main()
