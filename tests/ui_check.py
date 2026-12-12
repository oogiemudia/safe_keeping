#!/usr/bin/env python3
"""Opens web/app.html in a headless phone-sized browser with a pretend phone app (window.SafeApp) and a pretend
Claude, walks every screen, files a document, and checks hostile text in records never runs.
Screenshots go to tests/shots/. Every name and figure here is made up.
Run: python3 tests/ui_check.py"""
import base64, functools, http.server, io, json, os, sys, threading
from pathlib import Path
from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent.parent
SHOTS = ROOT / "tests" / "shots"
SHOTS.mkdir(exist_ok=True)

def page_jpeg(lines):
    im = Image.new("RGB", (900, 1200), "white")
    d = ImageDraw.Draw(im)
    d.rectangle([40, 40, 860, 140], outline="#333", width=3)
    for i, t in enumerate(lines):
        d.text((60, 70 + i * 60), t, fill="#111")
    b = io.BytesIO(); im.save(b, "JPEG", quality=70)
    return base64.b64encode(b.getvalue()).decode()

IMG = page_jpeg(["ACME LTD  PAYSLIP", "Pay date 30/11/2026", "Gross 2,500.00  Net 2,010.50", "Tax code 1257L"])
HOSTILE = '<img src=x onerror="window.__pwned=1">'
FIX = ROOT / "tests" / "fixtures"
LONG = base64.b64encode((FIX / "statement-200.pdf").read_bytes()).decode()
SCAN = base64.b64encode((FIX / "scan-30.pdf").read_bytes()).decode()
LONG_FID, SCAN_FID = "%032x" % 2001, "%032x" % 2002

def doc(i, **o):
    d = {"id": "d%d" % i, "files": [{"fid": "%032x" % i, "mime": "application/pdf", "pages": 2, "size": 120000}], "notes": [], "added": 1764547200000 + i}
    d.update(o); return d

def household():
    docs, n = [], 0
    for dt in ["2026-09-30", "2026-10-30", "2026-11-30"]:
        n += 1; docs.append(doc(n, kind="payslip", title="Payslip Acme Ltd " + dt[:7], date=dt, issuer="Acme Ltd", pay={"employer": "Acme Ltd", "payDate": dt, "freq": "monthly", "gross": 2500, "net": 2010.5, "taxCode": "1257L"}))
    for dt in ["2026-11-03", "2026-11-10", "2026-11-17", "2026-11-24", "2026-12-01", "2026-12-08"]:
        n += 1; docs.append(doc(n, kind="payslip", title="Payslip Night Guard " + dt, date=dt, issuer="Night Guard", pay={"employer": "Night Guard", "payDate": dt, "freq": "weekly", "gross": 150, "taxCode": "BR"}))
    for f, t in [("2026-09-16", "2026-10-15"), ("2026-11-16", "2026-12-10")]:
        n += 1; docs.append(doc(n, kind="statement", title="Barclays statement " + t[:7], date=t, **{"from": f}, to=t, acct={"bank": "Barclays", "type": "current", "last4": "1111", "main": True, "salary": []},
                                notes=[{"level": "amber", "text": "Clearpay payment £45", "date": "2026-11-20", "amount": 45}]))
    n += 1; docs.append(doc(n, kind="passport", title="Passport", expires="2027-02-20", files=[{"fid": "%032x" % n, "mime": "image/jpeg", "pages": 1, "size": 90000}]))
    n += 1; docs.append(doc(n, kind="insurance", title="Car insurance", about="car", issuer="Brightside", expires="2027-01-05"))
    n += 1; docs.append(doc(n, kind="savings", title="LISA statement Nov 2026", date="2026-11-30", **{"from": "2026-11-01"}, to="2026-11-30", acct={"bank": "Moneybox", "type": "lisa", "last4": "", "salary": []}))
    n += 1; docs.append(doc(n, kind="english", title="Ecctis statement", date="2024-03-01"))
    n += 1; docs.append(doc(n, kind="evisa", title="eVisa dependant", expires="2027-08-01"))
    n += 1; docs.append(doc(n, kind="other", title=HOSTILE, issuer=HOSTILE, summary=HOSTILE, memo=HOSTILE, notes=[{"level": "red", "text": HOSTILE}]))
    visa = {"current": {"type": "dependant", "expires": "2027-08-01", "since": "2024-06-01"},
            "job": {"cosDate": "2027-01-10", "soc": "2312", "scale": "unqualified", "salary": 26500, "sponsor": HOSTILE, "sponsorChecked": "2027-01-05", "cosRef": HOSTILE},
            "english": {"how": "ecctis"}, "family": {}, "trips": [{"id": "t1", "out": "2025-12-20", "back": "2026-01-10", "where": HOSTILE}],
            "answers": {"history": "no", "crime": "no", "nhs": "no"}}
    return {"v": 1, "docs": docs, "visa": visa, "jobs": [{"id": "j1", "title": HOSTILE, "due": "2026-12-01", "every": ""}], "done": {}, "mute": {}, "pending": [], "backupAt": 0,
            "settings": {"remindTime": "19:00", "applyFrom": "2027-06", "people": [{"id": "me", "name": "Sam", "mortgage": True}, {"id": "p2", "name": HOSTILE, "mortgage": False}]}}

