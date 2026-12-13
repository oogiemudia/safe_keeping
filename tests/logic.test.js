// Checks the page's pure logic (between LOGIC-START and LOGIC-END in web/app.html). Run: node tests/logic.test.js
// Every figure and name here is made up.
const fs = require("fs"), path = require("path");
const src = fs.readFileSync(path.join(__dirname, "..", "web", "app.html"), "utf8");
const a = src.indexOf("/* =============================================================== LOGIC-START");
const b = src.indexOf("/* ============================================================== LOGIC-END */");
if (a < 0 || b < 0) throw new Error("logic markers not found");
const L = new Function(src.slice(a, b) + "\nreturn L;")();
let pass = 0, fail = 0;
const ok = (c, what) => { if (c) pass++; else { fail++; console.log("FAIL:", what); } };
const eq = (x, y, what) => ok(JSON.stringify(x) === JSON.stringify(y), what + ": got " + JSON.stringify(x) + ", want " + JSON.stringify(y));

// ---------- dates
ok(L.isDate("2026-02-28") && !L.isDate("2026-02-30") && !L.isDate("2026-13-01") && !L.isDate("12/01/2026") && !L.isDate(null), "isDate");
eq(L.addDays("2026-12-30", 3), "2027-01-02", "addDays over a year end");
eq(L.addMonths("2026-01-31", 1), "2026-02-28", "addMonths clamps to month end");
eq(L.addMonths("2026-12-15", -3), "2026-09-15", "addMonths back");
eq(L.days("2026-12-01", "2026-12-12"), 11, "days between");
eq(L.days("2026-03-28", "2026-03-30"), 2, "days across the clock change");
eq(L.lastDay("2027-02"), "2027-02-28", "lastDay");
eq(L.ymAdd("2026-12", 1), "2027-01", "ymAdd");
eq(L.monthsBetween("2026-05-31", "2026-12-12"), 6, "monthsBetween");
eq(L.fmt("2027-03-03"), "3 Mar 2027", "fmt");
eq(L.nextPay("2026-11-30", "monthly"), "2026-12-31", "monthly pay on the last day stays on the last day");
eq(L.nextPay("2026-11-28", "monthly"), "2026-12-28", "monthly pay on a set date");
eq(L.nextPay("2026-12-08", "weekly"), "2026-12-15", "weekly pay");

// ---------- privacy
const sc = L.scrub("Card 4111 1111 1111 1234, acct 12345678, sort 20-45-67, NI QQ 12 34 56 C, passport 123456789, paid 2026-11-30, £1,234.56");
ok(!/4111|12345678|20-45-67|QQ 12|123456789/.test(sc), "scrub hides numbers: " + sc);
ok(/1234/.test(sc) && /5678/.test(sc) && /2026-11-30/.test(sc) && /£1,234.56/.test(sc), "scrub keeps last 4, dates and amounts: " + sc);
ok(!/MORGA753116SM9IJ/.test(L.scrub("Licence MORGA753116SM9IJ 35")), "scrub hides a driving licence number");

// ---------- tax years
eq(L.taxYear("2025/26"), "2025/26", "taxYear as written");
eq(L.taxYear("Tax year to 5 April 2026"), "2025/26", "taxYear from the year it ends");
eq(L.taxYear("6 April 2025 to 5 April 2026"), "2025/26", "taxYear from two years");
eq(L.taxYear("2025-2026"), "2025/26", "taxYear 2025-2026");
eq(L.taxYearOf("2026-04-05"), "2025/26", "5 April is the old year");
eq(L.taxYearOf("2026-04-06"), "2026/27", "6 April starts a new one");
eq(L.p60Due("2026-12-12"), "2025/26", "P60 due in December 2026");
eq(L.p60Due("2027-05-31"), "2025/26", "still 2025/26 at the end of May 2027");
eq(L.p60Due("2027-06-01"), "2026/27", "2026/27 from June 2027");

// ---------- Claude's reading, tidied
const c = L.clean({kind: "payslip", title: "Payslip Acme Ltd Nov 2026 (NI QQ123456C)", issuer: "Acme Ltd", person: "Sam Smith", date: "2026-11-30",
  payslip: {employer: "Acme Ltd", payDate: "2026-11-30", frequency: "monthly", gross: "2,500.00", net: 2010.5, taxCode: "1257 L", pension: 75},
  notes: [{level: "green", text: "Paid on time"}, {level: "weird", text: "Something"}, {text: ""}], summary: "A payslip."});
ok(c.kind === "payslip" && c.pay.gross === 2500 && c.pay.taxCode === "1257L" && c.person === "Sam" && c.pay.freq === "monthly", "clean payslip");
ok(!/QQ123456C/.test(c.title), "clean scrubs the title");
ok(c.notes.length === 2 && c.notes[1].level === "amber", "clean notes: bad level becomes amber, empty dropped");
const cs = L.clean({kind: "statement", from: "2026-11-15", to: "2026-10-16", statement: {bank: "Barclays", accountType: "current", last4: "ending 12345678", salaryIn: [{from: "Acme", amount: 2010.5, date: "2026-11-30"}]}});
ok(cs.from === "2026-10-16" && cs.to === "2026-11-15" && cs.acct.last4 === "5678" && cs.acct.main === true && cs.date === "2026-11-15", "clean statement: period swapped, last 4 only, pay goes in");
ok(L.clean({kind: "nonsense"}).kind === "other" && L.clean(null).kind === "other", "clean unknown kind");
eq(L.clean({kind: "p60", p60: {taxYear: "year ending 5 April 2026", employer: "Acme"}}).p60.taxYear, "2025/26", "clean P60 tax year");
ok(L.json("Here you go: {\"a\":1} thanks").a === 1 && L.json("no json") === null, "json from Claude's text");

// ---------- a household on file (made up)
const T = "2026-12-12";
let n = 0;
const doc = o => Object.assign({id: "d" + (++n), files: [{fid: "f" + n, mime: "application/pdf", pages: 1}], notes: [], added: Date.parse("2026-11-01")}, o);
const slip = (emp, date, freq, gross, code) => doc({kind: "payslip", title: "Payslip " + emp + " " + date, date, issuer: emp, pay: {employer: emp, payDate: date, freq, gross, taxCode: code}});
const stmt = (bank, last4, from, to, extra) => doc(Object.assign({kind: "statement", title: bank + " " + to, from, to, date: to, acct: Object.assign({bank, type: "current", last4, salary: []}, extra || {})}));
const ix = {docs: [], jobs: [], done: {}, mute: {}, pending: [], backupAt: 0, settings: {remindTime: "19:00", applyFrom: "", people: [{id: "me", name: "Sam", mortgage: true}, {id: "p2", name: "Alex", mortgage: false}]}};
// main job, monthly on the last day
for (const d of ["2026-08-31", "2026-09-30", "2026-10-30", "2026-11-30"]) ix.docs.push(slip("Acme Ltd", d, "monthly", 2500, "1257L"));
// second job, weekly on Tuesdays since mid September
for (let d = "2026-09-15"; d <= "2026-12-08"; d = L.addDays(d, 7)) ix.docs.push(slip("Night Guard", d, "weekly", 150, "BR"));
// current account where pay goes in, statements 16th to 15th; one month missing
ix.docs.push(stmt("Barclays", "1111", "2026-08-16", "2026-09-15", {main: true}));
ix.docs.push(stmt("Barclays", "1111", "2026-09-16", "2026-10-15", {main: true}));
ix.docs.push(stmt("Barclays", "1111", "2026-11-16", "2026-12-15".replace("12-15", "12-10"), {main: true}));
// a fuel card account: optional
ix.docs.push(stmt("Monzo", "2222", "2026-11-01", "2026-11-30"));
ix.docs.push(doc({kind: "passport", title: "Passport", expires: "2027-02-20", date: "2017-02-20"}));
ix.docs.push(doc({kind: "savings", title: "LISA statement", date: "2026-11-30", from: "2026-11-01", to: "2026-11-30", acct: {bank: "Moneybox", type: "lisa", last4: "", salary: []}}));
ix.docs.push(doc({kind: "insurance", title: "Car insurance", about: "car Corolla", issuer: "Brightside", expires: "2027-01-05"}));

