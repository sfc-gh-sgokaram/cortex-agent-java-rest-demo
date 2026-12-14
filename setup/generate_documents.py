"""
Generates sample (fictitious) collateral agreement PDFs for the PTA demo.
All parties, numbers and terms are synthetic and for demonstration only.

Usage: python3 generate_documents.py   (writes to ./documents)
"""
import json
import os

from reportlab.lib import colors
from reportlab.lib.pagesizes import LETTER
from reportlab.lib.styles import getSampleStyleSheet, ParagraphStyle
from reportlab.lib.units import inch
from reportlab.platypus import (PageBreak, Paragraph, SimpleDocTemplate, Spacer,
                                Table, TableStyle)

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "documents")
os.makedirs(OUT, exist_ok=True)

styles = getSampleStyleSheet()
H1 = ParagraphStyle("H1", parent=styles["Title"], fontSize=16, spaceAfter=10)
H2 = ParagraphStyle("H2", parent=styles["Heading2"], fontSize=12, spaceBefore=10)
P = ParagraphStyle("P", parent=styles["BodyText"], fontSize=10, leading=13, spaceAfter=6)


def table(rows, widths=None):
    t = Table(rows, colWidths=widths, hAlign="LEFT")
    t.setStyle(TableStyle([
        ("GRID", (0, 0), (-1, -1), 0.5, colors.grey),
        ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#DDE6F0")),
        ("FONTSIZE", (0, 0), (-1, -1), 9),
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
    ]))
    return t


def footer(text):
    def _f(canvas, doc):
        canvas.saveState()
        canvas.setFont("Helvetica", 8)
        canvas.drawString(inch, 0.5 * inch, text)
        canvas.drawRightString(7.5 * inch, 0.5 * inch, f"Page {doc.page}")
        canvas.restoreState()
    return _f


def build(filename, title, footer_text, sections):
    story = [Paragraph(title, H1)]
    for sec in sections:
        if sec == "PAGEBREAK":
            story.append(PageBreak())
            continue
        kind, content = sec
        if kind == "h":
            story.append(Paragraph(content, H2))
        elif kind == "p":
            story.append(Paragraph(content, P))
        elif kind == "t":
            story.append(table(content))
            story.append(Spacer(1, 8))
    doc = SimpleDocTemplate(os.path.join(OUT, filename), pagesize=LETTER,
                            leftMargin=inch, rightMargin=inch, topMargin=inch, bottomMargin=inch)
    doc.build(story, onFirstPage=footer(footer_text), onLaterPages=footer(footer_text))