MOCK = r"""
(() => {
  const q = [], log = [];
  let index = %INDEX%;
  const files = new Set();
  const un = b => { const t = atob(b), a = new Uint8Array(t.length); for (let i = 0; i < t.length; i++) a[i] = t.charCodeAt(i); return a; };
  const BYTES = {"%LONGFID%": un("%LONG%"), "%SCANFID%": un("%SCAN%")}, COUNT = {"%LONGFID%": 200, "%SCANFID%": 30};
  window.__ai = [];
  window.__calls = log;
  const push = e => q.push(e);
  window.__push = push;
  window.SafeApp = {
    platform: () => "android 15 (API 35)", version: () => "1.0.0", versionCode: () => 1,
    poll: () => { const a = q.splice(0, 20); return JSON.stringify(a); },
    mode: () => "cloud", online: () => true, log: () => "12 Dec 09:00  Reminder sent", claudeBarShown: () => false,
    lockState: () => JSON.stringify({locked: false, secure: true, after: 60}),
    vaultState: () => JSON.stringify({ok: true}),
    loadIndex: () => index ? JSON.stringify(index) : null,
    saveIndex: s => { index = JSON.parse(s); log.push("saveIndex"); return true; },
    listFiles: () => JSON.stringify([]),
    setReminders: s => { window.__rem = JSON.parse(s); },
    notificationsAllowed: () => true, updateState: () => JSON.stringify({status: "Up to date (version 1.0.0)", allowed: true, quiet: true}),
    offlineVersion: () => "x", linkPut: s => { window.__link = JSON.parse(s); return true; },
    pages: (req, fids, maxPx, maxPages) => window.SafeApp.pagesFrom(req, fids, maxPx, maxPages, 0),
    pagesFrom: (req, fids, maxPx, maxPages, from) => { const f = JSON.parse(fids)[0], total = COUNT[f] || 2, k = Math.max(0, Math.min(maxPages, 20, total - from));
      log.push("pages " + f.slice(-4) + " " + from + "+" + k);
      setTimeout(() => push({t: "pages", req, images: Array.from({length: k}, (_, i) => ({b64: "%IMG%", w: 900, h: 1200, page: from + i})), total, from, errors: []}), 30); return true; },
    dataOpen: (req, fid) => { const b = BYTES[fid]; setTimeout(() => push(b ? {t: "data", req, h: "h" + fid, size: b.length, mime: "application/pdf"} : {t: "data", req, error: "Couldn't open that document"}), 20); return true; },
    dataRead: (h, off, len) => { const b = BYTES[h.slice(1)]; if (!b) return null; let t = ""; const e = Math.min(b.length, off + len); for (let i = off; i < e; i++) t += String.fromCharCode(b[i]); return btoa(t); },
    dataClose: h => true, keepAwake: on => { log.push("keepAwake " + on); return true; },
    addCamera: () => { log.push("addCamera"); return true; }, addPick: () => { log.push("addPick"); return true; },
    deleteFiles: s => { log.push("deleteFiles " + s); return JSON.parse(s).length; },
    shareFiles: (f, t, x) => { window.__shared = {files: JSON.parse(f), title: t, text: x}; return true; },
    saveFiles: f => { const n = JSON.parse(f).length; window.__savedFiles = JSON.parse(f); setTimeout(() => push({t: "saved", ok: true, n, uris: JSON.parse(f).map((x, i) => "content://media/external/downloads/" + (100 + i)), message: "Saved " + n}), 30); return true; },
    saveBundle: (f, folder) => { window.__bundle = {files: JSON.parse(f), folder}; const n = JSON.parse(f).length; setTimeout(() => push({t: "saved", ok: true, n, uris: JSON.parse(f).map((x, i) => "content://media/external/downloads/" + (200 + i)), message: "Saved " + n}), 30); return true; },
    deleteSaved: u => { window.__deleted = JSON.parse(u); return JSON.parse(u).length; },
    openFile: (fid, name) => { window.__opened = {fid, name}; return true; },
    backupMake: p => { log.push("backupMake"); setTimeout(() => push({t: "backup", ok: true, message: "Backed up 12 documents"}), 30); return true; },
    restorePick: () => true, restoreRun: () => true, wipe: () => true, copy: () => true, openUrl: () => true, setLockAfter: () => true, lockNow: () => true, unlock: () => true,
    prefGet: () => null, prefSet: () => {}, testReminder: () => "Sent a test reminder"
  };
  const LIMITS = {maxPromptBytes: 262144, images: {maxCount: 4, maxInputBytes: 20000000, mediaTypes: ["image/jpeg", "image/png"]}};
  const wait = ms => new Promise(r => setTimeout(r, ms));
  window.claude = {use: async name => name === "sample" ? Object.assign(async (input, opts) => {
      const imgs = (opts && opts.images || []).length, bytes = new TextEncoder().encode(input).length;
      const kind = /senior caseworker/.test(input) ? "review" : /You're reading part/.test(input) ? "part" : /NOTES FROM CONSECUTIVE/.test(input) ? "merge" : /NOTES FROM READING EVERY PAGE/.test(input) ? "final" : "single";
      const me = {kind, imgs, bytes, part: (/part (\d+) of (\d+)/.exec(input) || [])[1] || null, input};
      window.__ai.push(me);
      if (imgs > LIMITS.images.maxCount) throw {code: "image_rejected", message: "too many images: at most " + LIMITS.images.maxCount};
      if (bytes > LIMITS.maxPromptBytes) throw {code: "prompt_too_large", message: "too large"};
      await wait(40);
      if (opts && opts.signal && opts.signal.aborted) throw {code: "cancelled"};
      if (kind === "part" && window.__failPart && window.__failPart === Number((/part (\d+) of/.exec(input) || [])[1])) { window.__failPart = 0; throw {code: "rate_limited", message: "slow down"}; }
      if (kind === "review") { window.__review = {input, imgs, tier: opts && opts.modelTier};
        return {text: JSON.stringify({decision: "request", headline: "Evidence of the sponsor's details is needed before a decision. " + "%HOST%", confidence: "medium",
          findings: [{area: "validity", requirement: "Certificate of sponsorship", outcome: "needs evidence", reason: "Not yet assigned."}, {area: "eligibility", requirement: "English", outcome: "met", reason: "Ecctis statement seen."}],
          requests: ["The certificate of sponsorship reference once assigned"], documentIssues: [{document: "Passport", issue: "Number 123456789 partly obscured", level: "amber"}]})}; }
      if (kind === "part") { const pg = (/pages ([0-9–, ]+)\./.exec(input) || [])[1]; me.ok = true;
        return {text: JSON.stringify({looksLike: "bank statement", title: "Northern Bank statement", issuer: "Northern Bank", person: "Sam", dates: {from: "2026-01-01", to: "2026-12-31"},
          facts: ["Salary from Acme Ltd £2,010.50 (pages " + pg + ")", "Account 12345678 mentioned"], statement: {bank: "Northern Bank", accountType: "current", last4: "1111", salaryIn: [{from: "Acme Ltd", amount: 2010.5, date: "2026-03-28"}]},
          notes: [{level: "amber", text: "Clearpay payments", page: 3}], issues: [], inEnglish: true})}; }
      if (kind === "merge") return {text: JSON.stringify({looksLike: "bank statement", facts: ["merged"]})};
      if (kind === "final") return {text: JSON.stringify({kind: "statement", title: "Northern Bank statements Jan-Dec 2026", issuer: "Northern Bank", person: "Sam", from: "2026-01-01", to: "2026-12-31", date: "2026-12-31",
          statement: {bank: "Northern Bank", accountType: "current", last4: "1111", opening: 1204.5, closing: 980.1, salaryIn: [{from: "Acme Ltd", amount: 2010.5, date: "2026-03-28"}]},
          notes: [{level: "amber", text: "Clearpay payments most months"}, {level: "green", text: "Salary from Acme Ltd paid in every month"}],
          issues: [{level: "amber", text: "Page 57 is faint", page: 57}], inEnglish: true, digest: "Northern Bank current account ending 1111 for Sam, January to December 2026.\nSalary from Acme Ltd £2,010.50 each month.\nAccount number 12345678 " + "%HOST%", summary: "A year of bank statements"})};
      window.__prompt = input; window.__imgs = imgs;
      return {text: JSON.stringify({kind: "payslip", title: "Payslip Acme Ltd December 2026", issuer: "Acme Ltd", person: "Sam", date: "2026-12-31",
        payslip: {employer: "Acme Ltd", payDate: "2026-12-31", frequency: "monthly", gross: 2500, net: 2010.5, taxCode: "1257L"}, digest: "Payslip from Acme Ltd, December 2026. Gross £2,500, net £2,010.50, tax code 1257L.",
        notes: [{level: "green", text: "Normal tax code"}, {level: "amber", text: "Account 12345678 mentioned " + "%HOST%"}], summary: "December payslip"})};
    }, {limits: async () => LIMITS}) : null};
})();
"""

