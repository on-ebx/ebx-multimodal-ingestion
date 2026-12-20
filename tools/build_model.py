#!/usr/bin/env python3
"""Generates src/main/webapp/WEB-INF/ebx/schemas/MultimodalIngestion.xsd, the data model of ebx-multimodal-ingestion.

The model is described below in a compact form (tables, fields, labels in English and French) and written out in the
same XSD layout as the other on-ebx accelerators. Run it after changing the description; do not edit the XSD by hand.
"""
import os
import sys
from xml.sax.saxutils import escape

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "src", "main", "webapp", "WEB-INF", "ebx", "schemas", "MultimodalIngestion.xsd")

FORM = "com.on.ebx.layout.runtime.ConfigurableForm"


def F(name, en, fr, kind="string", *, req=False, maxlen=None, default=None, desc=None, enum=None, ref=None, auto=False, hidden=False,
      readonly=False):
    return dict(name=name, en=en, fr=fr, kind=kind, req=req, maxlen=maxlen, default=default, desc=desc, enum=enum, ref=ref, auto=auto,
                hidden=hidden, readonly=readonly)


def A(name, en, fr, source):
    """An association: the records of another table whose foreign key points here."""
    return dict(name=name, en=en, fr=fr, kind="association", source=source)


STATUS_DOC = [("RECEIVED", "Received", "Reçu"), ("READING", "Reading", "Lecture en cours"), ("READY", "Ready for review", "Prêt à vérifier"),
              ("APPROVED", "Approved", "Approuvé"), ("REJECTED", "Rejected", "Rejeté"), ("FAILED", "Could not be read", "Illisible")]
DECISIONS = [("PENDING", "To check", "À vérifier"), ("ACCEPTED", "Accepted", "Accepté"), ("CORRECTED", "Corrected", "Corrigé"),
             ("REJECTED", "Rejected", "Rejeté")]
DATA_TYPES = [("TEXT", "Text", "Texte"), ("NUMBER", "Number", "Nombre"), ("INTEGER", "Whole number", "Nombre entier"),
              ("BOOLEAN", "Yes / No", "Oui / Non"), ("DATE", "Date", "Date"), ("OPTION", "One of a list", "Choix dans une liste")]

SETTINGS = [
    F("documentsConnection", "Documents connection", "Connexion de documents", maxlen=120, default="MultimodalIngestionDocuments",
      desc="The ebx-connectors connection of type documents that reads the files. It names the AI model in its own settings."),
    F("autoAcceptThreshold", "Confidence to pre-accept", "Confiance pour pré-accepter", "decimal", default="0.9",
      desc="A value the AI is at least this sure of starts as Accepted on the review page; the steward still approves the record."),
    F("maxFileMegabytes", "Largest file (MB)", "Fichier le plus grand (Mo)", "int", default="20"),
    F("keepDocuments", "Keep documents after approval", "Conserver les documents après approbation", "boolean", default="true"),
    F("businessUsersUpload", "Business users may upload", "Les utilisateurs métier peuvent déposer", "boolean", default="true",
      desc="On: business users and requesters upload documents and follow their own; only stewards approve. Note: the document reader of "
           "ebx-connectors is not yet hardened against hostile files (its release notes, known issue C3-01); turn off where uploaders are not trusted."),
    F("timeoutSeconds", "Time limit per document (seconds)", "Durée maximale par document (secondes)", "int", default="300"),
    F("readingMode", "How documents are read", "Comment les documents sont lus", default="AUTO",
      enum=[("AUTO", "With AI, without AI when AI is not available", "Avec l'IA, sans IA quand l'IA n'est pas disponible"),
            ("AI_ONLY", "With AI only", "Avec l'IA uniquement"),
            ("NO_AI", "Without AI", "Sans IA")],
      desc="With AI, an AI model reads the document. Without AI, the module reads form fields, tables and labelled lines itself "
           "(scans and photos need Tesseract on the server); every value it finds is left To check. With the first choice, a "
           "document is still read when the AI connection fails, and exact form fields the AI missed are added."),
]