# ---------------------------------------------------------------- 1. Deutsche Bank ISDA + CSA (NY law)
build(
    "DB_ISDA2002_CSA_AGR-DB-2019-0412.pdf",
    "ISDA 2002 Master Agreement and Credit Support Annex (New York Law)",
    "AGR-DB-2019-0412 | Deutsche Bank AG / Northwind Global Allocation Fund, Inc. | SAMPLE - FICTITIOUS",
    [
        ("p", "This Schedule and Credit Support Annex (the \"CSA\") is dated as of <b>March 15, 2019</b> between "
              "<b>Deutsche Bank AG, New York Branch</b> (\"Party A\") and <b>Northwind Global Allocation Fund, Inc.</b>, "
              "acting by Northwind Advisors, LLC as investment adviser (\"Party B\"). Agreement reference: AGR-DB-2019-0412."),
        ("h", "Part 1. Termination Provisions"),
        ("p", "Specified Entity: none. Cross Default applies to Party A with a Threshold Amount of 3% of shareholders' equity; "
              "applies to Party B with a Threshold Amount of USD 50,000,000. Automatic Early Termination does not apply. "
              "Termination Currency is United States Dollars (USD)."),
        ("p", "Additional Termination Event: a decline in Party B's Net Asset Value of more than 25% over any rolling "
              "3-month period, or more than 40% over any rolling 12-month period."),
        ("h", "Part 2. Governing Law and Jurisdiction"),
        ("p", "This Agreement is governed by the laws of the <b>State of New York</b>. Each party submits to the "
              "non-exclusive jurisdiction of the courts of the State of New York and the United States District Court "
              "located in the Borough of Manhattan."),
        "PAGEBREAK",
        ("h", "Paragraph 13. Elections and Variables of the Credit Support Annex"),
        ("p", "(a) Base Currency: USD. Eligible Currency: USD and EUR."),
        ("p", "(b) Credit Support Obligations. The <b>Threshold</b> for Party A is <b>USD 0</b>; the Threshold for Party B is "
              "<b>USD 0</b>. The <b>Minimum Transfer Amount</b> for each party is <b>USD 250,000</b>. Rounding: the Delivery "
              "Amount will be rounded up and the Return Amount rounded down to the nearest integral multiple of USD 10,000. "
              "Independent Amount: not applicable."),
        ("p", "(c) Eligible Collateral and Valuation Percentages (haircuts) are as follows:"),
        ("t", [["Eligible Collateral", "Remaining Maturity", "Valuation Percentage"],
               ["Cash in USD or EUR", "N/A", "100%"],
               ["US Treasury Bills, Notes, Bonds", "< 1 year", "99.5%"],
               ["US Treasury Bills, Notes, Bonds", "1 to 5 years", "98%"],
               ["US Treasury Bills, Notes, Bonds", "5 to 10 years", "96%"],
               ["US Treasury Bills, Notes, Bonds", "> 10 years", "94%"],
               ["German Bunds", "1 to 10 years", "97%"]]),
        ("p", "(d) Valuation and Timing. The <b>Valuation Agent</b> is <b>Party A</b> (Deutsche Bank AG). Valuation Date "
              "means each Local Business Day. Valuation Time is the close of business in New York on the Local Business Day "
              "before the Valuation Date. Notification Time is <b>1:00 p.m. New York time</b>. Transfers notified by the "
              "Notification Time settle on the same Local Business Day (T+0); otherwise T+1."),
        ("p", "(e) Interest Rate on cash collateral: USD cash earns the Federal Funds Overnight Rate (Effective FFR); "
              "EUR cash earns the euro short-term rate (EUR STR) minus 0.10%, which may be negative. Interest is "
              "transferred monthly on the third Local Business Day of each month."),
        ("p", "(f) Dispute Resolution: the disputing party must notify by 1:00 p.m. on the Local Business Day following "
              "the demand. Disputed amounts are recalculated using the mid-market quotations from four Reference Market-makers."),
        "PAGEBREAK",
        ("h", "Paragraph 13 (continued). Custodian and Portfolios"),
        ("p", "Party B's Custodian is <b>State Street Bank and Trust Company</b>. Party A may hold Posted Collateral in its "
              "own name and re-hypothecation by Party A is permitted. Party B is not permitted to re-hypothecate."),
        ("p", "The following Northwind portfolios are covered under this Agreement: <b>NAM-GA-001</b> (Global Allocation "
              "Fund) and <b>NAM-GA-002</b> (Global Allocation V.I. Fund)."),
        ("p", "Contact for collateral calls: Deutsche Bank Collateral Management, New York, collateral.ny@db-sample.com. "
              "Northwind Post Trade Accounting - Collateral Operations, pta-collateral@nam-sample.com."),
    ],
)

# ---------------------------------------------------------------- 2. Barclays Credit Support Deed (English law)
build(
    "BARC_2016_VM_CSA_EnglishLaw_AGR-BARC-2021-0087.pdf",
    "2016 Credit Support Annex for Variation Margin (VM) - English Law",
    "AGR-BARC-2021-0087 | Barclays Bank PLC / Northwind Strategic Income Opportunities | SAMPLE - FICTITIOUS",
    [
        ("p", "This 2016 Credit Support Annex for Variation Margin (VM) supplements the ISDA 2002 Master Agreement dated "
              "<b>June 1, 2021</b> between <b>Barclays Bank PLC</b> (\"Party A\") and <b>Northwind Strategic Income "
              "Opportunities Portfolio</b> (\"Party B\"). Agreement reference: AGR-BARC-2021-0087. This annex operates "
              "by way of <b>title transfer</b>; it is not a security interest."),
        ("h", "Paragraph 11. Elections and Variables"),
        ("p", "(a) Base Currency: <b>GBP</b>. Eligible Currency: GBP, USD and EUR."),
        ("p", "(b) Credit Support Obligations. Threshold: zero for both parties as required by the EMIR margin rules. "
              "<b>Minimum Transfer Amount</b>: <b>GBP 500,000</b> for each party. Rounding: nearest GBP 10,000."),
        ("p", "(c) Eligible Credit Support and Valuation Percentages:"),
        ("t", [["Eligible Credit Support", "Valuation Percentage"],
               ["Cash in GBP, USD, EUR", "100%"],
               ["UK Gilts, remaining maturity up to 5 years", "98%"],
               ["UK Gilts, remaining maturity over 5 years", "95%"],
               ["US Treasuries, remaining maturity up to 5 years", "97%"],
               ["Cash in a currency other than the Termination Currency", "Additional FX haircut of 8%"]]),
        "PAGEBREAK",
        ("h", "Paragraph 11 (continued). Valuation and Timing"),
        ("p", "Calculation Agent: <b>Party A</b> (Barclays Bank PLC). Valuation Date: every Local Business Day in London. "
              "Notification Time: <b>10:00 a.m. London time</b>. Settlement of transfers: Cash on the same day (T+0); "
              "securities on T+1."),
        ("p", "Interest: GBP cash bears interest at SONIA (Sterling Overnight Index Average) flat; USD cash at SOFR flat; "
              "EUR cash at EUR STR flat. Negative interest applies. Interest Payment Date is the second Local Business Day of "
              "each calendar month."),
        ("p", "Dispute Resolution: disputes must be raised no later than the close of business on the Local Business Day "
              "after the transfer is called; the undisputed amount must be transferred regardless."),
        ("h", "Governing Law"),
        ("p", "This annex is governed by and construed in accordance with <b>English law</b>, and the parties submit to "
              "the jurisdiction of the English courts."),
        ("h", "Portfolios and Status"),
        ("p", "Covered Northwind portfolios: <b>NAM-SIO-100</b> and <b>NAM-SIO-200</b>. Status: active and in force. "
              "Amendment No. 1 dated <b>September 30, 2023</b> added US Treasuries as Eligible Credit Support."),
    ],
)

