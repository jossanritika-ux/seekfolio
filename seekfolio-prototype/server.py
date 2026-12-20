#!/usr/bin/env python3
"""Local server for the SeekFolio prototype.

Serves the files, forwards Hunter lookups (so the API key never reaches the browser), and reads
two Workday career sites that browsers cannot load directly.
Key: HUNTER_API_KEY in the environment, or a line HUNTER_API_KEY=... in ../.env (outside the served folder).
Run: python3 server.py   then open http://localhost:5173
"""
import http.server, json, os, re, sys, threading, time, urllib.error, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PORT = int(os.environ.get("PORT", 5173))
# Only the companies listed in live.js can be looked up.
DOMAINS = {"figma.com", "airbnb.com", "duolingo.com", "asana.com", "pinterest.com", "reddit.com",
           "linear.app", "ramp.com", "notion.so", "spotify.com", "salesforce.com", "expediagroup.com",
           "stripe.com", "databricks.com", "cloudflare.com", "discord.com", "instacart.com", "lyft.com", "dropbox.com", "gitlab.com", "coinbase.com", "anthropic.com", "datadoghq.com", "mongodb.com"}
CACHE = {}  # domain -> result, so reopening a job doesn't spend another search


def api_key():
    if os.environ.get("HUNTER_API_KEY"):
        return os.environ["HUNTER_API_KEY"].strip()
    env = ROOT.parent / ".env"
    if env.is_file():
        for line in env.read_text().splitlines():
            name, _, value = line.partition("=")
            if name.strip() == "HUNTER_API_KEY":
                return value.strip().strip("\"'")
    return ""


def hiring_team(domain):
    key = api_key()
    if not key:
        return 503, {"error": "no_key"}
    if domain in CACHE:
        return 200, CACHE[domain]
    query = urllib.parse.urlencode({"domain": domain, "department": "design,hr", "verification_status": "valid", "limit": 10})
    req = urllib.request.Request("https://api.hunter.io/v2/domain-search?" + query,
                                 headers={"X-API-KEY": key, "User-Agent": "prototype-client"})
    try:
        with urllib.request.urlopen(req, timeout=20) as res:
            data = json.load(res)["data"]
    except urllib.error.HTTPError as e:
        return 502, {"error": {401: "bad_key", 403: "rate_limit", 429: "quota"}.get(e.code, "hunter_error"), "status": e.code}
    except Exception:
        return 502, {"error": "unreachable"}
    people = []
    for p in data.get("emails", []):
        # Verified, personal addresses only.
        if (p.get("verification") or {}).get("status") != "valid" or p.get("type") != "personal":
            continue
        name = " ".join(x for x in (p.get("first_name"), p.get("last_name")) if x)
        people.append({"name": name, "email": p.get("value"), "position": p.get("position") or "",
                       "department": p.get("department") or "", "confidence": p.get("confidence"),
                       "checked": (p.get("verification") or {}).get("date"),
                       "sources": [s.get("uri") for s in p.get("sources", []) if str(s.get("uri", "")).startswith("https://")][:2]})
    CACHE[domain] = {"domain": domain, "people": people, "test": key == "test-api-key"}
    return 200, CACHE[domain]


# Public career sites on Workday: the same feed their own pages load. Not a documented API, so it may change.
WORKDAY = {"salesforce": ("salesforce.wd12", "salesforce", "External_Career_Site"),
           "expedia": ("expedia.wd108", "expedia", "search")}
WD_CACHE = {}  # company -> (time, jobs); keeps requests to the sites low
WD_LOCKS = {name: threading.Lock() for name in WORKDAY}
# (search words, title must match, result offsets)
WD_SEARCHES = (("product designer", r"design", (0, 20)),
               ("software engineer", r"software.*(engineer|developer)", (0,)),
               ("manager", r"\bmanager\b", (0,)))


def workday_call(url, body=None):
    req = urllib.request.Request(url, data=json.dumps(body).encode() if body else None,
                                 headers={"Content-Type": "application/json", "Accept": "application/json", "User-Agent": "prototype-client"})
    with urllib.request.urlopen(req, timeout=20) as res:
        return json.load(res)


def workday_jobs(company):
    with WD_LOCKS[company]:
        cached = WD_CACHE.get(company)
        if cached and time.time() - cached[0] < 3600:
            return 200, {"jobs": cached[1]}
        host, tenant, site = WORKDAY[company]
        base = f"https://{host}.myworkdayjobs.com/wday/cxs/{tenant}/{site}"
        try:
            paths = {}  # a dict keeps order and drops repeats
            for words, wanted, offsets in WD_SEARCHES:
                for offset in offsets:  # 20 results per page
                    page = workday_call(base + "/jobs", {"appliedFacets": {}, "limit": 20, "offset": offset, "searchText": words})
                    posts = page.get("jobPostings", [])
                    paths.update((p["externalPath"], 1) for p in posts if re.search(wanted, p.get("title", ""), re.I) and p.get("externalPath", "").startswith("/job/"))
                    if len(posts) < 20:
                        break
            with ThreadPoolExecutor(max_workers=3) as pool:
                details = list(pool.map(lambda p: _safe(base + p), paths))
        except Exception:
            return 502, {"error": "unreachable"}
        keys = ("title", "jobDescription", "location", "additionalLocations", "startDate", "jobReqId", "externalUrl", "timeType")
        jobs = []
        for d in filter(None, details):
            info = d.get("jobPostingInfo", {})
            job = {k: info.get(k) for k in keys}
            job["country"] = (info.get("country") or {}).get("descriptor")
            jobs.append(job)
        WD_CACHE[company] = (time.time(), jobs)
        return 200, {"jobs": jobs}


def _safe(url):
    try:
        return workday_call(url)
    except Exception:
        return None


class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=str(ROOT), **kw)

    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()

    def reply(self, status, body):
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        host = (self.headers.get("Host") or "").rsplit(":", 1)[0]
        if host not in ("localhost", "127.0.0.1"):
            return self.send_error(403)
        url = urllib.parse.urlparse(self.path)
        if any(part.startswith(".") for part in urllib.parse.unquote(url.path).split("/")):
            return self.send_error(404)
        if url.path == "/api/hunter":
            # The custom header stops other websites from spending your searches.
            if self.headers.get("X-SeekFolio") != "1":
                return self.send_error(403)
            domain = urllib.parse.parse_qs(url.query).get("domain", [""])[0]
            if domain not in DOMAINS:
                return self.reply(400, {"error": "unknown_domain"})
            return self.reply(*hiring_team(domain))
        if url.path == "/api/workday":
            company = urllib.parse.parse_qs(url.query).get("company", [""])[0]
            if self.headers.get("X-SeekFolio") != "1" or company not in WORKDAY:
                return self.send_error(403)
            return self.reply(*workday_jobs(company))
        super().do_GET()


if __name__ == "__main__":
    print(f"SeekFolio on http://localhost:{PORT} · Hunter key {'found' if api_key() else 'not set'}", file=sys.stderr)
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