TABLES = [
    dict(name="DocumentType", en="Document types", fr="Types de documents", key=["code"], label="${./name}",
         desc="What kind of document is read, which table it fills, and which fields the AI reads.",
         fields=[
             F("code", "Code", "Code", req=True, maxlen=60),
             F("name", "Name", "Nom", req=True, maxlen=120),
             F("description", "Description", "Description", "text"),
             F("targetKind", "Fills", "Remplit", req=True, default="TABLE",
               enum=[("PIM_PRODUCT", "A product of the PIM", "Un produit du PIM"), ("TABLE", "Any table", "N'importe quelle table")]),
             F("targetDataspace", "Dataspace", "Espace de données", req=True, maxlen=120),
             F("targetDataset", "Dataset", "Jeu de données", req=True, maxlen=120),
             F("targetTable", "Table", "Table", maxlen=250, desc="For example /root/Supplier. Leave empty for a PIM product (always /root/Product)."),
             F("pimFamily", "Product family", "Famille de produits", maxlen=120,
               desc="PIM only: the family whose attributes are read, with those of its parent families."),
             F("languages", "Languages", "Langues", maxlen=60, default="en-US,fr-FR",
               desc="Languages read for translatable fields, the first one first."),
             F("threshold", "Confidence to pre-accept", "Confiance pour pré-accepter", "decimal",
               desc="Leave empty to use the setting of the module."),
             F("active", "Active", "Actif", "boolean", default="true"),
             A("fields", "Fields read", "Champs lus", "/root/DocumentTypeField/type"),
             A("documents", "Documents", "Documents", "/root/Document/type"),
             A("accuracyRuns", "Accuracy runs", "Mesures de précision", "/root/AccuracyRun/type"),
         ]),
    dict(name="DocumentTypeField", en="Fields read", fr="Champs lus", key=["id"], label="${./label}",
         desc="One field the AI looks for in a document of this type.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("type", "Document type", "Type de document", req=True, ref="/root/DocumentType"),
             F("name", "Name for the AI", "Nom pour l'IA", req=True, maxlen=120,
               desc="Letters, digits and underscores; unique within the document type."),
             F("label", "Label", "Libellé", req=True, maxlen=200),
             F("hint", "Hint for the AI", "Indication pour l'IA", "text", desc="For example: net weight in kilograms, without the unit."),
             F("dataType", "Kind of value", "Type de valeur", req=True, default="TEXT", enum=DATA_TYPES),
             F("options", "Allowed values", "Valeurs autorisées", "text", desc="One per line: code=label. Only for One of a list."),
             F("unit", "Unit", "Unité", maxlen=40),
             F("translatable", "Read in each language", "Lu dans chaque langue", "boolean", default="false"),
             F("required", "Required", "Obligatoire", "boolean", default="false"),
             F("keyField", "Used to find an existing record", "Sert à retrouver un enregistrement", "boolean", default="false"),
             F("included", "Read", "Lu", "boolean", default="true"),
             F("target", "Where the value goes", "Où va la valeur", req=True, maxlen=300,
               desc="field:<path in the table>, or attribute:<attribute code> for a PIM attribute."),
             F("sortOrder", "Order", "Ordre", "int", default="0"),
         ]),
    dict(name="Document", en="Documents", fr="Documents", key=["id"], label="${./fileName}",
         desc="Each uploaded file, what was read from it, and where it went.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("type", "Document type", "Type de document", ref="/root/DocumentType",
               desc="Empty while the module works out which document type the file is."),
             F("typeDetected", "Type found by the module", "Type trouvé par le module", "boolean", default="false"),
             F("candidateTypes", "Types to choose from", "Types parmi lesquels choisir", maxlen=1000, hidden=True,
               desc="Codes of the document types the file may be (the types of the table it was uploaded from); empty: every active type."),
             F("fileName", "File", "Fichier", req=True, maxlen=250),
             F("format", "Format", "Format", maxlen=20),
             F("sizeBytes", "Size (bytes)", "Taille (octets)", "int"),
             F("pages", "Pages", "Pages", "int"),
             F("status", "Status", "Statut", req=True, default="RECEIVED", enum=STATUS_DOC),
             F("message", "Message", "Message", "text"),
             F("uploadedBy", "Uploaded by", "Déposé par", maxlen=120),
             F("uploadedOn", "Uploaded on", "Déposé le", "dateTime"),
             F("readOn", "Read on", "Lu le", "dateTime"),
             F("durationMs", "Reading time (ms)", "Durée de lecture (ms)", "int"),
             F("fromImage", "Read from an image", "Lu depuis une image", "boolean", default="false"),
             F("typeName", "Kind of document", "Nature du document", maxlen=120),
             F("valuesFound", "Values found", "Valeurs trouvées", "int"),
             F("valuesAsked", "Values looked for", "Valeurs recherchées", "int"),
             F("valuesToCheck", "Values to check", "Valeurs à vérifier", "int"),
             F("averageConfidence", "Average confidence (%)", "Confiance moyenne (%)", "int"),
             F("result", "Result", "Résultat", maxlen=400, desc="The record created or updated in the master."),
             F("storedFile", "Stored file", "Fichier conservé", maxlen=400, hidden=True),
             A("drafts", "Records proposed", "Enregistrements proposés", "/root/Draft/document"),
         ]),
    dict(name="Draft", en="Records proposed", fr="Enregistrements proposés", key=["id"], label="${./title}",
         desc="A record the document would create or update, waiting for approval.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("document", "Document", "Document", req=True, ref="/root/Document"),
             F("sortOrder", "Order", "Ordre", "int", default="1"),
             F("title", "Title", "Titre", maxlen=250),
             F("action", "Action", "Action", default="CREATE",
               enum=[("CREATE", "Create", "Créer"), ("UPDATE", "Update", "Mettre à jour")]),
             F("matchedRecord", "Existing record", "Enregistrement existant", maxlen=400),
             F("status", "Status", "Statut", default="OPEN",
               enum=[("OPEN", "To review", "À vérifier"), ("APPROVED", "Approved", "Approuvé"), ("REJECTED", "Rejected", "Rejeté")]),
             F("approvedBy", "Approved by", "Approuvé par", maxlen=120),
             F("approvedOn", "Approved on", "Approuvé le", "dateTime"),
             F("resultRecord", "Record in the master", "Enregistrement dans le référentiel", maxlen=400),
             A("values", "Values", "Valeurs", "/root/DraftValue/draft"),
         ]),
    dict(name="DraftValue", en="Values proposed", fr="Valeurs proposées", key=["id"], label="${./field} ${./language}",
         desc="One value read from a document, with how sure the AI is and the words it came from.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("draft", "Record proposed", "Enregistrement proposé", req=True, ref="/root/Draft"),
             F("field", "Field", "Champ", req=True, ref="/root/DocumentTypeField"),
             F("language", "Language", "Langue", maxlen=10),
             F("proposedValue", "Value read", "Valeur lue", "text"),
             F("confidence", "Confidence", "Confiance", "decimal"),
             F("page", "Page", "Page", "int"),
             F("quote", "Words in the document", "Mots du document", "text"),
             F("quoteVerified", "Words found in the document", "Mots retrouvés dans le document", "boolean"),
             F("decision", "Decision", "Décision", default="PENDING", enum=DECISIONS),
             F("finalValue", "Value to write", "Valeur à écrire", "text"),
             F("currentValue", "Value in the master today", "Valeur actuelle dans le référentiel", "text"),
             F("decidedBy", "Decided by", "Décidé par", maxlen=120),
             F("decidedOn", "Decided on", "Décidé le", "dateTime"),
         ]),
    dict(name="TestDocument", en="Test documents", fr="Documents de test", key=["id"], label="${./description}",
         desc="A document with the values it should give, used to measure accuracy.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("document", "Document", "Document", req=True, ref="/root/Document"),
             F("description", "Description", "Description", maxlen=250),
             F("expected", "Expected values", "Valeurs attendues", "text", desc="One per line: field name=value (field name_fr-FR=value for French)."),
             A("results", "Results", "Résultats", "/root/AccuracyResult/testDocument"),
         ]),
    dict(name="AccuracyRun", en="Accuracy runs", fr="Mesures de précision", key=["id"], label="${./model}",
         desc="One measurement of a document type on its test documents.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("type", "Document type", "Type de document", req=True, ref="/root/DocumentType"),
             F("model", "AI model", "Modèle d'IA", maxlen=80),
             F("startedOn", "Started on", "Commencée le", "dateTime"),
             F("status", "Status", "Statut", default="RUNNING",
               enum=[("RUNNING", "Running", "En cours"), ("DONE", "Done", "Terminée"), ("FAILED", "Failed", "Échouée")]),
             F("documents", "Documents", "Documents", "int"),
             F("fieldsRight", "Right", "Justes", "int"),
             F("fieldsWrong", "Wrong", "Fausses", "int"),
             F("fieldsMissed", "Missed", "Manquées", "int"),
             F("accuracy", "Accuracy (%)", "Précision (%)", "decimal"),
             F("durationMs", "Duration (ms)", "Durée (ms)", "int"),
             A("results", "Results", "Résultats", "/root/AccuracyResult/run"),
         ]),
    dict(name="AccuracyResult", en="Accuracy results", fr="Résultats de précision", key=["id"], label="${./fieldName}",
         desc="One field of one test document in an accuracy run.",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("run", "Accuracy run", "Mesure", req=True, ref="/root/AccuracyRun"),
             F("testDocument", "Test document", "Document de test", req=True, ref="/root/TestDocument"),
             F("fieldName", "Field", "Champ", maxlen=160),
             F("expected", "Expected", "Attendu", "text"),
             F("actual", "Read", "Lu", "text"),
             F("outcome", "Outcome", "Résultat",
               enum=[("RIGHT", "Right", "Juste"), ("WRONG", "Wrong", "Faux"), ("MISSED", "Missed", "Manqué"), ("EXTRA", "Not expected", "Non attendu")]),
             F("quote", "Words in the document", "Mots du document", "text"),
         ]),
]

