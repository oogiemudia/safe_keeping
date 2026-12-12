#!/usr/bin/env python3
"""Makes the test PDFs: a 200-page bank statement with its own text, and a 30-page scan with none.
Every name and figure is made up. Run: python3 tests/make_fixtures.py"""
from pathlib import Path
from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas

OUT = Path(__file__).resolve().parent / "fixtures"
OUT.mkdir(exist_ok=True)

def statement(path, pages=200):
    c = canvas.Canvas(str(path), pagesize=A4)
    bal = 1204.50
    for n in range(1, pages + 1):
        month = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][(n - 1) * 12 // pages]
        c.setFont("Helvetica-Bold", 14); c.drawString(50, 800, "NORTHERN BANK  Current account statement")
        c.setFont("Helvetica", 10); c.drawString(50, 782, "Account holder: Sam Example   Account ending 1111   %s 2026" % month)
        y = 750
        for k in range(24):
            amt = 2010.50 if k == 0 and n % 17 == 1 else round(12.34 + (n * 7 + k * 13) % 90, 2)
            who = "ACME LTD SALARY" if amt == 2010.50 else ["TESCO STORES", "TFL TRAVEL", "COUNCIL TAX DD", "PHONE CO", "CLEARPAY"][k % 5]
            bal = bal + amt if amt == 2010.50 else bal - amt
            c.drawString(50, y, "%02d %s 2026" % (1 + k % 28, month)); c.drawString(150, y, who); c.drawRightString(470, y, "%.2f" % amt); c.drawRightString(550, y, "%.2f" % bal)
            y -= 26
        c.setFont("Helvetica", 8); c.drawCentredString(300, 40, "Page %d of %d" % (n, pages))
        c.showPage()
    c.save()

def scan(path, pages=30):
    c = canvas.Canvas(str(path), pagesize=A4)
    for n in range(1, pages + 1):
        c.setFillGray(0.85); c.rect(40, 700, 515, 100, fill=1, stroke=0)
        for k in range(20): c.setFillGray(0.3); c.rect(50, 660 - k * 28, 300 + (k * 37 % 160), 10, fill=1, stroke=0)
        c.showPage()
    c.save()

statement(OUT / "statement-200.pdf")
scan(OUT / "scan-30.pdf")
print("made", [p.name for p in OUT.iterdir()])
