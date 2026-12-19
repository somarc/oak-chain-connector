#!/usr/bin/env python3
"""Lab assertions for the genesis console on an AEM 6.5 LTS lab instance.

usage: console-lab.py <aem-url> <package.zip> <fixtures-dir> [--error-log <crx-quickstart/logs/error.log>]
                      [--allow-4502]

fixtures-dir holds genesis-2.4.0.json and genesis-2.3.0.json (written by GenesisFixture.java with the
validator's own CanonicalGenesisContent) and do-it-live.jpeg.

With the mount served and its genesis listing its sections (2.4.0), the console's default page is checked against
that genesis, read through AEM, as the 2.4.0 fixture is.

Writes to the target instance: installs the package and imports both fixtures under
/content/oak-chain-fixtures. It never writes under /oak-chain. Refuses :4502 unless --allow-4502.
env: OAKCHAIN_AEM_AUTH=user:password (default admin:admin for a lab instance)
"""
import base64
import hashlib
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from html.parser import HTMLParser

CONSOLE = "/apps/oak-chain-connector/content/genesis.html"
FIXTURES = "/content/oak-chain-fixtures"
GENESIS = "/oak-chain/00/00/00/0x0000000000000000000000000000000000000000/content/genesis"
BUNDLE = "com.oakchain.connector.console"
IMAGE_SHA256 = "ed06f9cbf0fe878013ccb266170e6b3ba676933a6f065675cc0115c840bf1442"

args = sys.argv[1:]
if len(args) < 3:
    sys.exit(__doc__)
AEM, PACKAGE, FIXTURE_DIR = args[0].rstrip("/"), args[1], args[2]
ERROR_LOG = args[args.index("--error-log") + 1] if "--error-log" in args else None
if AEM.endswith(":4502") and "--allow-4502" not in args:
    sys.exit("refusing :4502 (the usual non-lab author); pass --allow-4502 to use it")
AUTH = os.environ.get("OAKCHAIN_AEM_AUTH", "admin:admin")
HEADERS = {"Authorization": "Basic " + base64.b64encode(AUTH.encode()).decode()}
results = []


def check(name, ok, detail=""):
    results.append(ok)
    print(f"{'PASS' if ok else 'FAIL'}  {name}" + (f"  ({detail})" if detail else ""), flush=True)


def get(path):
    request = urllib.request.Request(AEM + path, headers=HEADERS)
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()


def curl(*form, path):
    # credentials reach curl on stdin (-K -), never on its command line
    out = subprocess.run(["curl", "-s", "-K", "-", "-o", "/dev/null", "-w", "%{http_code}", *form, AEM + path],
                         input=f'user = "{AUTH}"\n', capture_output=True, text=True, check=True)
    return int(out.stdout)


def errors():
    if not ERROR_LOG:
        return 0
    with open(ERROR_LOG, encoding="utf-8", errors="replace") as log:
        return sum(1 for line in log if " *ERROR* " in line)


class Page(HTMLParser):
    """Collects what the console rendered: sections in order, seal, motto, image, alerts, notes."""

    def __init__(self, html):
        super().__init__()
        self.sections, self.headings, self.seal, self.alerts, self.notes = [], {}, {}, [], []
        self.motto, self.image, self.toc = None, None, []
        self.stack, self.capture, self.text, self.section, self.dt = [], None, [], None, None
        self.feed(html)

    VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"}

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        classes = (a.get("class") or "").split()
        if tag == "img" and any("oakchain-genesis-image" in c for _, cs in self.stack for c in cs):
            self.image = a.get("src")
        if tag in self.VOID:
            return
        self.stack.append((tag, classes))
        if tag == "section" and "oakchain-genesis-section" in classes:
            self.section = a["id"].removeprefix("oakchain-genesis-")
            self.sections.append(self.section)
        if tag == "a" and any("oakchain-genesis-toc" in c for _, cs in self.stack for c in cs):
            self.toc.append(a.get("href"))
        kind = ("motto" if "oakchain-genesis-motto" in classes
                else "note" if "oakchain-genesis-note" in classes
                else "alert" if tag == "coral-alert-header"
                else "heading" if "oakchain-genesis-heading" in classes and self.section and self.section not in self.headings
                else "dt" if tag == "dt" and self.in_seal()
                else "dd" if tag == "dd" and self.in_seal() else None)
        if kind and self.capture is None:
            self.capture, self.text = (kind, len(self.stack)), []

    def in_seal(self):
        return any("oakchain-genesis-seal" in c for _, cs in self.stack for c in cs)

    def handle_endtag(self, tag):
        if tag in self.VOID or all(t != tag for t, _ in self.stack):
            return
        while self.stack.pop()[0] != tag:
            pass
        if self.capture and len(self.stack) < self.capture[1]:
            kind, text = self.capture[0], " ".join("".join(self.text).split())
            if kind == "motto":
                self.motto = text
            elif kind == "note":
                self.notes.append(text)
            elif kind == "alert":
                self.alerts.append(text)
            elif kind == "heading":
                self.headings[self.section] = text
            elif kind == "dt":
                self.dt = text
            elif kind == "dd":
                self.seal[self.dt] = text
            self.capture = None

    def handle_data(self, data):
        if self.capture:
            self.text.append(data)


def console(suffix=""):
    status, body = get(CONSOLE + suffix)
    return status, Page(body.decode("utf-8", errors="replace"))