# ---------------------------------------------------------------- 3. Goldman Sachs 2018 IM CSA
build(
    "GS_2018_IM_CSA_AGR-GS-2022-0233.pdf",
    "2018 Credit Support Annex for Initial Margin (IM) - New York Law",
    "AGR-GS-2022-0233 | Goldman Sachs International / Northwind Total Return Fund | SAMPLE - FICTITIOUS",
    [
        ("p", "This 2018 Credit Support Annex for Initial Margin is dated <b>September 1, 2022</b> between <b>Goldman "
              "Sachs International</b> (\"Party A\") and <b>Northwind Total Return Fund</b> (\"Party B\"). Agreement "
              "reference: AGR-GS-2022-0233. It was entered into to satisfy the <b>Phase 6</b> Uncleared Margin Rules (UMR) "
              "requirements effective September 1, 2022."),
        ("h", "Paragraph 13. Elections"),
        ("p", "(a) Base Currency: USD. Initial Margin calculation methodology: <b>ISDA SIMM</b> (Standard Initial Margin "
              "Model), version as published by ISDA from time to time."),
        ("p", "(b) IM Threshold: <b>USD 50,000,000</b> per party, allocated across the Northwind fund family on a group basis. "
              "Minimum Transfer Amount: <b>USD 500,000</b> (combined with the VM MTA)."),
        ("p", "(c) Segregation: Posted Initial Margin must be held at a third-party custodian in a segregated account. "
              "Party A's custodian is <b>The Bank of New York Mellon</b>; Party B's custodian is <b>JPMorgan Chase Bank, N.A.</b> "
              "Re-hypothecation of Initial Margin is <b>prohibited</b>."),
        "PAGEBREAK",
        ("p", "(d) Eligible Collateral for Initial Margin and haircuts follow the regulatory schedule:"),
        ("t", [["Eligible Collateral", "Haircut"],
               ["US Treasuries, residual maturity up to 1 year", "0.5%"],
               ["US Treasuries, residual maturity 1 to 5 years", "2%"],
               ["US Treasuries, residual maturity over 5 years", "4%"],
               ["G7 sovereign debt (AA- or better)", "4%"],
               ["Main index equities (S&P 500)", "15%"],
               ["Currency mismatch add-on", "8%"]]),
        ("p", "(e) Cash is not Eligible Collateral for Initial Margin under this annex."),
        ("p", "(f) Notification Time: <b>12:00 noon New York time</b>. Settlement: T+1 for securities. The Calculation "
              "Agent for each party is that party itself (two-way SIMM calculations); differences above 10% trigger the "
              "dispute process."),
        ("h", "Governing Law and Status"),
        ("p", "Governed by the laws of the State of New York. Covered Northwind portfolios: <b>NAM-TRF-010</b>. Status: active."),
    ],
)

