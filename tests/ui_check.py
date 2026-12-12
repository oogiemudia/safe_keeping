#!/usr/bin/env python3
"""Opens web/app.html in a headless phone-sized browser with a pretend phone app (window.SafeApp) and a pretend
Claude, walks every screen, files a document, and checks hostile text in records never runs.
Screenshots go to tests/shots/. Every name and figure here is made up.
Run: python3 tests/ui_check.py"""
import base64, io, json, os, sys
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
    pages: (req, fids, maxPx, maxPages) => { setTimeout(() => push({t: "pages", req, images: [{b64: "%IMG%", w: 900, h: 1200}, {b64: "%IMG%", w: 900, h: 1200}].slice(0, maxPages), total: 2, errors: []}), 30); return true; },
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
  window.claude = {use: async name => name === "sample" ? Object.assign(async (input, opts) => {
      if (/senior caseworker/.test(input)) { window.__review = {input, imgs: (opts && opts.images || []).length, tier: opts && opts.modelTier};
        return {text: JSON.stringify({decision: "request", headline: "Evidence of the sponsor's details is needed before a decision. " + "%HOST%", confidence: "medium",
          findings: [{area: "validity", requirement: "Certificate of sponsorship", outcome: "needs evidence", reason: "Not yet assigned."}, {area: "eligibility", requirement: "English", outcome: "met", reason: "Ecctis statement seen."}],
          requests: ["The certificate of sponsorship reference once assigned"], documentIssues: [{document: "Passport", issue: "Number 123456789 partly obscured", level: "amber"}]})}; }
      window.__prompt = input; window.__imgs = (opts && opts.images || []).length;
      return {text: JSON.stringify({kind: "payslip", title: "Payslip Acme Ltd December 2026", issuer: "Acme Ltd", person: "Sam", date: "2026-12-31",
        payslip: {employer: "Acme Ltd", payDate: "2026-12-31", frequency: "monthly", gross: 2500, net: 2010.5, taxCode: "1257L"},
        notes: [{level: "green", text: "Normal tax code"}, {level: "amber", text: "Account 12345678 mentioned " + "%HOST%"}], summary: "December payslip"})};
    }, {limits: async () => ({images: true})}) : null};
})();
"""

def main():
    errors, fails = [], []
    def check(c, what):
        if not c: fails.append(what); print("FAIL:", what)
    html = (ROOT / "web" / "app.html").as_uri()
    mock = MOCK.replace("%INDEX%", json.dumps(household())).replace("%IMG%", IMG).replace("%HOST%", HOSTILE.replace('"', '\\"'))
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
                check(pg.evaluate("window.__imgs") == 2, "Claude got the page pictures")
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
                pg.locator("[data-act=review]").click(); pg.wait_for_timeout(900); shot("5d-review")
                check(pg.evaluate("window.__review && window.__review.imgs >= 2 && window.__review.tier === 'complex' && /PICTURES/.test(window.__review.input)"), "the caseworker review reads the bundle's documents")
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