def check_sectioned(label, status, page, g, image):
    """A genesis that lists its sections (2.4.0) renders them in that order, with its seal and image."""
    check(f"{label}: HTTP 200, no alert", status == 200 and not page.alerts, page.alerts)
    check(f"{label}: motto", page.motto == g["message"], page.motto)
    check(f"{label}: sections in sections order", page.sections == g["sections"], page.sections)
    check(f"{label}: table of contents", page.toc == [f"#oakchain-genesis-{s}" for s in g["sections"]])
    check(f"{label}: section titles", all(page.headings.get(s, "").startswith(g[s].get("jcr:title", s))
                                          for s in g["sections"] if s in g), page.headings)
    check(f"{label}: seal", page.seal == {k: g[k] for k in ("version", "networkName", "integrityDigest",
                                                            "genesisValidator", "genesisDate")}, page.seal)
    check(f"{label}: no name-order note", not page.notes, page.notes)
    check(f"{label}: image", page.image == image, page.image)
    code, body = get(page.image or "/missing")
    check(f"{label}: image bytes", code == 200 and hashlib.sha256(body).hexdigest() == IMAGE_SHA256, f"HTTP {code}")


baseline = errors()
print(f"target {AEM}; ERROR lines in error.log before: {baseline}", flush=True)

status = curl("-F", f"file=@{PACKAGE}", "-F", "force=true", "-F", "install=true", path="/crx/packmgr/service.jsp")
check("package installed", status == 200, f"HTTP {status}")
deadline = time.time() + 120
state = None
while time.time() < deadline:
    code, body = get(f"/system/console/bundles/{BUNDLE}.json")
    state = json.loads(body)["data"][0]["state"] if code == 200 else None
    if state == "Active":
        break
    time.sleep(2)
check("console bundle active", state == "Active", state or "not installed")
# Sling Models and the dynamic class loader HTL compiles against pick the bundle up asynchronously;
# a render in that window fails to compile once and logs an ERROR.
time.sleep(5)

code, body = get("/mnt/overlay/cq/core/content/nav/tools.2.json")
nav = json.loads(body) if code == 200 else {}
item = nav.get("oak-chain", {}).get("genesis", {})
check("Tools nav entry", item.get("href") == CONSOLE and item.get("id") == "oak-chain-genesis",
      f"group {nav.get('oak-chain', {}).get('jcr:title')!r}, item {item.get('jcr:title')!r}")
check("stock Tools groups kept", all(group in nav for group in ("general", "operations", "security")))

mount_status, _ = get("/oak-chain.json")
status, page = console()
if mount_status == 404:
    check("mount absent: alert", status == 200 and page.alerts == ["The Oak Chain mount is not available"], page.alerts)
else:
    code, body = get(GENESIS + ".infinity.json")
    mounted = json.loads(body) if code == 200 else {}
    if "sections" in mounted:
        check_sectioned(f"mounted {mounted.get('version')}", status, page, mounted, f"{GENESIS}/do-it-live.jpeg")
    else:
        check("mount served: genesis renders", status == 200 and page.motto == "DO IT LIVE!", page.alerts)

code, _ = get(FIXTURES + ".json")
if code == 404:
    curl("-F", "jcr:primaryType=sling:Folder", path=FIXTURES)
for version in ("2.4.0", "2.3.0"):
    name = f"genesis-{version}"
    status = curl("-F", ":operation=import", "-F", ":contentType=json", "-F", f":name={name}",
                  "-F", ":replace=true", "-F", f":contentFile=@{FIXTURE_DIR}/{name}.json", path=FIXTURES)
    upload = curl("-F", f"do-it-live.jpeg=@{FIXTURE_DIR}/do-it-live.jpeg;type=image/jpeg", path=f"{FIXTURES}/{name}")
    check(f"fixture {version} imported", status in (200, 201) and upload in (200, 201), f"import {status}, image {upload}")

with open(f"{FIXTURE_DIR}/genesis-2.4.0.json", encoding="utf-8") as f:
    g240 = json.load(f)
status, page = console(f"{FIXTURES}/genesis-2.4.0")
check_sectioned("2.4.0", status, page, g240, f"{FIXTURES}/genesis-2.4.0/do-it-live.jpeg")

with open(f"{FIXTURE_DIR}/genesis-2.3.0.json", encoding="utf-8") as f:
    g230 = json.load(f)
children = sorted([k for k, v in g230.items() if isinstance(v, dict)] + ["do-it-live.jpeg"])
status, page = console(f"{FIXTURES}/genesis-2.3.0")
check("2.3.0: HTTP 200, no alert", status == 200 and not page.alerts, page.alerts)
check("2.3.0: no sections, so name order", "sections" not in g230 and page.sections == children, page.sections)
check("2.3.0: names stand in for missing titles",
      all(page.headings.get(k, "").startswith(v.get("jcr:title", k)) for k, v in g230.items() if isinstance(v, dict)),
      sorted(k for k, v in g230.items() if isinstance(v, dict) and "jcr:title" not in v))
check("2.3.0: name-order note", any("does not list its sections" in n for n in page.notes), page.notes)
check("2.3.0: seal", page.seal == {k: g230[k] for k in ("version", "chainId", "integrityDigest", "genesisValidator",
                                                        "genesisDate")}, page.seal)

status, page = console(f"{FIXTURES}/no-such-genesis")
check("missing genesis: alert", status == 200 and page.alerts == ["No genesis here"], page.alerts)

time.sleep(2)
check("no new ERROR lines", errors() == baseline, f"{errors() - baseline} new" if ERROR_LOG else "no --error-log given")
print(f"{sum(results)}/{len(results)} assertions pass")
sys.exit(0 if all(results) else 1)