# ---------------------------------------------------------------- 4. JPMorgan GMRA 2011 (terminated)
build(
    "JPM_GMRA2011_AGR-JPM-2017-0158.pdf",
    "Global Master Repurchase Agreement (GMRA 2011 Version) - Annex I",
    "AGR-JPM-2017-0158 | J.P. Morgan Securities plc / Northwind Liquidity Funds | SAMPLE - FICTITIOUS",
    [
        ("p", "This Global Master Repurchase Agreement (2011 version) is dated <b>April 10, 2017</b> between <b>J.P. Morgan "
              "Securities plc</b> (\"Party A\") and <b>Northwind Liquidity Funds - TempFund</b> (\"Party B\"). Agreement "
              "reference: AGR-JPM-2017-0158."),
        ("h", "Annex I. Supplemental Terms"),
        ("p", "(a) Base Currency: USD. Margin Transfers: Net Exposure is calculated daily. Margin Ratio for US Treasury "
              "Purchased Securities is <b>102%</b>; for Agency MBS is <b>105%</b>."),
        ("p", "(b) Minimum Transfer Amount for Margin: <b>USD 100,000</b>. Margin Transfers called before <b>11:00 a.m. "
              "New York time</b> are due the same Business Day."),
        ("p", "(c) Interest on cash margin at the Overnight Bank Funding Rate (OBFR)."),
        ("p", "(d) Party B acts as Buyer only. Party A is the Seller in all Transactions. Substitution of Purchased "
              "Securities is permitted with two Business Days' notice."),
        "PAGEBREAK",
        ("h", "Termination"),
        ("p", "By notice dated <b>December 31, 2024</b>, Party B terminated this Agreement in accordance with Paragraph 18. "
              "All outstanding Transactions matured on or before January 15, 2025. Status: <b>TERMINATED</b>. "
              "Agreement AGR-JPM-2017-0158 has been replaced by a tri-party repo arrangement with BNY Mellon as tri-party agent."),
        ("h", "Governing Law"),
        ("p", "This Agreement is governed by English law. Covered Northwind portfolios: <b>NAM-LIQ-TF1</b>."),
    ],
)

# Document-level metadata (loaded into PTA.DOCS.AGREEMENT_METADATA)
metadata = [
    {"DOCUMENT_NAME": "DB_ISDA2002_CSA_AGR-DB-2019-0412.pdf", "AGREEMENT_ID": "AGR-DB-2019-0412",
     "AGREEMENT_TYPE": "ISDA_CSA", "AGREEMENT_STATUS": "ACTIVE", "PORTFOLIOS": "NAM-GA-001,NAM-GA-002",
     "BROKER_TICKER": "DB", "BROKER_CODE": "DBAG-NY", "AGREEMENT_NAME": "Deutsche Bank ISDA 2002 / NY CSA - Global Allocation"},
    {"DOCUMENT_NAME": "BARC_2016_VM_CSA_EnglishLaw_AGR-BARC-2021-0087.pdf", "AGREEMENT_ID": "AGR-BARC-2021-0087",
     "AGREEMENT_TYPE": "VM_CSA", "AGREEMENT_STATUS": "ACTIVE", "PORTFOLIOS": "NAM-SIO-100,NAM-SIO-200",
     "BROKER_TICKER": "BCS", "BROKER_CODE": "BARC-LDN", "AGREEMENT_NAME": "Barclays 2016 VM CSA (English Law) - Strategic Income"},
    {"DOCUMENT_NAME": "GS_2018_IM_CSA_AGR-GS-2022-0233.pdf", "AGREEMENT_ID": "AGR-GS-2022-0233",
     "AGREEMENT_TYPE": "IM_CSA", "AGREEMENT_STATUS": "ACTIVE", "PORTFOLIOS": "NAM-TRF-010",
     "BROKER_TICKER": "GS", "BROKER_CODE": "GSI-LDN", "AGREEMENT_NAME": "Goldman Sachs 2018 IM CSA - Total Return Fund"},
    {"DOCUMENT_NAME": "JPM_GMRA2011_AGR-JPM-2017-0158.pdf", "AGREEMENT_ID": "AGR-JPM-2017-0158",
     "AGREEMENT_TYPE": "GMRA", "AGREEMENT_STATUS": "TERMINATED", "PORTFOLIOS": "NAM-LIQ-TF1",
     "BROKER_TICKER": "JPM", "BROKER_CODE": "JPMS-PLC", "AGREEMENT_NAME": "J.P. Morgan GMRA 2011 - Liquidity Funds TempFund"},
]
with open(os.path.join(OUT, "agreement_metadata.json"), "w") as f:
    json.dump(metadata, f, indent=2)
print("Generated:", sorted(os.listdir(OUT)))