XS_TYPES = {"int": "xs:int", "decimal": "xs:decimal", "boolean": "xs:boolean", "dateTime": "xs:dateTime", "text": "osd:text"}


class W:
    def __init__(self):
        self.lines = []

    def __call__(self, depth, text):
        self.lines.append("    " * depth + text)


def doc(w, d, en, fr, desc=None):
    w(d, "<xs:documentation xml:lang=\"en-US\">")
    w(d + 1, "<osd:label>" + escape(en) + "</osd:label>")
    if desc:
        w(d + 1, "<osd:description>" + escape(desc) + "</osd:description>")
    w(d, "</xs:documentation>")
    w(d, "<xs:documentation xml:lang=\"fr-FR\">")
    w(d + 1, "<osd:label>" + escape(fr) + "</osd:label>")
    w(d, "</xs:documentation>")


def field(w, d, f):
    if f["kind"] == "association":
        w(d, "<xs:element name=\"%s\" type=\"xs:string\" minOccurs=\"0\" maxOccurs=\"0\">" % f["name"])
        w(d + 1, "<xs:annotation>")
        doc(w, d + 2, f["en"], f["fr"])
        w(d + 2, "<xs:appinfo>")
        w(d + 3, "<osd:association>")
        w(d + 4, "<tableRefInverse>")
        w(d + 5, "<fieldToSource>" + f["source"] + "</fieldToSource>")
        w(d + 4, "</tableRefInverse>")
        w(d + 3, "</osd:association>")
        w(d + 3, "<osd:defaultView>")
        w(d + 4, "<hiddenInDataServices>true</hiddenInDataServices>")
        w(d + 3, "</osd:defaultView>")
        w(d + 2, "</xs:appinfo>")
        w(d + 1, "</xs:annotation>")
        w(d, "</xs:element>")
        return
    attrs = "name=\"%s\" minOccurs=\"%d\" maxOccurs=\"1\"" % (f["name"], 1 if f["req"] else 0)
    if f["default"] is not None:
        attrs += " default=\"%s\"" % escape(f["default"])
    simple = f["kind"] == "string" and (f["maxlen"] or f["enum"])
    if not simple:
        attrs += " type=\"%s\"" % XS_TYPES.get(f["kind"], "xs:string")
    w(d, "<xs:element %s>" % attrs)
    w(d + 1, "<xs:annotation>")
    doc(w, d + 2, f["en"], f["fr"], f["desc"])
    appinfo = f["ref"] or f["auto"] or f["hidden"]
    if appinfo:
        w(d + 2, "<xs:appinfo>")
        if f["ref"]:
            w(d + 3, "<osd:otherFacets>")
            w(d + 4, "<osd:tableRef>")
            w(d + 5, "<tablePath>" + f["ref"] + "</tablePath>")
            w(d + 4, "</osd:tableRef>")
            w(d + 3, "</osd:otherFacets>")
        if f["auto"]:
            w(d + 3, "<osd:autoIncrement/>")
        if f["hidden"]:
            w(d + 3, "<osd:defaultView>")
            w(d + 4, "<hidden>true</hidden>")
            w(d + 3, "</osd:defaultView>")
        w(d + 2, "</xs:appinfo>")
    w(d + 1, "</xs:annotation>")
    if simple:
        w(d + 1, "<xs:simpleType>")
        w(d + 2, "<xs:restriction base=\"xs:string\">")
        if f["enum"]:
            for code, en, fr in f["enum"]:
                w(d + 3, "<xs:enumeration value=\"%s\">" % code)
                # an enumeration label is the plain text of xs:documentation (osd:label is not read there: the UI shows blanks)
                w(d + 4, "<xs:annotation>")
                w(d + 5, "<xs:documentation xml:lang=\"en-US\">%s</xs:documentation>" % escape(en))
                w(d + 5, "<xs:documentation xml:lang=\"fr-FR\">%s</xs:documentation>" % escape(fr))
                w(d + 4, "</xs:annotation>")
                w(d + 3, "</xs:enumeration>")
        else:
            w(d + 3, "<xs:maxLength value=\"%d\"/>" % f["maxlen"])
        w(d + 2, "</xs:restriction>")
        w(d + 1, "</xs:simpleType>")
    w(d, "</xs:element>")