class Quiet(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *a): pass

def main():
    errors, fails = [], []
    def check(c, what):
        if not c: fails.append(what); print("FAIL:", what)
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(Quiet, directory=str(ROOT / "web")))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    html = "http://127.0.0.1:%d/app.html" % srv.server_address[1]
    mock = (MOCK.replace("%INDEX%", json.dumps(household())).replace("%IMG%", IMG).replace("%HOST%", HOSTILE.replace('"', '\\"'))
            .replace("%LONGFID%", LONG_FID).replace("%SCANFID%", SCAN_FID).replace("%LONG%", LONG).replace("%SCAN%", SCAN))
    with sync_playwright() as p:
        b = p.chromium.launch()
        for theme in ["light", "dark"]:
            ctx = b.new_context(viewport={"width": 390, "height": 844}, device_scale_factor=2, color_scheme=theme)
            pg = ctx.new_page()
            pg.on("pageerror", lambda e: errors.append(str(e)) if "Fetch API cannot load file" not in str(e) else None)
            pg.on("console", lambda m: errors.append(m.text) if m.type == "error" and "fonts.g" not in m.text and "ERR_" not in m.text and "Fetch API cannot load file" not in m.text else None)
            pg.add_init_script(mock)
            pg.goto(html + "#home")
            pg.wait_for_timeout(1600)
            shot = lambda name: pg.screenshot(path=str(SHOTS / f"{name}-{theme}.png"), full_page=True)
            shot("1-home")
            check(pg.locator("text=Mortgage pack").first.is_visible(), "home shows the pack")
            check(pg.evaluate("!!window.__rem && window.__rem.items.length > 0"), "reminders sent to the phone")
            check(pg.evaluate("!!window.__link && window.__link.kind === 'safe-keeping'"), "link summary sent")
            pg.goto(html + "#docs"); pg.wait_for_timeout(300); shot("2-docs")
            pg.locator("button.doc").first.click(); pg.wait_for_timeout(500); shot("3-doc")
            check(pg.locator(".pages img").count() >= 1, "document pages shown")
            pg.locator("[data-act=share]").click(); pg.wait_for_timeout(100)
            check(pg.evaluate("window.__shared && window.__shared.files.length === 1 && /\\.pdf$/.test(window.__shared.files[0].name)"), "share hands the phone the file with a name")
            pg.goto(html + "#pack"); pg.wait_for_timeout(300); shot("4-pack")
            check(pg.locator("text=Before a lender sees it").is_visible(), "lender checks shown")
            pg.goto(html + "#visa"); pg.wait_for_timeout(400); shot("5b-visa")
            check(pg.locator("text=Visa & settlement").first.is_visible(), "visa screen opens")
            check(pg.locator(".tag.ok", has_text="Go").count() >= 5, "switch checks show Go")
            check(pg.locator(".decision").count() == 1 and pg.locator(".decision .tag").first.inner_text() in ["Can't decide yet", "Grant expected", "Refusal expected", "Invalid", "Too early"], "a decision is shown")
            check(pg.locator("text=Application bundle").is_visible(), "the bundle is shown")
            pg.locator("[data-stage=ilr]").click(); pg.wait_for_timeout(300); shot("5c-ilr")
            check(pg.locator("text=Add the date your Skilled Worker visa started").first.is_visible(), "ILR asks for the Skilled Worker start date")
            pg.goto(html + "#dates"); pg.wait_for_timeout(300); shot("5-dates")
            pg.goto(html + "#settings"); pg.wait_for_timeout(300); shot("6-settings")
            if theme == "light":
                # file a new document: the phone hands over a picked PDF, Claude reads it, it's saved
                pg.goto(html + "#home"); pg.wait_for_timeout(200)
                pg.evaluate("window.__push({t:'incoming', from:'pick', items:[{fid:'%032x', mime:'application/pdf', name:'payslip-dec.pdf', pages:1, size:50000}]})" % 999)
                pg.wait_for_timeout(600); shot("7-new")
                check("#new" in pg.url, "incoming file opens the filing screen")
                pg.locator("[data-act=read]").click(); pg.wait_for_timeout(800); shot("8-read")
                check(pg.evaluate("window.__imgs") == 1, "Claude got the page's picture")
                check("PRIVACY" in pg.evaluate("window.__prompt"), "prompt carries the privacy rule")
                check(pg.locator("#fTitle").input_value() == "Payslip Acme Ltd December 2026", "Claude's reading fills the form")
                check("12345678" not in pg.content(), "long numbers from Claude are scrubbed")
                pg.locator("[data-act=file]").click(); pg.wait_for_timeout(600); shot("9-filed")
                check(pg.evaluate("window.__calls.includes('saveIndex')"), "the record is saved to the phone")
                check(pg.locator("text=Payslip Acme Ltd December 2026").first.is_visible(), "the new document opens")
                # the visa section: add a trip, save the documents for uploading, then delete the copies
                pg.goto(html + "#visa"); pg.wait_for_timeout(300)
                pg.locator("[data-stage=switch]").click(); pg.wait_for_timeout(200)
                pg.fill("#tOut", "2027-03-01"); pg.fill("#tBack", "2027-03-20"); pg.fill("#tWhere", "Lagos"); pg.locator("[data-act=addtrip]").click(); pg.wait_for_timeout(300)
                check(pg.locator("text=18 whole days away").first.is_visible(), "a trip counts whole days away")
                pg.locator("[data-act=savebundle]").click(); pg.wait_for_timeout(500)
                check(pg.evaluate("window.__bundle && window.__bundle.files[0].name.startsWith('00 Contents') && window.__bundle.files.some(f => /^01 Identity - Passport/.test(f.name)) && /Skilled Worker switch/.test(window.__bundle.folder)"), "bundle saved in order with a contents list")
                pg.locator("[data-act=review]").click(); pg.wait_for_timeout(300); shot("5c-review-ask")
                check(pg.locator("text=in full first?").is_visible(), "the review offers to read unread documents in full first")
                pg.locator("[data-ch='0']").click(); pg.wait_for_timeout(4000); shot("5d-review")
                check(pg.evaluate("window.__review && window.__review.imgs >= 2 && window.__review.imgs <= 4 && window.__review.tier === 'complex' && /PICTURES/.test(window.__review.input)"), "the caseworker review reads the bundle's documents, within 4 pictures")
                check(pg.evaluate("/every page read/.test(window.__review.input) && /Payslip from Acme Ltd, December 2026/.test(window.__review.input)"), "the review is given each document's full reading")
                check(pg.evaluate("window.__ai.every(c => c.imgs <= 4 && c.bytes <= 262144)"), "no call to Claude goes over its limits")
                check(pg.locator(".decision .tag").first.inner_text() == "Can't decide yet", "the review can make the decision stricter")
                check("123456789" not in pg.content(), "numbers in the review are scrubbed")
                pg.goto(html + "#dates"); pg.wait_for_timeout(300)
                check(pg.locator("text=in Downloads › Safe Keeping").first.is_visible(), "a reminder to delete the copies")
                pg.locator("[data-delcopies]").first.click(); pg.wait_for_timeout(300)
                check(pg.evaluate("(window.__deleted || []).length") >= 2, "copies deleted from Downloads")
                # several documents at once, and opening one in another app
                pg.goto(html + "#docs"); pg.wait_for_timeout(300)
                pg.locator("[data-act=pickmode]").click(); pg.wait_for_timeout(100)
                pg.locator("button.doc").nth(0).click(); pg.locator("button.doc").nth(1).click(); pg.wait_for_timeout(100); shot("9b-pick")
                pg.locator("[data-act=pickshare]").click(); pg.wait_for_timeout(100)
                check(pg.evaluate("window.__shared && window.__shared.files.length >= 2"), "two chosen documents sent together")
                pg.locator("[data-act=pickmode]").click(); pg.locator("button.doc").first.click(); pg.wait_for_timeout(300)
                pg.locator("[data-act=opendoc]").click(); pg.wait_for_timeout(100)
                check(pg.evaluate("!!window.__opened"), "a document opens in another app")
                # a 200-page PDF: its own text is read on the phone and sent in a few parts, then combined
                pg.evaluate("window.__ai.length = 0")
                pg.evaluate("window.__push({t:'incoming', from:'pick', items:[{fid:'%s', mime:'application/pdf', name:'statements-2026.pdf', pages:200, size:276644}]})" % LONG_FID)
                pg.wait_for_timeout(500)
                pg.locator("[data-act=read]").click(); pg.wait_for_timeout(250); shot("11-reading")
                check(pg.locator("#readjob").count() == 1, "progress shows while a long document is read")
                check(pg.evaluate("window.__calls.includes('keepAwake true')"), "the screen is kept on while reading")
                pg.wait_for_function("document.querySelector('#fTitle')", timeout=60000); shot("12-read-200")
                parts = pg.evaluate("window.__ai.filter(c => c.kind === 'part').length")
                check(2 <= parts <= 6, "200 pages read in a few parts (%d)" % parts)
                check(pg.evaluate("window.__ai.filter(c => c.kind === 'part').every(c => c.imgs === 0)"), "text pages go as text, not pictures")
                check(pg.evaluate("window.__ai.some(c => c.kind === 'part' && /--- Page 137 ---\\nNORTHERN BANK/.test(c.input) && /Page 137 of 200/.test(c.input))"), "the PDF's own text reaches Claude, page by page")
                check(pg.evaluate("window.__ai.filter(c => c.kind === 'final').length === 1 && window.__ai.every(c => c.imgs <= 4 && c.bytes <= 262144)"), "one combining call; every call inside Claude's limits")
                check(pg.locator("#fTitle").input_value() == "Northern Bank statements Jan-Dec 2026", "the combined reading fills the form")
                check(pg.evaluate("window.__calls.lastIndexOf('keepAwake false') > window.__calls.lastIndexOf('keepAwake true')"), "the screen can sleep again afterwards")
                pg.locator("[data-act=file]").click(); pg.wait_for_timeout(600); shot("13-doc-200")
                check(pg.locator(".tag", has_text="Every page").count() == 1 and pg.locator("text=All 200 pages read").count() == 1, "the document shows every page was read")
                check(pg.locator("text=Page 57 is faint").count() == 1 and "12345678" not in pg.content(), "issues shown, numbers scrubbed")
                pg.locator("[data-act=allpages]").click(); pg.wait_for_timeout(400)
                check(pg.locator(".pages img").count() == 20 and pg.locator("text=Pages 1–20 of 200").count() == 1, "the first 20 pages show")
                pg.locator("[data-act=pgnext]").click(); pg.wait_for_timeout(400)
                check(pg.locator("img[alt='Page 21']").count() == 1 and pg.evaluate("window.__calls.includes('pages %s 20+20')" % LONG_FID[-4:]), "the next 20 pages come from page 21")
                # a 30-page scan: pictures, 4 a call; a stop part-way carries on without reading pages again
                pg.evaluate("window.__ai.length = 0; window.__failPart = 3")
                pg.evaluate("window.__push({t:'incoming', from:'pick', items:[{fid:'%s', mime:'application/pdf', name:'scanned-letter.pdf', pages:30, size:17984}]})" % SCAN_FID)
                pg.wait_for_timeout(500)
                pg.locator("[data-act=read]").click(); pg.wait_for_timeout(1500)
                check(pg.locator("text=Claude is busy").count() == 1, "a busy Claude stops the reading with a plain message")
                first = pg.evaluate("window.__ai.filter(c => c.kind === 'part' && c.ok).map(c => c.part)")
                pg.evaluate("window.__ai.length = 0")
                pg.locator("[data-act=read]").click(); pg.wait_for_function("document.querySelector('#fTitle')", timeout=60000)
                again = pg.evaluate("window.__ai.filter(c => c.kind === 'part').map(c => c.part)")
                check(len(first) >= 1 and not set(first) & set(again) and set(first) | set(again) == set(str(i) for i in range(1, 9)), "reading again carries on: parts done before aren't asked again (%s then %s)" % (first, again))
                check(pg.evaluate("window.__ai.every(c => c.imgs <= 4)"), "scanned pages go 4 pictures a call")
                pg.locator("[data-act=file]").click(); pg.wait_for_timeout(400)
                # backup
                pg.goto(html + "#settings"); pg.wait_for_timeout(200)
                pg.locator("[data-act=backup]").click(); pg.fill("#pw1", "a long enough pw"); pg.fill("#pw2", "a long enough pw"); pg.locator("#shGo").click(); pg.wait_for_timeout(500)
                check(pg.evaluate("window.__calls.includes('backupMake')"), "backup asked of the phone")
                # browser without the app
                pg2 = ctx.new_page(); pg2.on("pageerror", lambda e: errors.append(str(e)))
                pg2.goto(html); pg2.wait_for_timeout(400); pg2.screenshot(path=str(SHOTS / "0-browser.png"), full_page=True)
                check(pg2.locator("text=Safe Keeping lives on your phone").is_visible(), "browser without the app explains")
            check(pg.evaluate("window.__pwned") is None, "hostile text never ran (" + theme + ")")
            ctx.close()
        # nothing typed in: the visa tab fills in from the documents, and an expired passport is fine while the visa is current
        ctx = b.new_context(viewport={"width": 390, "height": 844})
        pg = ctx.new_page(); pg.on("pageerror", lambda e: errors.append(str(e)))
        hh = household()
        hh["visa"] = {"answers": {"history": "no", "crime": "no", "nhs": "no"}}
        for d in hh["docs"]:
            if d["kind"] == "passport": d["expires"] = "2026-03-03"
            if d["kind"] == "evisa": d["vz"] = {"type": "Dependant partner of a Health and Care Worker", "from": "2024-06-01", "to": "2027-08-01"}
        hh["docs"].append(doc(900, kind="cos", title="Certificate of sponsorship", date="2026-12-01", vz={"soc": "2312", "salary": 27786, "sponsor": "Acme College", "jobTitle": "Lecturer"}))
        fresh = MOCK.replace("%INDEX%", json.dumps(hh)).replace("%IMG%", IMG).replace("%HOST%", "x").replace("%LONGFID%", LONG_FID).replace("%SCANFID%", SCAN_FID).replace("%LONG%", LONG).replace("%SCAN%", SCAN)
        pg.add_init_script(fresh); pg.goto(html + "#visa"); pg.wait_for_timeout(700)
        pg.screenshot(path=str(SHOTS / "14-visa-from-docs.png"), full_page=True)
        check(pg.locator("select[data-v='current.type']").input_value() == "dependant" and pg.locator("input[data-v='job.salary']").input_value() == "27786", "Your details fill in from the eVisa and CoS")
        check(pg.locator("small.from", has_text="From your eVisa dependant").count() >= 2 and pg.locator("small.from", has_text="From your Certificate of sponsorship").count() >= 3, "each filled-in detail names its document")
        check(pg.locator("text=don't need a new one").count() >= 1, "an expired passport with a current visa: identity reused, Go")
        check(pg.locator("text=Passport (expired: identity reused)").count() == 1, "the bundle takes the expired passport")
        pg.locator("summary", has_text="Your details").click(); pg.wait_for_timeout(200)
        pg.locator("input[data-v='job.salary']").fill("26500"); pg.locator("input[data-v='job.salary']").dispatch_event("change"); pg.evaluate("document.activeElement.blur()"); pg.wait_for_timeout(300)
        check(pg.locator("text=you typed £26,500, your Certificate of sponsorship says £27,786").count() >= 1, "a typed figure that disagrees with the CoS is flagged")
        pg.locator("[data-usedoc='job.salary']").click(); pg.wait_for_timeout(300)
        check(pg.locator("input[data-v='job.salary']").input_value() == "27786", "one tap goes back to the document's figure")
        pg.goto(html + "#dates"); pg.wait_for_timeout(300)
        check(pg.locator("text=Apply before your current visa ends on 1 Aug 2027").count() >= 1 or pg.locator("text=Apply for your Skilled Worker visa by").count() >= 1, "Dates picks up visa deadlines from the documents")
        pg.goto(html + "#docs"); pg.wait_for_timeout(300)
        pg.locator("button.doc", has_text="eVisa dependant").first.click(); pg.wait_for_timeout(400)
        pg.screenshot(path=str(SHOTS / "15-doc-usage.png"), full_page=True)
        check(pg.locator("text=Where it's used").count() == 1 and pg.locator("text=Mortgage pack: Right to live in the UK").count() == 1 and pg.locator("text=Fills in your visa details").count() == 1, "a document shows where it's used across the app")
        ctx.close()
        # an app from before 1.3.0: no text from the phone and no pages past 20, so a long scan asks for the update
        ctx = b.new_context(viewport={"width": 390, "height": 844})
        pg = ctx.new_page(); pg.on("pageerror", lambda e: errors.append(str(e)))
        old = mock.replace("    pagesFrom: (req", "    pagesFromX: (req").replace("pages: (req, fids, maxPx, maxPages) => window.SafeApp.pagesFrom(", "pages: (req, fids, maxPx, maxPages) => window.SafeApp.pagesFromX(").replace("    dataOpen:", "    dataOpenX:")
        pg.add_init_script(old); pg.goto(html + "#home"); pg.wait_for_timeout(600)
        pg.evaluate("window.__push({t:'incoming', from:'pick', items:[{fid:'%s', mime:'application/pdf', name:'statements.pdf', pages:200, size:276644}]})" % LONG_FID)
        pg.wait_for_timeout(500); pg.locator("[data-act=read]").click(); pg.wait_for_timeout(800)
        check(pg.locator("text=Update Safe Keeping").count() >= 1, "an older app is asked to update for pages past 20")
        ctx.close()
        # an index that can't be opened: the files on the phone are offered for filing again, one by one
        ctx = b.new_context(viewport={"width": 390, "height": 844})
        pg = ctx.new_page(); pg.on("pageerror", lambda e: errors.append(str(e)) if "Fetch API cannot load file" not in str(e) else None)
        broken = mock.replace("loadIndex: () => index ? JSON.stringify(index) : null", "loadIndex: () => '!damaged'").replace(
            "listFiles: () => JSON.stringify([])", "listFiles: () => JSON.stringify([{fid:'%032x', mime:'application/pdf', pages:2}, {fid:'%032x', mime:'image/jpeg', pages:1}, {fid:'%032x', mime:'image/jpeg', pages:1}])" % (7, 8, 9))
        pg.add_init_script(broken); pg.goto(html + "#home"); pg.wait_for_timeout(500)
        pg.screenshot(path=str(SHOTS / "10-recover.png"), full_page=True)
        check(pg.locator("text=couldn't be opened").first.is_visible(), "a damaged index is explained")
        check(pg.locator("text=3 documents are waiting to be filed").is_visible(), "every file on the phone is offered again, one by one")
        ctx.close()
        b.close()
    for e in errors: print("PAGE ERROR:", e)
    print(f"ui_check: {len(fails)} failed, {len(errors)} page errors; screenshots in tests/shots/")
    sys.exit(1 if fails or errors else 0)

main()
