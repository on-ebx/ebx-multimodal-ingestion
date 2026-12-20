#!/usr/bin/env python3
"""Checks that every field and association a layout names exists in its table (run by build.sh)."""
import importlib.util, json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("bm", os.path.join(HERE, "build_model.py")); bm = importlib.util.module_from_spec(spec); spec.loader.exec_module(bm)
tables = {("MultimodalIngestion", t["name"]): {f["name"] for f in t["fields"]} for t in bm.TABLES}
tables.update({("MultimodalIngestionDemo", t["name"]): {f["name"] for f in t["fields"]} for t in bm.DEMO_TABLES})
D = os.path.join(HERE, "..", "src", "main", "resources", "com", "on", "ebx", "multimodalingestion", "layouts")
bad = []
def walk(node, names, where):
    if isinstance(node, dict):
        for k, v in node.items():
            if k in ("p", "a", "title", "field") and isinstance(v, str) and v.startswith("/") and not v.startswith("/root/"):
                if v[1:] not in names: bad.append("%s: %s" % (where, v))
            elif k in ("sub", "chips", "count", "fields") and isinstance(v, list):
                for x in v:
                    if isinstance(x, str) and x.startswith("/") and x[1:] not in names: bad.append("%s: %s" % (where, x))
                walk(v, names, where)
            else:
                walk(v, names, where)
    elif isinstance(node, list):
        for x in node: walk(x, names, where)
for f in sorted(os.listdir(D)):
    model, table = f.split(".")[:2]
    names = tables.get((model, table))
    if names is None: bad.append(f + ": no such table"); continue
    walk(json.load(open(os.path.join(D, f))), names, f)
print("\n".join(bad) if bad else "layouts: every field exists (%d files)" % len(os.listdir(D)))
sys.exit(1 if bad else 0)