def check(tables):
    names = {t["name"] for t in tables}
    for t in tables:
        own = {f["name"] for f in t["fields"]}
        for k in t["key"]:
            assert k in own, (t["name"], k)
        for f in t["fields"]:
            if f.get("ref"):
                assert f["ref"].split("/")[-1] in names, f["ref"]
            if f["kind"] == "association":
                _, _, table, fld = f["source"].split("/")
                target = next(x for x in tables if x["name"] == table)
                ref = next(x for x in target["fields"] if x["name"] == fld)
                assert ref["ref"] == "/root/" + t["name"], (f["source"], ref["ref"])


def build_model(tables, settings, out_path, comment, extensions):
    check(tables)
    w = W()
    w(0, "<?xml version='1.0' encoding='UTF-8'?>")
    w(0, "<!--" + comment + " Generated by tools/build_model.py; do not edit by hand.-->")
    w(0, "<xs:schema xmlns:osd=\"urn:ebx-schemas:common_1.0\" xmlns:fmt=\"urn:ebx-schemas:format_1.0\" xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">")
    w(1, "<xs:import namespace=\"urn:ebx-schemas:common_1.0\" schemaLocation=\"http://schema.orchestranetworks.com/common_1.0.xsd\"/>")
    w(1, "<xs:annotation>")
    w(2, "<xs:appinfo>")
    w(3, "<osd:inheritance>")
    w(4, "<dataSetInheritance>none</dataSetInheritance>")
    w(3, "</osd:inheritance>")
    if extensions:
        w(3, "<osd:extensions class=\"%s\"/>" % extensions)
    w(2, "</xs:appinfo>")
    w(1, "</xs:annotation>")
    w(1, "<xs:element name=\"root\" osd:access=\"--\">")
    w(2, "<xs:complexType>")
    w(3, "<xs:sequence>")
    if settings:
        w(4, "<xs:element name=\"Settings\" minOccurs=\"1\" maxOccurs=\"1\">")
        w(5, "<xs:annotation>")
        doc(w, 6, "Settings", "Réglages", "How documents are read. The AI model and its key are set in the Documents connection of ebx-connectors, never here.")
        w(5, "</xs:annotation>")
        w(5, "<xs:complexType>")
        w(6, "<xs:sequence>")
        for f in settings:
            field(w, 7, f)
        w(6, "</xs:sequence>")
        w(5, "</xs:complexType>")
        w(4, "</xs:element>")
    for t in tables:
        w(4, "<xs:element name=\"%s\" minOccurs=\"0\" maxOccurs=\"unbounded\">" % t["name"])
        w(5, "<xs:annotation>")
        doc(w, 6, t["en"], t["fr"], t["desc"])
        w(6, "<xs:appinfo>")
        w(7, "<osd:table>")
        w(8, "<primaryKeys>" + " ".join("/" + k for k in t["key"]) + "</primaryKeys>")
        w(8, "<defaultLabel>" + t["label"] + "</defaultLabel>")
        w(8, "<recordForm osd:class=\"%s\"/>" % FORM)
        w(7, "</osd:table>")
        w(6, "</xs:appinfo>")
        w(5, "</xs:annotation>")
        w(5, "<xs:complexType>")
        w(6, "<xs:sequence>")
        for f in t["fields"]:
            field(w, 7, f)
        w(6, "</xs:sequence>")
        w(5, "</xs:complexType>")
        w(4, "</xs:element>")
    w(3, "</xs:sequence>")
    w(2, "</xs:complexType>")
    w(1, "</xs:element>")
    w(0, "</xs:schema>")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as out:
        out.write("\n".join(w.lines) + "\n")
    print("wrote", os.path.relpath(out_path), "(%d tables)" % len(tables))


DEMO_OUT = os.path.join(HERE, "..", "src", "main", "webapp", "WEB-INF", "ebx", "schemas", "MultimodalIngestionDemo.xsd")

COUNTRIES = [("US", "United States", "États-Unis"), ("CA", "Canada", "Canada"), ("GB", "United Kingdom", "Royaume-Uni"), ("FR", "France", "France"),
             ("DE", "Germany", "Allemagne"), ("IN", "India", "Inde"), ("OTHER", "Other", "Autre")]

DEMO_TABLES = [
    dict(name="Supplier", en="Suppliers", fr="Fournisseurs", key=["code"], label="${./legalName}",
         desc="Suppliers onboarded from their setup forms and registration notices (demo).",
         fields=[
             F("code", "Supplier code", "Code fournisseur", req=True, maxlen=40),
             F("legalName", "Legal name", "Raison sociale", req=True, maxlen=200),
             F("dbaName", "Doing business as", "Nom commercial", maxlen=200),
             F("entityType", "Kind of entity", "Forme juridique",
               enum=[("LLC", "Limited liability company", "Société à responsabilité limitée"), ("CORP", "Corporation", "Société par actions"),
                     ("PARTNERSHIP", "Partnership", "Société de personnes"), ("SOLE", "Sole proprietor", "Entreprise individuelle"), ("OTHER", "Other", "Autre")]),
             F("taxId", "Tax identification number", "Numéro d'identification fiscale", maxlen=40,
               desc="As written on the form (EIN, VAT, registration number)."),
             F("registrationId", "State registration number", "Numéro d'immatriculation", maxlen=40),
             F("formationDate", "Formed on", "Créée le", "date"),
             F("street", "Street", "Rue", maxlen=200),
             F("city", "City", "Ville", maxlen=100),
             F("state", "State or province", "État ou province", maxlen=60),
             F("postalCode", "Postal code", "Code postal", maxlen=20),
             F("country", "Country", "Pays", enum=COUNTRIES),
             F("contactName", "Billing contact", "Contact facturation", maxlen=120),
             F("contactEmail", "Contact email", "E-mail du contact", maxlen=200),
             F("contactPhone", "Contact phone", "Téléphone du contact", maxlen=40),
             F("paymentMethod", "Payment method", "Mode de paiement",
               enum=[("EFT", "Electronic funds transfer", "Virement électronique"), ("CHECK", "Check", "Chèque")]),
             F("domestic", "Based in the United States", "Basé aux États-Unis", "boolean"),
             F("servicesInUs", "Performs services in the United States", "Fournit des services aux États-Unis", "boolean"),
             F("status", "Status", "Statut", default="ONBOARDING",
               enum=[("ONBOARDING", "Onboarding", "En cours d'intégration"), ("ACTIVE", "Active", "Actif"), ("BLOCKED", "Blocked", "Bloqué")]),
         ]),
    dict(name="Contract", en="Contracts", fr="Contrats", key=["id"], label="${./title}",
         desc="Agreements read from signed documents: parties, dates and key terms (demo).",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("title", "Title", "Titre", req=True, maxlen=200),
             F("contractType", "Kind of agreement", "Type de contrat",
               enum=[("NDA", "Non-disclosure agreement", "Accord de confidentialité"), ("MSA", "Master services agreement", "Contrat-cadre de services"),
                     ("ORDER", "Order form", "Bon de commande"), ("OTHER", "Other", "Autre")]),
             F("firstParty", "First party", "Première partie", maxlen=200),
             F("secondParty", "Second party", "Seconde partie", maxlen=200),
             F("effectiveDate", "Effective on", "En vigueur le", "date"),
             F("termMonths", "Term (months)", "Durée (mois)", "int"),
             F("confidentialityYears", "Confidentiality lasts (years)", "Confidentialité (années)", "int"),
             F("governingLaw", "Governing law", "Droit applicable", maxlen=120),
             F("mutual", "Mutual", "Réciproque", "boolean"),
             F("signedBy", "Signed by", "Signé par", maxlen=200),
         ]),
    dict(name="Quote", en="Quotes", fr="Devis", key=["number"], label="${./number} ${./customer}",
         desc="Quotes read from supplier or sales documents (demo).",
         fields=[
             F("number", "Quote number", "Numéro de devis", req=True, maxlen=40),
             F("customer", "Customer", "Client", maxlen=200),
             F("issuedBy", "Issued by", "Émis par", maxlen=200),
             F("quoteDate", "Quote date", "Date du devis", "date"),
             F("expiryDate", "Valid until", "Valable jusqu'au", "date"),
             F("currency", "Currency", "Devise",
               enum=[("USD", "US dollar", "Dollar américain"), ("EUR", "Euro", "Euro"), ("GBP", "Pound sterling", "Livre sterling"), ("CAD", "Canadian dollar", "Dollar canadien")]),
             F("total", "Total", "Total", "decimal"),
             F("paymentTerms", "Payment terms", "Conditions de paiement", maxlen=120),
             A("lines", "Lines", "Lignes", "/root/QuoteLine/quote"),
         ]),
    dict(name="QuoteLine", en="Quote lines", fr="Lignes de devis", key=["id"], label="${./item}",
         desc="One line of a quote (demo).",
         fields=[
             F("id", "Identifier", "Identifiant", "int", req=True, auto=True),
             F("quote", "Quote", "Devis", req=True, ref="/root/Quote"),
             F("lineNumber", "Line", "Ligne", "int"),
             F("item", "Item", "Article", maxlen=200),
             F("quantity", "Quantity", "Quantité", "decimal"),
             F("unitPrice", "Unit price", "Prix unitaire", "decimal"),
             F("amount", "Amount", "Montant", "decimal"),
         ]),
]


if __name__ == "__main__":
    build_model(TABLES, SETTINGS, OUT, "MultimodalIngestion: data of the ebx-multimodal-ingestion module (com.on.ebx.multimodalingestion).", "com.on.ebx.multimodalingestion.IngestionAccess")
    build_model(DEMO_TABLES, None, DEMO_OUT, "MultimodalIngestionDemo: demo target tables of ebx-multimodal-ingestion (suppliers, contracts, quotes).", None)
    sys.exit(0)