let items = L.pack(ix, T);
const it = k => items.find(i => i.key === k);
ok(it("me:id").status === "soon" && it("me:id").detail.includes("20 Feb 2027"), "photo ID in date but under 90 days: soon");
ok(it("me:pay:acme").status === "ok" && it("me:pay:acme").docs.length === 3, "Acme: 3 monthly payslips: " + JSON.stringify(it("me:pay:acme")));
const ng = it("me:pay:night guard");
ok(ng && ng.status === "ok" && ng.docs.length === 13, "Night Guard: 13 weekly payslips: " + JSON.stringify(ng && {s: ng.status, n: ng.docs.length, d: ng.detail}));
const bar = it("me:acct:barclays:1111");
ok(bar && bar.status === "part" && /Missing 16 Oct to 15 Nov/.test(bar.detail), "Barclays has a gap: " + JSON.stringify(bar && bar.detail));
ok(it("me:acct:monzo:2222").optional === true, "an account pay doesn't go into is optional");
ok(it("me:p60").status === "missing" && it("me:p60").title.includes("2025/26"), "P60 for 2025/26 missing");
ok(it("me:deposit").status === "ok", "LISA statement from the last 3 months");
ok(it("me:address").status === "ok" && it("me:address").detail.includes("Barclays"), "a current account statement proves the address");
ok(items.some(i => i.key === "me:contract:night guard" && i.optional), "a job with payslips going back under 6 months suggests a contract");
ok(!items.some(i => i.who === "p2"), "partner not on the mortgage: not in the pack");
let s = L.score(items);
ok(s.total === 7 && s.ready === 5, "score: 7 required, 5 ready: " + JSON.stringify(s));
// fill the gap and add a P60: ready rises
ix.docs.push(stmt("Barclays", "1111", "2026-10-16", "2026-11-15", {main: true}));
ix.docs.push(doc({kind: "p60", title: "P60 Acme", p60: {employer: "Acme Ltd", taxYear: "2025/26"}}));
items = L.pack(ix, T); s = L.score(items);
ok(s.ready === 7, "all ready after filling the gap and adding the P60: " + JSON.stringify(s) + " " + JSON.stringify(items.filter(i => !L.ready(i) && !i.optional).map(i => [i.key, i.status, i.detail])));
// joint: the partner's items appear
ix.settings.people[1].mortgage = true;
items = L.pack(ix, T);
ok(items.some(i => i.key === "p2:id" && i.title.includes("Alex")) && L.score(items).total > 7, "joint mortgage adds the partner's items");
ix.settings.people[1].mortgage = false;
// expired ID
const ix2 = JSON.parse(JSON.stringify(ix));
ix2.docs.find(d => d.kind === "passport").expires = "2026-11-01";
ok(L.pack(ix2, T).find(i => i.key === "me:id").status === "old", "expired passport: out of date");

// ---------- gaps
eq(L.gaps([{from: "2026-01-01", to: "2026-01-31"}, {from: "2026-02-01", to: "2026-02-28"}], "2026-01-01", "2026-02-28"), [], "no gaps");
eq(L.gaps([{from: "2026-01-01", to: "2026-01-31"}, {from: "2026-03-01", to: "2026-03-31"}], "2026-01-01", "2026-03-31"), [["2026-02-01", "2026-02-28"]], "a missing month");
eq(L.gaps([{date: "2026-03-31"}], "2026-01-01", "2026-03-31"), [["2026-01-01", "2026-02-28"]], "a statement with only a date covers its month");

// ---------- jobs
let jobs = L.allJobs(ix, T);
const j = k => jobs.find(x => x.key.startsWith(k));
ok(j("slip:acme:2026-12-31") && j("slip:acme:2026-12-31").due === "2027-01-02", "next Acme payslip expected 31 Dec, job from 2 Jan");
ok(j("slips:night guard:2026-11") === undefined, "all November weekly payslips on file: no job");
ok(j("stmt:barclays:1111:2027-01-10") && j("stmt:monzo:2222:2026-12-30"), "next statements expected: " + jobs.map(x => x.key).join(" | "));
ok(j("exp:") && j("exp:").title.startsWith("Renew: Passport") && j("exp:").due === "2026-10-23", "passport renewal from 120 days before");
ok(jobs.some(x => x.key.startsWith("exp:") && x.title.startsWith("Compare and renew: Car insurance") && x.due === "2026-12-06"), "insurance renewal 30 days before");
ok(j("backup:") && j("backup:").due === "2026-11-04", "first backup 3 days after the first document");
ok(!j("p60:"), "P60 on file: no P60 job");
// a weekly payslip missing from November
const missingWeek = ix.docs.findIndex(d => d.pay && d.pay.payDate === "2026-11-10");
const ix3 = JSON.parse(JSON.stringify(ix)); ix3.docs.splice(missingWeek, 1);
const wk = L.allJobs(ix3, T).find(x => x.key === "slips:night guard:2026-11");
ok(wk && wk.due === "2026-12-03" && /10 Nov/.test(wk.why), "missing weekly payslip: one job for November: " + JSON.stringify(wk));
// done and mute
ix.done["slip:acme:2026-12-31"] = T;
ok(!L.allJobs(ix, T).some(x => x.key === "slip:acme:2026-12-31"), "ticked off: gone");
ix.mute["acct:monzo:2222"] = true;
ok(!L.allJobs(ix, T).some(x => x.key.startsWith("stmt:monzo")), "muted account: no statement jobs");
// a newer passport clears the renewal
ix.docs.push(doc({kind: "passport", title: "New passport", expires: "2036-12-01"}));
ok(!L.allJobs(ix, T).some(x => x.key.startsWith("exp:") && x.title.includes("Renew: Passport")), "newer passport on file: renewal gone");
// a renewed insurance only clears when it covers the same thing
ix.docs.push(doc({kind: "insurance", title: "Home insurance", about: "home contents", issuer: "Brightside", expires: "2027-09-01"}));
ok(L.allJobs(ix, T).some(x => x.title.startsWith("Compare and renew: Car insurance")), "home policy doesn't clear the car policy reminder");
ix.docs.push(doc({kind: "insurance", title: "Car insurance 2027", about: "Car Corolla", issuer: "Other Co", expires: "2028-01-05"}));
ok(!L.allJobs(ix, T).some(x => x.title.startsWith("Compare and renew: Car insurance (")), "new car policy clears it");
// pack reminders 6 weeks before applying
ix.settings.applyFrom = "2027-01";
const ix4 = JSON.parse(JSON.stringify(ix)); ix4.docs = ix4.docs.filter(d => d.kind !== "p60");
ok(L.allJobs(ix4, T).some(x => x.key === "pack:me:p60:2027-01" && x.due === "2026-11-17"), "pack item missing 45 days before applying: a job");
ix.settings.applyFrom = "";
// pending files
ix.pending = [{gid: "g", files: [{fid: "x"}]}];
ok(L.allJobs(ix, T).some(x => x.key === "pending" && x.fixed), "files waiting: a job that can't be dismissed");
ix.pending = [];
// your own jobs
ix.jobs.push({id: "j1", title: "Ask HMRC", due: "2026-12-01", every: "m"});
ok(L.allJobs(ix, T).some(x => x.key === "job:j1" && x.custom), "own job listed");
eq(L.nextDue("2026-12-01", "m"), "2027-01-01", "monthly job moves a month");
eq(L.nextDue("2026-12-01", "y"), "2027-12-01", "yearly job");
const rem = L.reminderItems(ix, T);
ok(rem.length > 0 && rem.every(r => r.title && r.from && r.k === "task"), "reminder items for the phone");

// ---------- income and lender checks
const inc = L.income(ix, T);
const acme = inc.find(x => x.name === "Acme Ltd"), night = inc.find(x => x.name === "Night Guard");
ok(acme && Math.round(acme.yearly) === 30000, "Acme £2,500 a month: £30,000 a year");
ok(night && Math.round(night.yearly) === 7800, "Night Guard £150 a week: £7,800 a year");
const ix5 = JSON.parse(JSON.stringify(ix));
ix5.docs.push(slip("Night Guard", "2026-12-09", "weekly", 150, "1257L"));
ix5.docs.find(d => d.id === ix5.docs.filter(x => x.pay && x.pay.employer === "Acme Ltd").sort((p, q) => q.pay.payDate.localeCompare(p.pay.payDate))[0].id).notes = [{level: "red", text: "Gambling payment", date: "2026-11-20"}];
const ch = L.checks(ix5, T);
ok(ch.some(x => /More than one job/.test(x.text)), "two allowance codes flagged");
ok(ch.some(x => x.level === "info" && /Night Guard payslips on file go back 2 months/.test(x.text)), "second job tenure note: " + JSON.stringify(ch.map(x => x.text)));
ok(ch[0].level === "red", "red notes first");
const ix6 = JSON.parse(JSON.stringify(ix));
ix6.docs.filter(d => d.pay && d.pay.employer === "Acme Ltd").forEach(d => { d.pay.taxCode = "BR"; });
ok(L.checks(ix6, T).some(x => /main job, Acme Ltd, uses tax code BR/.test(x.text)), "BR on the main job flagged");
ix6.docs.filter(d => d.pay && d.pay.employer === "Acme Ltd").forEach(d => { d.pay.taxCode = "1257LM1"; });
ok(L.checks(ix6, T).some(x => /Emergency tax code 1257LM1/.test(x.text)), "emergency code flagged");

// ---------- small helpers
eq(L.fileName({title: "Payslip: Acme/Ltd <Nov>", date: "2026-11-30"}, 0, 1, "application/pdf"), "Payslip Acme Ltd Nov 2026-11-30.pdf", "safe file name");
eq(L.fileName({title: "Passport"}, 1, 2, "image/jpeg"), "Passport part 2.jpg", "file name for a page");
ok(L.search(ix.docs, "acme 2026-11").length === 1 && L.search(ix.docs, "barclays").length >= 3 && L.search(ix.docs, "").length === ix.docs.length, "search");
const base = {v: 1, docs: [{id: "a", files: []}], jobs: [], done: {x: "1"}, mute: {}, pending: [], settings: {people: [{id: "me", name: ""}], applyFrom: ""}};
const m = L.mergeIndex(base, {docs: [{id: "a", files: [], title: "changed"}, {id: "b", files: []}], jobs: [{id: "j"}], done: {x: "0", y: "1"}, settings: {people: [{id: "me", name: "Sam"}], applyFrom: "2027-06"}});
ok(m.added === 1 && m.ix.docs.length === 2 && !m.ix.docs[0].title && m.ix.done.x === "1" && m.ix.done.y === "1" && m.ix.settings.people[0].name === "Sam" && m.ix.settings.applyFrom === "2027-06", "restore merges without replacing");
const txt = L.packText(ix, L.pack(ix, T), T);
ok(txt.startsWith("Mortgage documents for Sam") && /✓ Photo ID/.test(txt), "pack covering note");
eq(L.whoGuess("ALEX", ix), "p2", "whose document: partner by first name");
eq(L.whoGuess("Jordan", ix), "me", "anyone else defaults to you");


// ---------- visa and settlement (made-up person and dates)
const V = JSON.parse(JSON.stringify(ix));
V.docs.push(doc({kind: "english", title: "Ecctis statement", date: "2024-03-01"}));
V.visa = {current: {type: "dependant", expires: "2027-08-01", since: "2024-06-01"}, job: {cosDate: "2027-01-10", soc: "2312", scale: "unqualified", salary: 26500, sponsor: "Acme College", sponsorChecked: "2027-01-05"},
  english: {how: "ecctis"}, family: {}, trips: [], answers: {history: "no", crime: "no", nhs: "no"}};
let sw = L.switchChecks(V, "2027-01-20");
const ck = (list, k) => list.find(x => x.key === k);
ok(sw.every(x => x.status === "go"), "switch: every check Go: " + JSON.stringify(sw.filter(x => x.status !== "go").map(x => [x.key, x.why])));
ok(/Apply by 10 Apr 2027/.test(ck(sw, "cos").why), "CoS: apply within 3 months: " + ck(sw, "cos").why);
ok(/£26,500 meets the higher of £25,000 and the pay-scale rate £22,387/.test(ck(sw, "salary").why), "2312 unqualified: £25,000 floor: " + ck(sw, "salary").why);
ok(ck(L.switchChecks(V, "2027-04-11"), "cos").status === "no", "CoS more than 3 months old: No");
V.visa.job.scale = "qualified";
ok(ck(L.switchChecks(V, "2027-01-20"), "salary").status === "no", "qualified lecturer needs £27,786: £26,500 is No");
V.visa.job.scale = "unqualified";
V.visa.current.type = "visit";
ok(ck(L.switchChecks(V, "2027-01-20"), "allowed").status === "no", "can't switch from a visit visa");
V.visa.current.type = "dependant";
V.visa.current.since = "2026-06-01";
const money = ck(L.switchChecks(V, "2027-01-20"), "money");
ok(money.status === "no" && /£1,270/.test(money.why), "under 12 months in the UK: must show £1,270: " + money.why);
V.visa.current.since = "2024-06-01";
V.visa.english = {how: "selt", level: "B1"};
ok(ck(L.switchChecks(V, "2027-01-20"), "english").status === "no", "a B1 test isn't enough for B2");
V.visa.english = {how: "ecctis"};
V.visa.current.type = "hcw"; V.visa.english = {};
ok(ck(L.switchChecks(V, "2027-01-20"), "english").status === "go", "switching from Health and Care Worker: no need to prove English again");
V.visa.current.type = "dependant"; V.visa.english = {how: "ecctis"};
V.visa.job.soc = "2136"; V.visa.job.goingRate = 40000;
const gen = L.switchChecks(V, "2027-01-20");
ok(ck(gen, "job").status === "no" && ck(gen, "salary").status === "no" && /£41,700/.test(ck(gen, "salary").why), "other code: must be checked as higher skilled, and £41,700 applies");
V.visa.job.soc = "2312";
V.visa.family = {partner: true, kids: 2};
const fam = ck(L.switchChecks(V, "2027-01-20"), "family");
ok(fam && fam.status === "no" && /marriage/.test(fam.why) && /2 birth certificates/.test(fam.why), "family: relationship documents missing: " + (fam && fam.why));
V.docs.push(doc({kind: "marriage", title: "Marriage certificate"}), doc({kind: "birth", title: "Birth A", who: "kids"}), doc({kind: "birth", title: "Birth B", who: "kids"}),
  doc({kind: "passport", title: "Passport P2", who: "p2", expires: "2030-01-01"}), doc({kind: "passport", title: "Passport K1", who: "kids", expires: "2030-01-01"}), doc({kind: "passport", title: "Passport K2", who: "kids", expires: "2030-01-01"}));
ok(ck(L.switchChecks(V, "2027-01-20"), "family").status === "go", "family documents on file: Go");
// ILR dates under HC 791
V.visa.sw = {start: "2027-02-15"};
let dd = L.ilrDates(V);
ok(dd.ten === "2037-02-15" && dd.five === null, "no 5-year route by default: 10 years");
V.visa.job.table3 = true;
dd = L.ilrDates(V);
ok(dd.five === "2032-02-15" && dd.fiveBy === "2032-03-14", "Table 3 job paid enough: 5 years, apply within 28 days after: " + JSON.stringify(dd));
V.visa.job.table3 = false; V.visa.job.salary = 51000; V.visa.job.soc = "2136"; V.visa.job.goingRate = 40000;
ok(L.ilrDates(V).five === "2032-02-15", "£50,271 or more: 5 years");
V.visa.job = {soc: "2312", scale: "unqualified", salary: 26500, table3: true};
// trips: whole days only
eq(L.tripDays({out: "2028-01-01", back: "2028-01-03"}), 1, "out 1 Jan, back 3 Jan: 1 whole day away");
V.visa.trips = [{id: "a", out: "2028-01-01", back: "2028-03-01"}, {id: "b", out: "2028-06-01", back: "2028-08-15"}, {id: "c", out: "2029-07-01", back: "2029-07-20"}];
const w = L.worst12(V.visa.trips, "2027-02-15", "2032-02-15");
ok(w.days === 59 + 74, "most in any 12 months: both 2028 trips: " + JSON.stringify(w));
ok(ck(L.ilrChecks(V, "2030-01-01"), "away").status === "go", "133 days: under 180");
V.visa.trips.push({id: "d", out: "2028-09-01", back: "2028-10-20"});
ok(ck(L.ilrChecks(V, "2030-01-01"), "away").status === "no", "182 days in 12 months: over 180");
V.visa.trips.pop();
let il = L.ilrChecks(V, "2030-01-01");
ok(ck(il, "period").status === "no" && /from 15 Feb 2032, by 14 Mar 2032/.test(ck(il, "period").why), "ILR not yet: shows the 5-year window: " + ck(il, "period").why);
ok(ck(il, "liuk").status === "no", "Life in the UK test missing");
V.docs.push(doc({kind: "lifeinuk", title: "Life in the UK pass", date: "2031-05-01"}), doc({kind: "employerletter", title: "Employer letter", date: "2032-01-20"}));
il = L.ilrChecks(V, "2032-02-20");
ok(ck(il, "period").status === "go" && ck(il, "liuk").status === "go" && ck(il, "sponsor").status === "go", "ILR checks Go once the time and papers are there: " + JSON.stringify(il.filter(x => x.status !== "go").map(x => [x.key, x.why])));
ok(ck(il, "time").status === "go" && /doesn't count/.test(ck(il, "time").why), "time as a dependant doesn't count");
// visa jobs
const vj = L.allJobs(V, "2032-01-01").filter(j => /^(ilr5|liuk|cit|swexp|visaexp|cos|trips):/.test(j.key));
ok(vj.some(j => j.key === "ilr5:2032-02-15" && j.due === "2031-12-17"), "5-year route reminder from 60 days before: " + JSON.stringify(vj.map(j => [j.key, j.due])));
V.visa.sw.start = ""; V.visa.job.cosDate = "2027-01-10";
const pre = L.allJobs(V, "2027-01-12");
ok(pre.some(j => j.key === "cos:2027-01-10" && /10 Apr 2027/.test(j.title)) && pre.some(j => j.key === "visaexp:2027-08-01" && j.due === "2027-05-03"), "switch reminders: CoS deadline and current visa end");
V.visa.sw.start = "2027-02-15";
// citizenship
V.visa.ilr = {granted: "2032-03-20"};
V.visa.answers = Object.assign(V.visa.answers, {breach: "no", character: "no"}); V.visa.cit = {referees: true};
V.visa.trips = [{id: "e", out: "2031-01-01", back: "2031-04-11"}];
let ct = L.citChecks(V, "2033-03-25");
ok(ck(ct, "ilr").status === "go" && ck(ct, "away5").status === "go" && ck(ct, "away1").status === "go", "citizenship: 12 months after ILR, absences fine: " + JSON.stringify(ct.filter(x => x.status !== "go").map(x => [x.key, x.why])));
V.visa.trips.push({id: "f", out: "2032-10-01", back: "2033-01-15"});
ct = L.citChecks(V, "2033-03-25");
ok(ck(ct, "away1").status === "no" && /105 days/.test(ck(ct, "away1").why), "over 90 days in the last 12 months: " + ck(ct, "away1").why);
V.visa.cit.applyOn = "2032-11-01";
ok(ck(L.citChecks(V, "2033-03-25"), "start").status === "go" && ck(L.citChecks(V, "2033-03-25"), "ilr").status === "no", "applying before 12 months of ILR: No");
V.visa.trips.push({id: "g", out: "2027-10-25", back: "2027-11-10"});
ok(ck(L.citChecks(V, "2033-03-25"), "start").status === "no", "abroad exactly 5 years before applying: No");
ok(L.stageDocs(V, "ilr", "2032-02-20").some(d => d.kind === "lifeinuk") && L.stageDocs(V, "switch", "2027-01-20").some(d => d.kind === "english"), "documents for each application");
ok(/Total: \d+ days/.test(L.tripsText(V.visa.trips)), "trips list for the forms");
const cv = L.clean({kind: "evisa", title: "eVisa", visa: {type: "Skilled Worker", validFrom: "2027-02-15", validTo: "2032-02-14", soc: "2312"}});
ok(cv.expires === "2032-02-14" && cv.vz.soc === "2312", "Claude's reading of an eVisa gives its end date");


// ---------- decisions and the bundle
const D = JSON.parse(JSON.stringify(ix));
D.docs = D.docs.filter(d => d.kind !== "passport");
D.docs.push(doc({kind: "passport", title: "Passport", expires: "2030-05-01"}), doc({kind: "english", title: "Ecctis statement"}), doc({kind: "evisa", title: "eVisa", expires: "2027-08-01"}),
  doc({kind: "qualification", title: "Degree certificate"}));
D.visa = {current: {type: "dependant", expires: "2027-08-01", since: "2024-06-01"}, job: {cosDate: "2027-01-10", soc: "2312", scale: "unqualified", salary: 26500, sponsor: "Acme College", sponsorChecked: "2027-01-05"},
  english: {how: "ecctis"}, family: {}, trips: [], answers: {history: "no", crime: "no", nhs: "no"}};
const dec = (st, t) => L.decide(L.visaChecks(D, st, t), L.bundle(D, st, t));
eq(dec("switch", "2027-01-20").outcome, "grant", "every requirement met: grant expected");
D.visa.job.salary = 24000;
let r1 = dec("switch", "2027-01-20");
ok(r1.outcome === "refuse" && r1.reasons[0].title.includes("salary"), "salary below the floor: refusal expected, naming it");
D.visa.job.salary = 26500;
ok(dec("switch", "2027-04-20").outcome === "invalid", "certificate older than 3 months: invalid, rejected without a decision");
D.visa.answers.nhs = "";
ok(dec("switch", "2027-01-20").outcome === "undecided", "an unanswered suitability question: can't decide yet");
D.visa.answers.nhs = "yes";
ok(dec("switch", "2027-01-20").outcome === "refuse", "NHS debt answered yes: refusal expected");
D.visa.answers.nhs = "no";
D.docs.find(d => d.kind === "english").lang = "other";
const r2 = dec("switch", "2027-01-20");
ok(r2.outcome === "undecided" && /certified translation/.test(r2.extra[0]), "a document not in English without a translation isn't accepted: can't decide yet");
D.docs.find(d => d.kind === "english").translated = true;
eq(dec("switch", "2027-01-20").outcome, "grant", "translation included: accepted again");
D.visa.family = {partner: true, kids: 1};
const r3 = dec("switch", "2027-01-20");
ok(r3.outcome === "grant" && r3.dependants.length === 1 && !r3.dependants[0].ok, "dependants are decided on their own: missing papers don't change your decision");
D.visa.family = {};
const bs = L.bundle(D, "switch", "2027-01-20");
eq(bs.map(x => x.name), ["Identity", "Current permission", "Certificate of sponsorship", "English language"], "switch bundle in upload order (money not needed after 12 months)");
ok(bs[3].items.length === 2 && bs[3].items[1].label === "Degree certificate", "Ecctis statement with the degree behind it");
const bf = L.bundleFiles(D, bs);
ok(bf[0].name === "01 Identity - Passport.pdf" && bf.some(f => /^04a English language - Ecctis statement\.pdf$/.test(f.name)) && bf.some(f => /^04b /.test(f.name)), "numbered, descriptive file names: " + bf.map(f => f.name).join(" | "));
D.visa.current.since = "2026-06-01";
ok(L.bundle(D, "switch", "2027-01-20").some(x => x.name === "Money"), "under 12 months: a Money section");
D.visa.current.since = "2024-06-01";
D.visa.sw = {start: "2027-02-15"};
ok(dec("ilr", "2030-01-01").outcome === "early", "ILR before the qualifying date: too early");
const ib = L.bundle(D, "ilr", "2037-03-01");
ok(ib.map(x => x.name).join(",") === "Identity,Immigration history,Life in the UK and English,Employment and pay,Time outside the UK", "ILR bundle sections: " + ib.map(x => x.name));
ok(L.bundleFiles(D, ib).some(f => f.text && /Trips outside the UK/.test(f.text)), "the trips list goes in as a file");
const txt2 = L.bundleText(D, "switch", bs, L.decide(L.visaChecks(D, "switch", "2027-01-20"), bs));
ok(/Grant expected/.test(txt2) && /01 Identity/.test(txt2) && /isn't one of the documents to upload/.test(txt2), "contents list for the bundle");
eq(L.stricter("grant", "undecided"), "undecided", "the review can only make it stricter");
eq(L.stricter("refuse", "grant"), "refuse", "and never more lenient");
ok(L.clean({kind: "english", inEnglish: false}).lang === "other", "Claude flags a document that isn't in English");


// ---------- reading long documents in parts
{
  const words = n => Array.from({length: n}, (_, i) => "word" + i).join(" ");
  const textPage = (n, k) => ({n, text: "Statement page " + n + "\n" + words(k || 300)});
  // 200 pages, all with their own text (about 2.6 KB each): a few text parts, no pictures
  const long = Array.from({length: 200}, (_, i) => textPage(i + 1));
  let plan = L.readPlan(long, 4, 170000);
  ok(!plan.single && plan.parts.length >= 3 && plan.parts.length <= 5, "200 text pages go in a few parts: " + plan.parts.length);
  eq(plan.parts.flatMap(p => p.pages), long.map(p => p.n), "every page is in exactly one part, in order");
  ok(plan.parts.every(p => p.pics.length === 0), "text pages aren't sent as pictures");
  ok(plan.parts.every(p => p.text.reduce((n, k) => n + L.bytes(long[k - 1].text) + 24, 0) <= 170000), "each part stays under the budget");
  // 30 scanned pages, Claude takes 4 pictures at a time
  const scan = Array.from({length: 30}, (_, i) => ({n: i + 1, text: null}));
  plan = L.readPlan(scan, 4, 170000);
  ok(!plan.single && plan.parts.length === 8 && plan.parts.every(p => p.pics.length <= 4), "30 scanned pages: 8 parts of no more than 4 pictures");
  eq(plan.parts.flatMap(p => p.pics), scan.map(p => p.n), "every scanned page is pictured once");
  // a mix: text pages share a part with up to 4 pictures
  const mix = Array.from({length: 12}, (_, i) => i % 3 === 2 ? {n: i + 1, text: "  "} : textPage(i + 1, 50));
  plan = L.readPlan(mix, 4, 170000);
  ok(!plan.single && plan.parts.length === 1 && plan.parts[0].pics.length === 4 && plan.parts[0].text.length === 8, "a mixed 12-page document: one part, 8 pages of text and 4 pictures");
  // short documents: one call
  plan = L.readPlan([{n: 1, text: null}, {n: 2, text: null}], 4, 170000);
  ok(plan.single && plan.parts[0].pics.length === 2, "a 2-page scan: one call with both pictures");
  plan = L.readPlan(Array.from({length: 40}, (_, i) => textPage(i + 1, 100)), 4, 170000);
  ok(plan.single && plan.parts[0].text.length === 40 && plan.parts[0].pics.length === 2, "40 short text pages: one call, the first two pages pictured too");
  plan = L.readPlan([{n: 1, text: null}, {n: 2, text: null}, {n: 3, text: null}], 1, 170000);
  ok(!plan.single && plan.parts.length === 3, "one picture a call: one part per scanned page");
  plan = L.readPlan(scan.slice(0, 5), 0, 170000);
  ok(plan.parts.every(p => p.pics.length <= 1), "no picture limit given: one at a time");
}
eq(L.pageRange([1, 2, 3, 7, 9, 10, 11, 12]), "1–3, 7, 9–12", "pageRange");
eq(L.pageRange([5]), "5", "pageRange of one page");
ok(L.hasText("Pay date 30 November 2026 Gross pay 2,500.00 Net pay 2,010.50") && !L.hasText("  Page 3  ") && !L.hasText(null), "hasText");
eq(L.groups(["a".repeat(100), "b".repeat(100), "c".repeat(100)], 300).length, 2, "notes grouped under the budget");
eq(L.groups(["a".repeat(500)], 300).length, 1, "a note bigger than the budget still goes, on its own");
ok(L.partText({facts: ["Account 12345678 closing £900 (p3)"]}, [1, 2, 3]).startsWith("[Pages 1–3] ") && !/12345678/.test(L.partText({facts: ["Account 12345678"]}, [1])), "part notes are labelled and scrubbed");
// pdf.js text items to lines
const tItems = [
  {str: "ACME LTD", transform: [10, 0, 0, 10, 50, 800], width: 50, hasEOL: false},
  {str: "PAYSLIP", transform: [10, 0, 0, 10, 120, 800], width: 40, hasEOL: true},
  {str: "Gross", transform: [9, 0, 0, 9, 50, 780], width: 25},
  {str: "2,500.00", transform: [9, 0, 0, 9, 200, 780], width: 40},
  {str: "Net", transform: [9, 0, 0, 9, 50, 765], width: 15},
  {str: "2,010", transform: [9, 0, 0, 9, 200, 765], width: 25}, {str: ".50", transform: [9, 0, 0, 9, 225, 765], width: 12}];
eq(L.pageText(tItems), "ACME LTD PAYSLIP\nGross 2,500.00\nNet 2,010.50", "pageText keeps lines and joins split numbers");
eq(L.pageText([]), "", "pageText of a blank page");
// a full reading and what the review is given
{
  const c = L.clean({kind: "statement", title: "Barclays statements", statement: {bank: "Barclays", accountType: "current", salaryIn: Array.from({length: 30}, (_, i) => ({from: "Acme Ltd", amount: 2010, date: "2026-0" + (1 + i % 9) + "-28"}))},
    digest: "Barclays current account ending 1111, account number 12345678.\n\n\n\nJune: opened £1,204.50, closed £980.10.", issues: [{level: "red", text: "Page 4 of 9 is missing", page: 5}, {level: "x", text: "Faint", page: "two"}, {}]});
  ok(c.acct.salary.length === 30, "a long statement keeps every salary payment (up to 36)");
  ok(c.digest && !/12345678/.test(c.digest) && !/\n\n\n/.test(c.digest) && /June: opened/.test(c.digest), "the reading is kept, scrubbed and tidied");
  eq(c.issues, [{level: "red", text: "Page 4 of 9 is missing", page: 5}, {level: "amber", text: "Faint", page: null}], "document issues are cleaned");
  const d = {id: "a", kind: "statement", title: "Statements", files: [{fid: "x", pages: 40}], read: "claude"};
  eq(L.readState(d), "part", "read by the old version: not every page");
  eq(L.readState(Object.assign({}, d, {readOf: {read: 40}, digest: "x"})), "full", "every page read");
  eq(L.readState(Object.assign({}, d, {readOf: {read: 20}, digest: "x"})), "part", "some pages read");
  eq(L.readState({files: [{pages: 1}], read: "me"}), "none", "typed in");
  eq(L.docPages({files: [{pages: 3}, {}, {pages: 2}]}), 6, "docPages");
  const ds = Array.from({length: 30}, (_, i) => ({id: "d" + i, kind: "payslip", title: "Payslip " + i, date: "2026-11-30", files: [{pages: 1}], read: "claude", readOf: {read: 1}, digest: "x".repeat(20000), issues: [{text: "Corner cut off", page: 1}]}));
  const txt = L.reviewDocs(ds, 120000);
  ok(L.bytes(txt) < 130000 && /every page read/.test(txt) && /Corner cut off \(page 1\)/.test(txt), "review readings stay inside the budget: " + L.bytes(txt));
  ok(/NOT every page read/.test(L.reviewDocs([d], 50000)) && /typed in by the applicant/.test(L.reviewDocs([{title: "Letter", kind: "other", files: [{}]}], 50000)), "the review is told which documents weren't read in full");
}


// ---------- the tabs share what the documents say
eq(["Dependant partner of a Health and Care Worker", "Skilled Worker", "Health and Care Worker", "Indefinite leave to remain", "Student", "Short-term student", "Visitor", "Partner of a Skilled Worker", "eVisa", ""].map(L.permKind),
  ["dependant", "skilled", "hcw", "ilr", "student", "ststudent", "visit", "dependant", "", ""], "permKind reads the permission's own words, and doesn't guess");
{
  const mk = (o) => Object.assign({id: "x" + Math.random().toString(36).slice(2, 8), files: [{fid: "f", pages: 1}], notes: [], read: "claude"}, o);
  const F = {docs: [
    mk({kind: "evisa", title: "eVisa dependant", expires: "2027-08-01", vz: {type: "Dependant partner of a Health and Care Worker", from: "2024-06-01", to: "2027-08-01"}}),
    mk({kind: "other", title: "UKVI account status", vz: {type: "Dependant partner", from: "2022-09-10", to: "2024-05-31"}}),
    mk({kind: "cos", title: "Certificate of sponsorship", date: "2027-01-10", vz: {soc: "2312", salary: 27786, sponsor: "Acme College Ltd", jobTitle: "Lecturer"}}),
    mk({kind: "qualification", title: "Ecctis statement of comparability", issuer: "Ecctis", vz: {level: "C1"}}),
    mk({kind: "passport", title: "Passport", expires: "2026-03-03"}),
    mk({kind: "passport", title: "Passport Ada", who: "kids", expires: "2030-01-01"})], visa: {}, settings: {people: [{id: "me", name: "Sam"}, {id: "p2", name: "Alex"}]}};
  const v = L.visa(F);
  eq([v.current.type, v.current.expires, v.current.since, v.job.cosDate, v.job.soc, v.job.salary, v.job.sponsor, v.job.title, v.english.how, v.english.level],
    ["dependant", "2027-08-01", "2022-09-10", "2027-01-10", "2312", 27786, "Acme College Ltd", "Lecturer", "ecctis", "C1"], "visa details fill in from the eVisa, an older status page, the CoS and the Ecctis statement");
  ok(v.from["current.type"].title === "eVisa dependant" && v.from["job.salary"].title === "Certificate of sponsorship", "each detail says which document it came from");
  ok(L.is(F.docs[1], "permission") && L.is(F.docs[3], "english") && !L.is(F.docs[3], "permission"), "documents count for what they are, whatever shelf they're on");
  F.visa = {job: {salary: 26500, sponsor: "ACME COLLEGE LIMITED"}, current: {type: "dependant"}};
  const v2 = L.visa(F);
  ok(v2.job.salary === 26500 && v2.clash.length === 1 && v2.clash[0].path === "job.salary" && v2.clash[0].value === 27786, "what you type wins; a disagreement with the CoS is flagged (and 'Ltd' vs 'LIMITED' isn't one)");
  const sw = L.switchChecks(F, "2027-01-20"), m = sw.find(c => c.key === "match");
  ok(m && m.status === "no" && /you typed £26,500/.test(m.why) && /says £27,786/.test(m.why), "the switch checks show the disagreement: " + (m && m.why));
  F.visa = {answers: {history: "no", crime: "no", nhs: "no"}};
  // identity: the passport expired, but he holds current permission and nothing has changed: identity is reused
  let id = L.switchChecks(F, "2027-01-20").find(c => c.key === "passport");
  ok(id.status === "go" && id.reuse && /don't need a new one/.test(id.why) && /ID Check app/.test(id.why), "expired passport, valid visa: Go, identity reused: " + id.why);
  ok(id.srcs.length === 2 && /SW 1.2\(c\)/.test(id.rule) && /HC 1691/.test(id.rule), "the identity rule cites SW 1.2(c) and HC 1691");
  const pb = L.bundle(F, "switch", "2027-01-20")[0].items[0];
  ok(pb.state === "ok" && /identity reused/.test(pb.label), "the bundle takes the expired passport where identity is reused");
  F.visa.answers.idchanged = "yes";
  id = L.switchChecks(F, "2027-01-20").find(c => c.key === "passport");
  ok(id.status === "no" && !id.miss && /a valid passport is expected/.test(id.why), "details changed since the last grant: a valid passport is expected");
  delete F.visa.answers.idchanged;
  F.visa.job = {applyOn: "2027-09-01"};
  id = L.switchChecks(F, "2027-06-01").find(c => c.key === "passport");
  ok(id.status === "no" && /ends 1 Aug 2027, before you apply/.test(id.why), "permission ending before the application: No: " + id.status + " " + id.why);
  ok(/expired 3 Mar 2026, before you'd apply on 1 Sep 2027/.test(L.switchChecks(F, "2026-12-12").find(c => c.key === "passport").why), "applying months ahead: decided nearer the time");
  ok(L.switchChecks(F, "2027-01-20").find(c => c.key === "passport").why !== "", "still answers");
  F.docs.find(d => d.title === "Passport").expires = "2031-01-01";
  ok(L.switchChecks(F, "2027-01-20").find(c => c.key === "passport").why === "Passport valid until 1 Jan 2031", "an in-date passport");
  ok(L.visa(F).current.type === "dependant" && L.whoOf(F.docs[5]) === "kids", "the children's passports aren't taken as yours");
  eq(L.whoGuess("Ada", F, "passport"), "kids", "a child's name on a passport files it under the children");
  eq(L.whoGuess("Ada", F, "statement"), "me", "but not on a bank statement");
  eq(L.whoGuess("Alex", F, "passport"), "p2", "your partner's");
  // where each document is used
  const u = L.usage(F, F.docs[0].id, "2027-01-20");
  ok(u.some(x => x.tab === "pack" && /Right to live in the UK/.test(x.text)) && u.some(x => /Skilled Worker switch bundle: Current permission/.test(x.text)) && u.some(x => /Fills in your visa details: current visa \(Partner or child/.test(x.text)),
    "a document lists where it's used: " + u.map(x => x.text).join(" | "));
  ok(!u.some(x => /Citizenship bundle/.test(x.text)), "a dependant eVisa isn't offered as proof of settlement");
  const rt = L.pack(F, "2027-01-20").find(i => i.key === "me:status");
  ok(rt && rt.status === "ok" && /until 1 Aug 2027 \(6 months left\)/.test(rt.detail), "the mortgage pack shows your right to live in the UK from the eVisa: " + (rt && rt.detail));
  F.docs.push(mk({kind: "evisa", title: "eVisa ILR", vz: {type: "Indefinite leave to remain", from: "2032-03-20"}}));
  ok(!L.pack(F, "2033-01-20").some(i => i.key === "me:status") && L.visa(F).ilr.granted === "2032-03-20", "settled: no visa item in the pack, and ILR's date fills in");
  ok(L.sameVal("2312", 2312) && L.sameVal("£27,786", 27786) && !L.sameVal(26500, 27786) && L.sameVal("Acme College Ltd", "acme college") && !L.sameVal("2027-01-10", "2027-01-11"), "sameVal");
}


// ---------- every visa check has guidance and a way to answer it
{
  const mk = (o) => Object.assign({id: "g" + Math.random().toString(36).slice(2, 8), files: [{fid: "f", pages: 1}], notes: []}, o);
  const G = {docs: [mk({kind: "passport", title: "Passport", expires: "2030-01-01"})], visa: {job: {soc: "2314"}}, settings: {people: [{id: "me", name: "Sam"}]}};
  const missing = [];
  for (const st of ["switch", "ilr", "cit"]) for (const c of L.visaChecks(G, st, "2026-12-12")) {
    const g = L.guideFor(st, c.key);
    if (!g || !g.ask || !Array.isArray(g.get) || !g.links.every(x => /^https:\/\//.test(x[1]) && x[0])) missing.push(st + ":" + c.key);
  }
  eq(missing, [], "every check in every stage has guidance with official https links");
  const v = L.visa(G), paths = [];
  for (const k of Object.keys(L.ANSWERS)) for (const a of L.ANSWERS[k]) if (a.path) paths.push(a.path);
  ok(paths.every(p => /^(current|job|english|family|sw|ilr|cit|answers)\.[a-zA-Z0-9]+$/.test(p)), "answers write only to visa details");
  ok(L.answersFor("switch", "suit-history", v)[0].path === "answers.history" && L.answersFor("switch", "sponsor", v)[0].t === "yn", "suitability and sponsor checks have Yes/No answers");
  ok(L.answersFor("ilr", "period", v).some(a => a.path === "answers.table3") && !L.answersFor("ilr", "period", {job: {soc: "1111"}}).some(a => a.path === "answers.table3"), "Table 3 is asked only for education codes");
  ok(!L.answersFor("switch", "job", {job: {soc: "2312"}}).some(a => a.path === "answers.soc"), "a code the app already knows isn't asked about");
  // an explicit No counts as No, not "not checked yet"
  G.visa.answers = {sponsor: "no"};
  const sp = L.switchChecks(G, "2026-12-12").find(c => c.key === "sponsor");
  ok(sp.status === "no" && !sp.miss && /isn't on the register/.test(sp.why), "employer not on the register: a real No");
  G.visa.answers = {sponsor: "yes"}; G.visa.job.sponsorChecked = "2026-12-12";
  ok(L.switchChecks(G, "2026-12-12").find(c => c.key === "sponsor").status === "go", "on the register: Go");
  G.visa.notes = {"switch:sponsor": "Checked the 5 Dec register"};
  ok(/Your notes:\n- Checked the 5 Dec register/.test(L.bundleText(G, "switch", L.bundle(G, "switch", "2026-12-12"), L.decide(L.switchChecks(G, "2026-12-12"), L.bundle(G, "switch", "2026-12-12")))), "notes go in the bundle's contents list");
}



// ---------- the family's apps: what Safe Keeping shares and what it makes of theirs
{
  const mk = (o) => Object.assign({id: "p" + Math.random().toString(36).slice(2, 8), files: [{fid: "f", pages: 1}], notes: [], who: "me"}, o);
  const P = {docs: [mk({kind: "mot", title: "MOT certificate", expires: "2027-03-02"}), mk({kind: "insurance", title: "Car insurance", about: "car Toyota Corolla", expires: "2027-01-31"}),
    mk({kind: "evisa", title: "eVisa", expires: "2027-08-01", vz: {type: "Dependant partner", to: "2027-08-01"}}), mk({kind: "insurance", title: "Home contents", about: "home contents", expires: "2027-05-01"})],
    settings: {people: [{id: "me", name: "Sam", mortgage: true}]}, visa: {}, jobs: [], done: {}, mute: {}, pending: []};
  const o = L.linkOut(P, "2026-12-12");
  ok(o.kind === "safe-keeping" && o.v === 3 && o.car.mot === "2027-03-02" && o.car.insurance === "2027-01-31" && !o.car.v5c && o.reside.until === "2027-08-01" && o.reside.monthsLeft === 7, "the summary says what's held: car papers, right to reside");
  ok(o.renewals.some(r => r.title === "Home contents") && !o.renewals.some(r => r.kind === "evisa") && !JSON.stringify(o).includes("vz"), "renewals listed; no document contents or visa readings shared");
  P.peers = {dg20care: {ok: true, at: 1, data: {kind: "dg20-care", car: "Corolla", dates: {mot: "2027-03-02", insurance: "2027-02-14", tax: "2027-04-01"}}},
    foreverhome: {ok: true, at: 1, data: {kind: "forever-home", journey: {done: 4, total: 9, next: "Mortgage in principle"}, needs: {packBy: "2027-01-20", stage: "agreement in principle"}}},
    goldennest: {ok: false, why: "old"}};
  const pv = L.peerView(P, "2026-12-12"), dg = pv.find(p => p.id === "dg20care"), fh = pv.find(p => p.id === "foreverhome"), gn = pv.find(p => p.id === "goldennest");
  ok(dg.state === "linked" && dg.lines.some(l => l.level === "green" && /MOT certificate here, valid to 2 Mar 2027/.test(l.text)), "DG20 Care's MOT date matches the certificate here");
  ok(dg.lines.some(l => l.level === "amber" && /runs to 14 Feb 2027, but the policy here ends 31 Jan 2027/.test(l.text)) && dg.lines.some(l => /V5C/.test(l.text)), "a renewed insurance and the missing logbook are flagged");
  ok(dg.jobs.some(j => /renewed car insurance/.test(j.title) && j.due === "2027-02-15"), "and a job to add the renewal");
  ok(fh.lines.some(l => /mortgage pack by 20 Jan 2027/.test(l.text) && l.level !== "green") && fh.lines.some(l => l.act && l.act.val === "2027-01"), "Forever Home's deadline is checked against the pack, with an offer to set the month");
  ok(gn.state === "old" && !gn.lines.length, "an app not yet updated says so");
  ok(L.allJobs(P, "2026-12-12").some(j => j.key.startsWith("peer:fh:pack:")) && L.allJobs(P, "2026-12-12").some(j => j.key.startsWith("peer:dg:ins:")), "the linked apps' needs reach the Dates list");
  // second checks: what's shared for them, each check on a document, and disagreements surfaced
  const slip = mk({kind: "payslip", title: "Payslip Nov", date: "2026-11-28", pay: {employer: "Acme Ltd", freq: "monthly", payDate: "2026-11-28", gross: 2500, net: 2010.5, taxCode: "1257L"}});
  const stm = mk({kind: "statement", title: "Northern Bank Nov", from: "2026-11-01", to: "2026-11-30", acct: {bank: "Northern Bank", type: "current", last4: "1234", opening: 100, closing: 812.34, salary: []}});
  const ev = mk({kind: "evisa", title: "eVisa 2", expires: "2028-01-01"});
  P.docs.push(slip, stm, ev); P.drop = {id: "a".repeat(24), pub: {kty: "EC", crv: "P-256", x: "X", y: "Y"}, priv: {d: "secret"}};
  const o3 = L.linkOut(P, "2026-12-12");
  ok(o3.inbox && o3.inbox.id === "a".repeat(24) && !o3.inbox.pub.d && !JSON.stringify(o3).includes("secret"), "Safe Keeping shares its public key only, never the private one");
  ok(o3.verify.some(v => v.ref === slip.id && v.pay.net === 2010.5) && o3.verify.some(v => v.ref === stm.id && v.acct.closing === 812.34) && !o3.verify.some(v => v.kind === "evisa" || v.kind === "mot"), "money and ID facts are listed for a second check; visa papers never");
  ok(!JSON.stringify(o3.verify).includes("1257L"), "only the facts the checks need (no tax code)");
  ok(L.ownCheck(slip, "2026-12-12").ok === true && L.ownCheck(mk({kind: "passport", expires: "2026-01-01"}), "2026-12-12").ok === false && L.ownCheck(mk({kind: "payslip", pay: {}}), "2026-12-12").ok === false, "Safe Keeping's own check: read, the facts there, in date");
  P.peers.goldennest = {ok: true, at: 1, data: {kind: "golden-nest", checks: [{ref: slip.id, ok: true, title: "Matches the pay recorded on 28 Nov 2026", why: []}, {ref: stm.id, ok: false, title: "Closing balance £812.34; Golden Nest has £700.00 for that day", why: ["£112.34 apart"]}, {ref: "gone", ok: false, title: "x"}]}};
  const cs = L.docChecks(P, slip, "2026-12-12");
  ok(cs.length === 2 && cs[1].by === "Golden Nest" && cs[1].ok === true && L.checkSum(cs).level === "green", "a payslip checked by Safe Keeping and Golden Nest is double-checked");
  ok(L.checkSum(L.docChecks(P, stm, "2026-12-12")).level === "red", "a statement Golden Nest disagrees with is flagged");
  const gv = L.peerView(P, "2026-12-12").find(p => p.id === "goldennest");
  ok(gv.lines.some(l => l.level === "red" && /doesn't agree with Northern Bank Nov: Closing balance £812.34/.test(l.text) && l.act.t === "open" && l.act.val === stm.id) && gv.lines.some(l => l.level === "green" && /checked 1 document/.test(l.text)) && !gv.lines.some(l => /\bx\b/.test(l.text)), "Golden Nest's disagreement shows on Home, with a link to the document");
  // the sending app's check, and both readings compared
  const sent = Object.assign({}, slip, {id: "s1", peerUpload: L.peerCheck({ok: true, title: "Matches the pay recorded", why: [], sha: "f".repeat(64), facts: {kind: "payslip", date: "2026-11-28", pay: {payDate: "2026-11-28", net: 2100.5}}, at: 5}, "goldennest")});
  const cs2 = L.docChecks(P, sent, "2026-12-12");
  ok(cs2.some(c => /Golden Nest \(when it was sent\)/.test(c.by) && c.ok === true) && cs2.some(c => c.by === "Both readings" && c.ok === false && /net pay: £2100.50 vs £2010.50/.test(c.why[0])), "the two readings are compared: a different net pay is caught");
  const bad = L.peerCheck({ok: "yes", title: "<img src=x onerror=alert(1)>".repeat(20), why: ["a".repeat(500)], sha: "nothex", facts: {kind: "evil", pay: {net: "1"}}}, "goldennest");
  ok(bad.ok === null && bad.title.length === 160 && bad.why[0].length === 240 && bad.sha === "" && bad.facts.kind === "other" && bad.facts.pay.net === null, "another app's check is trimmed and typed; it can't claim a pass with a wrong value");
}

// ---------- the drop box: end-to-end encryption from the PC to the phone
const dropTests = (async () => {
  const phone = await L.dropKeys(), other = await L.dropKeys();
  ok(phone.priv.d && !phone.pub.d && /^[0-9a-f]{24}$/.test(phone.id), "the phone keeps the private key; only the public key is published");
  const data = new Uint8Array(300000).map((_, i) => (i * 31) % 251);
  const {item, ct} = await L.dropSeal(phone.pub, phone.id, data, {name: "Payslip Dec.pdf", type: "application/pdf"});
  ok(!JSON.stringify(item).includes("Payslip") && ct.length === data.length + 16, "the stored item hides the name; the ciphertext carries a tag");
  const got = await L.dropOpen(phone.priv, item, ct);
  ok(got.meta.name === "Payslip Dec.pdf" && got.meta.type === "application/pdf" && got.bytes.length === data.length && got.bytes.every((b, i) => b === data[i]), "the phone opens it exactly");
  let refused = 0;
  try { await L.dropOpen(other.priv, item, ct); } catch (e) { refused++; }
  const bent = ct.slice(); bent[1000] ^= 1;
  try { await L.dropOpen(phone.priv, item, bent); } catch (e) { refused++; }
  try { await L.dropOpen(phone.priv, Object.assign({}, item, {id: "0".repeat(24)}), ct); } catch (e) { refused++; }
  eq(refused, 3, "another key, a changed byte or a changed id is refused");
  const odd = await L.dropSeal(phone.pub, phone.id, new Uint8Array([1, 2, 3]), {name: "x.exe", type: "application/x-msdownload"});
  eq((await L.dropOpen(phone.priv, odd.item, odd.ct)).meta.type, "", "an unexpected file type isn't passed on");
  // a document sealed by Forever Home or Golden Nest (their shared DC.seal, same format): opened with that app's check
  const DCsrc = require("fs").readFileSync(require("path").join(__dirname, "doccheck.js"), "utf8");
  const DC = new Function(DCsrc + "\nreturn DC;")();
  const pdoc = new Uint8Array(5000).map((_, i) => i % 7), sha = await DC.sha256(pdoc);
  const sealed = await DC.seal(phone.pub, phone.id, pdoc, {name: "Payslip.pdf", type: "application/pdf", from: "goldennest", check: {ok: false, title: "Net pay differs", why: ["£10 apart"], sha, facts: {kind: "payslip", pay: {net: 1}}}});
  const op = await L.dropOpen(phone.priv, sealed.item, sealed.ct);
  ok(op.meta.from === "goldennest" && op.meta.check.ok === false && op.meta.check.sha === sha && op.bytes.length === 5000, "Golden Nest's sealed document opens here with its check and fingerprint");
  const fake = await DC.seal(phone.pub, phone.id, pdoc, {name: "x.pdf", type: "application/pdf", from: "dg20care"});
  ok((await L.dropOpen(phone.priv, fake.item, fake.ct)).meta.from === "", "only Forever Home and Golden Nest can be named as the sender");
  const parts = Math.ceil(L.b64e(ct).length / L.DROP_PART);
  ok(parts >= 1 && L.b64d(L.b64e(ct)).every((b, i) => b === ct[i]), "base64 parts round-trip (" + parts + " part" + (parts === 1 ? "" : "s") + ")");
})();

dropTests.then(() => {

// credit reports reach the other apps even when filed as "other", with what Claude's reading found (numbers removed)
{
  const ix = {docs: [
    {id: "c1", kind: "other", title: "Experian credit report", date: "2026-12-02", notes: [{level: "green", text: "No missed payments"}, {level: "amber", text: "Old address at 12 Some Road still linked; account 12345678 closed"}]},
    {id: "c2", kind: "creditreport", title: "Credit report", issuer: "Equifax", date: "2026-11-20"},
    {id: "o1", kind: "other", title: "Gym membership", date: "2026-12-01"},
    {id: "v1", kind: "evisa", title: "eVisa credit", date: "2026-12-01"}], visa: {}, settings: {}};
  const v = L.verifyList(ix, "2026-12-13");
  const c1 = v.find(x => x.ref === "c1");
  ok(c1 && c1.kind === "creditreport" && v.some(x => x.ref === "c2") && !v.some(x => x.ref === "o1" || x.ref === "v1"), "a credit report filed as other is shared as a credit report; other docs and visa papers aren't");
  ok(c1.findings.length === 2 && c1.findings[0].level === "green" && !/12345678/.test(c1.findings[1].text), "its findings go with it, long numbers removed");
  ok(v.find(x => x.ref === "c2").findings.length === 0 && v.find(x => x.ref === "c2").findings !== undefined, "a report with no notes shares an empty list");
}
console.log(`logic: ${pass} passed, ${fail} failed`);
if (fail) process.exit(1);
}).catch(e => { console.log('FAIL: drop tests threw', e); process.exitCode = 1; });
