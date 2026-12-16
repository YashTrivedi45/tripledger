package app.tripledger.export.infrastructure;

import app.tripledger.export.application.ExportData;
import app.tripledger.export.application.WorkbookRenderer;
import app.tripledger.export.domain.SheetText;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * The 10-sheet workbook (docs/ARCHITECTURE.md §13). Balances and totals are Excel formulas over the registers, so
 * anyone can see how each figure is made; the "Ledger" columns hold what the server's ledger says, and every check
 * cell compares the two. After writing, the file is reopened, every formula evaluated, and each result compared with
 * the ledger: any difference is reported and the workbook is not published.
 */
@ApplicationScoped
class PoiWorkbookRenderer implements WorkbookRenderer {

    static final String DASHBOARD = "Dashboard";
    static final String MEMBERS = "Members";
    static final String CHAT = "Chat History";
    static final String COLLECTIONS = "Collections";
    static final String EXPENSES = "Expense Register";
    static final String BALANCES = "Individual Balances";
    static final String FUND = "Common Fund Ledger";
    static final String PLAN = "Settlement Plan";
    static final String PAYMENTS = "Payment History";
    static final String AUDIT = "Audit Log";

    static final String CONFIRMED = "\"CONFIRMED\"";
    private static final double TOLERANCE = 0.005;

    /** Dashboard rows (1-based) of the figures, in {@link #FIGURES} order. */
    static final int FIRST_FIGURE_ROW = 2;

    static final String[] FIGURES = {
        "Total expenses",
        "Paid personally by members",
        "Total of everyone's shares",
        "Fund collected",
        "Fund spent",
        "Fund balance",
        "Total receivable (owed to members)",
        "Total payable (owed by members)"
    };

    @Override
    public Rendered render(ExportData data) {
        byte[] first;
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            new Writer(wb, data).write();
            first = bytes(wb);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // Reopen what was written, evaluate every formula, and compare with the ledger.
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(first))) {
            XSSFFormulaEvaluator.evaluateAllFormulaCells(wb);
            List<String> mismatches = check(wb, data);
            wb.setForceFormulaRecalculation(true);
            return new Rendered(bytes(wb), mismatches);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- checking --------------------------------------------------------------------------------------------------

    static List<String> check(Workbook wb, ExportData data) {
        List<String> out = new ArrayList<>();
        // Any formula that failed to evaluate.
        for (Sheet sheet : wb) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.ERROR) {
                        out.add(sheet.getSheetName() + "!" + new CellReference(cell).formatAsString(false)
                                + " is an error");
                    }
                }
            }
        }
        Sheet dash = wb.getSheet(DASHBOARD);
        ExportData.Totals t = data.ledger();
        BigDecimal[] expected = {
            t.totalExpenses(),
            t.paidPersonally(),
            t.totalShares(),
            t.fundCollected(),
            t.fundSpent(),
            t.fundBalance(),
            t.totalReceivable(),
            t.totalPayable()
        };
        for (int i = 0; i < FIGURES.length; i++) {
            Row row = dash.getRow(FIRST_FIGURE_ROW - 1 + i);
            compare(out, FIGURES[i], number(row.getCell(1)), expected[i]);
        }
        String reconciliation =
                text(dash.getRow(FIRST_FIGURE_ROW - 1 + FIGURES.length + 1).getCell(1));
        if (!"OK".equals(reconciliation)) {
            out.add("Reconciliation check says " + reconciliation);
        }
        Sheet bal = wb.getSheet(BALANCES);
        for (int i = 0; i < data.members().size(); i++) {
            ExportData.MemberRow m = data.members().get(i);
            Row row = bal.getRow(1 + i);
            compare(out, m.label() + " contributed", number(row.getCell(1)), m.ledgerContributed());
            compare(out, m.label() + " paid", number(row.getCell(2)), m.ledgerPaid());
            compare(out, m.label() + " share", number(row.getCell(3)), m.ledgerShare());
            compare(out, m.label() + " settled", number(row.getCell(4)), m.ledgerSettled());
            compare(out, m.label() + " net", number(row.getCell(5)), m.ledgerNet());
        }
        Sheet fund = wb.getSheet(FUND);
        for (int i = 0; i < data.fund().size(); i++) {
            Row row = fund.getRow(1 + i);
            compare(
                    out,
                    "Fund ledger row " + (i + 2),
                    number(row.getCell(5)),
                    data.fund().get(i).recordedBalance());
        }
        if (!data.fund().isEmpty()) {
            compare(
                    out,
                    "Fund closing balance",
                    number(fund.getRow(data.fund().size()).getCell(5)),
                    t.fundBalance());
        }
        return out;
    }

    private static void compare(List<String> out, String what, double actual, BigDecimal expected) {
        if (Double.isNaN(actual) || Math.abs(actual - expected.doubleValue()) >= TOLERANCE) {
            out.add(what + ": workbook " + actual + ", ledger " + expected.toPlainString());
        }
    }

    private static double number(Cell c) {
        if (c == null) {
            return Double.NaN;
        }
        CellType type = c.getCellType() == CellType.FORMULA ? c.getCachedFormulaResultType() : c.getCellType();
        return type == CellType.NUMERIC ? c.getNumericCellValue() : Double.NaN;
    }

    private static String text(Cell c) {
        if (c == null) {
            return "";
        }
        CellType type = c.getCellType() == CellType.FORMULA ? c.getCachedFormulaResultType() : c.getCellType();
        return type == CellType.STRING ? c.getStringCellValue() : "";
    }

    private static byte[] bytes(Workbook wb) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        return out.toByteArray();
    }

    static String q(String sheet) {
        return "'" + sheet.replace("'", "''") + "'";
    }

    static String col(int index) {
        return CellReference.convertNumToColString(index);
    }

    /** {@code 'Sheet'!$C$2:$C$9}: rows 2..last of one column (at least row 2, so an empty table still works). */
    static String range(String sheet, int colIndex, int rows) {
        String c = col(colIndex);
        return q(sheet) + "!$" + c + "$2:$" + c + "$" + Math.max(2, rows + 1);
    }

    // ---- writing ---------------------------------------------------------------------------------------------------

    private static final class Writer {
        private final XSSFWorkbook wb;
        private final ExportData d;
        private final ZoneId zone;
        private final CellStyle header;
        private final CellStyle money;
        private final CellStyle moneyBold;
        private final CellStyle dateTime;
        private final CellStyle date;
        private final CellStyle bold;
        private final CellStyle wrap;

        Writer(XSSFWorkbook wb, ExportData d) {
            this.wb = wb;
            this.d = d;
            this.zone = d.info().zone();
            var fmt = wb.createDataFormat();
            String moneyFormat = "INR".equals(d.info().currency())
                    ? "\"₹\"#,##0.00;-\"₹\"#,##0.00"
                    : "#,##0.00 \"" + d.info().currency().replaceAll("[^A-Z]", "") + "\"";
            Font boldFont = wb.createFont();
            boldFont.setBold(true);
            header = wb.createCellStyle();
            header.setFont(boldFont);
            header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setBorderBottom(BorderStyle.THIN);
            header.setWrapText(true);
            money = wb.createCellStyle();
            money.setDataFormat(fmt.getFormat(moneyFormat));
            moneyBold = wb.createCellStyle();
            moneyBold.cloneStyleFrom(money);
            moneyBold.setFont(boldFont);
            dateTime = wb.createCellStyle();
            dateTime.setDataFormat(fmt.getFormat("yyyy-mm-dd hh:mm"));
            date = wb.createCellStyle();
            date.setDataFormat(fmt.getFormat("yyyy-mm-dd"));
            bold = wb.createCellStyle();
            bold.setFont(boldFont);
            wrap = wb.createCellStyle();
            wrap.setWrapText(true);
        }

        void write() {
            // Sheets in the order the workbook shows them; formulas may refer to sheets made later.
            Sheet dash = wb.createSheet(DASHBOARD);
            Sheet members = wb.createSheet(MEMBERS);
            Sheet chat = wb.createSheet(CHAT);
            Sheet collections = wb.createSheet(COLLECTIONS);
            Sheet expenses = wb.createSheet(EXPENSES);
            Sheet balances = wb.createSheet(BALANCES);
            Sheet fund = wb.createSheet(FUND);
            Sheet plan = wb.createSheet(PLAN);
            Sheet payments = wb.createSheet(PAYMENTS);
            Sheet audit = wb.createSheet(AUDIT);
            collections(collections);
            expenses(expenses);
            payments(payments);
            balances(balances);
            members(members);
            fund(fund);
            plan(plan);
            chat(chat);
            audit(audit);
            dashboard(dash);
            wb.setActiveSheet(0);
        }

        // 1 -----------------------------------------------------------------------------------------------------------
        private void dashboard(Sheet s) {
            headers(s, "Figure", "Workbook (formulas)", "Ledger", "Check");
            int nm = d.members().size();
            int lastBal = Math.max(2, nm + 1);
            int ne = d.expenses().size();
            int nc = d.contributions().size();
            int np = d.payments().size();
            String confirmedExpense = range(EXPENSES, 3, ne) + "," + CONFIRMED;
            String[] formulas = {
                "SUMIFS(" + range(EXPENSES, 4, ne) + "," + confirmedExpense + ")",
                "SUM(" + q(BALANCES) + "!$C$2:$C$" + lastBal + ")",
                "SUM(" + q(BALANCES) + "!$D$2:$D$" + lastBal + ")",
                "SUMIFS(" + range(COLLECTIONS, 2, nc) + "," + range(COLLECTIONS, 5, nc) + "," + CONFIRMED + ")",
                "SUMIFS(" + range(EXPENSES, 5, ne) + "," + confirmedExpense + ")+SUMIFS(" + range(PAYMENTS, 4, np)
                        + "," + range(PAYMENTS, 1, np) + "," + quote(SheetText.exact(SheetText.FUND)) + ","
                        + range(PAYMENTS, 6, np) + "," + CONFIRMED + ")",
                "B5-B6",
                "SUMIF(" + q(BALANCES) + "!$F$2:$F$" + lastBal + ",\">0\")",
                "-SUMIF(" + q(BALANCES) + "!$F$2:$F$" + lastBal + ",\"<0\")"
            };
            ExportData.Totals t = d.ledger();
            BigDecimal[] ledger = {
                t.totalExpenses(),
                t.paidPersonally(),
                t.totalShares(),
                t.fundCollected(),
                t.fundSpent(),
                t.fundBalance(),
                t.totalReceivable(),
                t.totalPayable()
            };
            for (int i = 0; i < FIGURES.length; i++) {
                int r = FIRST_FIGURE_ROW - 1 + i;
                Row row = s.createRow(r);
                row.createCell(0).setCellValue(FIGURES[i]);
                formula(row, 1, formulas[i], money);
                money(row, 2, ledger[i]);
                int excelRow = r + 1;
                formula(row, 3, "IF(ABS(B" + excelRow + "-C" + excelRow + ")<0.005,\"OK\",\"MISMATCH\")", bold);
            }
            int r = FIRST_FIGURE_ROW - 1 + FIGURES.length + 1;
            Row rec = s.createRow(r);
            rec.createCell(0).setCellValue("Reconciliation: receivable − payable = fund balance");
            formula(rec, 1, "IF(ABS(B8-B9-B7)<0.005,\"OK\",\"MISMATCH\")", bold);
            Row close = s.createRow(r + 1);
            close.createCell(0).setCellValue("Common fund ledger closing balance");
            if (d.fund().isEmpty()) {
                money(close, 1, BigDecimal.ZERO);
            } else {
                formula(close, 1, q(FUND) + "!$F$" + (d.fund().size() + 1), money);
            }
            money(close, 2, t.fundBalance());
            formula(close, 3, "IF(ABS(B" + (r + 2) + "-C" + (r + 2) + ")<0.005,\"OK\",\"MISMATCH\")", bold);

            int i = r + 3;
            var info = d.info();
            i = info(s, i, "Group", info.groupName());
            i = info(s, i, "Currency", info.currency());
            i = info(s, i, "Status", info.status());
            if (info.startDate() != null) {
                i = info(s, i, "Dates", info.startDate() + (info.endDate() == null ? "" : " to " + info.endDate()));
            }
            i = info(s, i, "Fund holder", info.fundHolder());
            i = info(s, i, "Members", String.valueOf(d.members().size()));
            i = info(
                    s,
                    i,
                    "Settlement plan",
                    "version " + d.plan().version() + ", " + d.plan().status().toLowerCase(java.util.Locale.ROOT)
                            + (d.plan().complete() ? ", all settled" : ""));
            i = info(s, i, "Based on ledger entry", String.valueOf(info.ledgerSeq()));
            Row gen = s.createRow(i++);
            gen.createCell(0).setCellValue("Generated (" + zone.getId() + ")");
            dateTime(gen, 1, info.generatedAt());
            i = info(s, i, "Requested by", info.requestedBy());
            i++;
            i = info(
                    s,
                    i,
                    "About these figures",
                    "Balances are worked out by formulas from the Collections, Expense Register and Payment History"
                            + " sheets, counting confirmed records only. The Ledger column is what TripLedger's ledger"
                            + " says; every Check must read OK. Payments count once the receiver or an admin confirms"
                            + " them: TripLedger does not see bank accounts.");
            if (d.chatTruncated() || d.auditTruncated()) {
                info(
                        s,
                        i,
                        "Note",
                        "The chat history or audit log was longer than this workbook holds; the oldest"
                                + " rows are left out. Balances are not affected.");
            }
            s.setColumnWidth(0, 44 * 256);
            s.setColumnWidth(1, 70 * 256);
            s.setColumnWidth(2, 18 * 256);
            s.setColumnWidth(3, 12 * 256);
            s.createFreezePane(0, 1);
        }

        private int info(Sheet s, int r, String label, String value) {
            Row row = s.createRow(r);
            Cell a = row.createCell(0);
            a.setCellValue(label);
            a.setCellStyle(bold);
            Cell b = row.createCell(1);
            b.setCellValue(SheetText.cell(value));
            b.setCellStyle(wrap);
            return r + 1;
        }

        // 2 -----------------------------------------------------------------------------------------------------------
        private void members(Sheet s) {
            headers(
                    s,
                    "Member",
                    "Role",
                    "Status",
                    "Fund holder",
                    "Joined",
                    "Contributed",
                    "Paid personally",
                    "Share",
                    "Net (+ is owed to them)");
            int r = 1;
            for (ExportData.MemberRow m : d.members()) {
                Row row = s.createRow(r);
                row.createCell(0).setCellValue(m.label());
                row.createCell(1).setCellValue(m.role());
                row.createCell(2).setCellValue(m.status());
                row.createCell(3).setCellValue(m.custodian() ? "Yes" : "");
                dateTime(row, 4, m.joinedAt());
                int ex = r + 1;
                formula(row, 5, q(BALANCES) + "!B" + ex, money);
                formula(row, 6, q(BALANCES) + "!C" + ex, money);
                formula(row, 7, q(BALANCES) + "!D" + ex, money);
                formula(row, 8, q(BALANCES) + "!F" + ex, money);
                r++;
            }
            finish(s, r, 9, new int[] {22, 10, 10, 11, 17, 15, 15, 15, 18});
        }

        // 3 -----------------------------------------------------------------------------------------------------------
        private void chat(Sheet s) {
            headers(s, "#", "Time", "Sender", "Kind", "Text", "Edited", "Deleted");
            int r = 1;
            for (ExportData.ChatRow m : d.chat()) {
                Row row = s.createRow(r++);
                row.createCell(0).setCellValue(m.seq());
                dateTime(row, 1, m.at());
                row.createCell(2).setCellValue(m.sender());
                row.createCell(3).setCellValue(m.kind());
                row.createCell(4).setCellValue(m.text());
                row.createCell(5).setCellValue(m.edited() ? "Yes" : "");
                row.createCell(6).setCellValue(m.deleted() ? "Yes" : "");
            }
            finish(s, r, 7, new int[] {7, 17, 18, 16, 80, 8, 8});
        }

        // 4 -----------------------------------------------------------------------------------------------------------
        private void collections(Sheet s) {
            headers(s, "Date", "Member", "Amount", "Method", "Reference (UTR)", "Status", "Confirmed by", "Note");
            int r = 1;
            for (ExportData.ContributionRow c : d.contributions()) {
                Row row = s.createRow(r++);
                dateTime(row, 0, c.at());
                row.createCell(1).setCellValue(c.member());
                money(row, 2, c.amount());
                row.createCell(3).setCellValue(c.method());
                row.createCell(4).setCellValue(nz(c.reference()));
                row.createCell(5).setCellValue(c.status());
                row.createCell(6).setCellValue(c.confirmedBy());
                row.createCell(7).setCellValue(nz(c.note()));
            }
            finish(s, r, 8, new int[] {17, 20, 14, 14, 18, 12, 18, 40});
        }

        // 5 -----------------------------------------------------------------------------------------------------------
        /** Columns 10, 12, 14… are "Paid: member"; 11, 13, 15… are "Share: member", in member order. */
        private void expenses(Sheet s) {
            List<String> heads = new ArrayList<>(List.of(
                    "Date",
                    "Description",
                    "Category",
                    "Status",
                    "Amount",
                    "Paid from fund",
                    "Split",
                    "Proposed by",
                    "Confirmed by",
                    "Note"));
            for (ExportData.MemberRow m : d.members()) {
                heads.add("Paid: " + m.label());
                heads.add("Share: " + m.label());
            }
            headers(s, heads.toArray(String[]::new));
            int r = 1;
            for (ExportData.ExpenseRow e : d.expenses()) {
                Row row = s.createRow(r++);
                if (e.date() != null) {
                    Cell c = row.createCell(0);
                    c.setCellValue(e.date());
                    c.setCellStyle(date);
                }
                row.createCell(1).setCellValue(e.description());
                row.createCell(2).setCellValue(e.category());
                row.createCell(3).setCellValue(e.status());
                money(row, 4, e.amount());
                money(row, 5, e.paidFromFund());
                row.createCell(6).setCellValue(e.splitType());
                row.createCell(7).setCellValue(e.proposedBy());
                row.createCell(8).setCellValue(e.confirmedBy());
                row.createCell(9).setCellValue(nz(e.note()));
                for (int i = 0; i < d.members().size(); i++) {
                    String label = d.members().get(i).label();
                    BigDecimal paid = e.paidBy().get(label);
                    BigDecimal share = e.shares().get(label);
                    if (paid != null) {
                        money(row, 10 + 2 * i, paid);
                    }
                    if (share != null) {
                        money(row, 11 + 2 * i, share);
                    }
                }
            }
            int[] widths = new int[heads.size()];
            int[] base = {11, 30, 14, 12, 14, 14, 10, 16, 16, 30};
            for (int i = 0; i < widths.length; i++) {
                widths[i] = i < base.length ? base[i] : 14;
            }
            finish(s, r, heads.size(), widths);
        }

        // 6 -----------------------------------------------------------------------------------------------------------
        private void balances(Sheet s) {
            headers(
                    s,
                    "Member",
                    "Contributed",
                    "Paid personally",
                    "Share",
                    "Settled (paid − received)",
                    "Net (workbook)",
                    "Net (ledger)",
                    "Check",
                    "Match key");
            int nc = d.contributions().size();
            int ne = d.expenses().size();
            int np = d.payments().size();
            String status = range(EXPENSES, 3, ne);
            int r = 1;
            for (int i = 0; i < d.members().size(); i++) {
                ExportData.MemberRow m = d.members().get(i);
                Row row = s.createRow(r);
                int ex = r + 1;
                String key = "$I" + ex;
                row.createCell(0).setCellValue(m.label());
                formula(
                        row,
                        1,
                        "SUMIFS(" + range(COLLECTIONS, 2, nc) + "," + range(COLLECTIONS, 1, nc) + "," + key + ","
                                + range(COLLECTIONS, 5, nc) + "," + CONFIRMED + ")",
                        money);
                formula(
                        row,
                        2,
                        "SUMIFS(" + range(EXPENSES, 10 + 2 * i, ne) + "," + status + "," + CONFIRMED + ")",
                        money);
                formula(
                        row,
                        3,
                        "SUMIFS(" + range(EXPENSES, 11 + 2 * i, ne) + "," + status + "," + CONFIRMED + ")",
                        money);
                formula(
                        row,
                        4,
                        "SUMIFS(" + range(PAYMENTS, 4, np) + "," + range(PAYMENTS, 1, np) + "," + key + ","
                                + range(PAYMENTS, 6, np) + "," + CONFIRMED + ")-SUMIFS(" + range(PAYMENTS, 4, np) + ","
                                + range(PAYMENTS, 2, np) + "," + key + "," + range(PAYMENTS, 6, np) + "," + CONFIRMED
                                + ")",
                        money);
                formula(row, 5, "B" + ex + "+C" + ex + "+E" + ex + "-D" + ex, moneyBold);
                money(row, 6, m.ledgerNet());
                formula(row, 7, "IF(ABS(F" + ex + "-G" + ex + ")<0.005,\"OK\",\"MISMATCH\")", bold);
                row.createCell(8).setCellValue(SheetText.exact(m.label()));
                r++;
            }
            Row total = s.createRow(r);
            Cell label = total.createCell(0);
            label.setCellValue("Total");
            label.setCellStyle(bold);
            int last = Math.max(2, r);
            for (int c = 1; c <= 6; c++) {
                String L = col(c);
                formula(total, c, "SUM(" + L + "2:" + L + last + ")", moneyBold);
            }
            finish(s, r, 9, new int[] {22, 15, 15, 15, 18, 16, 16, 10, 4});
            s.setColumnHidden(8, true); // escaped name for exact SUMIFS matching
        }

        // 7 -----------------------------------------------------------------------------------------------------------
        private void fund(Sheet s) {
            headers(
                    s,
                    "Time",
                    "Type",
                    "Member",
                    "Description",
                    "Amount (+ in, − out)",
                    "Balance",
                    "Balance (ledger)",
                    "Check");
            int r = 1;
            for (ExportData.FundRow f : d.fund()) {
                Row row = s.createRow(r);
                int ex = r + 1;
                dateTime(row, 0, f.at());
                row.createCell(1).setCellValue(f.type());
                row.createCell(2).setCellValue(f.member());
                row.createCell(3).setCellValue(nz(f.description()));
                money(row, 4, f.amount());
                formula(row, 5, r == 1 ? "E2" : "F" + (ex - 1) + "+E" + ex, money);
                money(row, 6, f.recordedBalance());
                formula(row, 7, "IF(ABS(F" + ex + "-G" + ex + ")<0.005,\"OK\",\"MISMATCH\")", bold);
                r++;
            }
            finish(s, r, 8, new int[] {17, 14, 18, 34, 16, 16, 16, 9});
        }

        // 8 -----------------------------------------------------------------------------------------------------------
        private void plan(Sheet s) {
            headers(s, "Kind", "From", "To", "Carried out by", "Amount", "Status");
            int r = 1;
            for (ExportData.PlanRow p : d.plan().rows()) {
                Row row = s.createRow(r++);
                row.createCell(0).setCellValue(p.kind());
                row.createCell(1).setCellValue(p.from());
                row.createCell(2).setCellValue(p.to());
                row.createCell(3).setCellValue(p.carriedOutBy());
                money(row, 4, p.amount());
                row.createCell(5).setCellValue(p.status());
            }
            int end = r;
            finish(s, end, 6, new int[] {14, 20, 20, 20, 15, 38});
            Row note = s.createRow(end + 1);
            note.createCell(0)
                    .setCellValue("Plan version " + d.plan().version() + " ("
                            + d.plan().status()
                            + "), from ledger entry " + d.plan().basedOnLedgerSeq() + ", algorithm "
                            + d.plan().algorithm()
                            + (d.plan().complete() ? ". Everyone is settled." : "."));
        }

        // 9 -----------------------------------------------------------------------------------------------------------
        private void payments(Sheet s) {
            headers(
                    s,
                    "Created",
                    "From",
                    "To",
                    "Carried out by",
                    "Amount",
                    "Method",
                    "Status",
                    "Verification",
                    "UTR",
                    "UPI reference",
                    "Recorded by",
                    "Confirmed by",
                    "Confirmed at",
                    "Note");
            int r = 1;
            for (ExportData.PaymentRow p : d.payments()) {
                Row row = s.createRow(r++);
                dateTime(row, 0, p.createdAt());
                row.createCell(1).setCellValue(p.from());
                row.createCell(2).setCellValue(p.to());
                row.createCell(3).setCellValue(p.carriedOutBy());
                money(row, 4, p.amount());
                row.createCell(5).setCellValue(p.method());
                row.createCell(6).setCellValue(p.status());
                row.createCell(7).setCellValue(p.verification());
                row.createCell(8).setCellValue(nz(p.utr()));
                row.createCell(9).setCellValue(nz(p.upiRef()));
                row.createCell(10).setCellValue(p.recordedBy());
                row.createCell(11).setCellValue(p.confirmedBy());
                dateTime(row, 12, p.confirmedAt());
                row.createCell(13).setCellValue(nz(p.note()));
            }
            finish(s, r, 14, new int[] {17, 18, 18, 18, 14, 13, 12, 32, 14, 16, 16, 18, 17, 30});
        }

        // 10 ----------------------------------------------------------------------------------------------------------
        private void audit(Sheet s) {
            headers(s, "Time", "Actor", "Action", "Entity", "Details");
            int r = 1;
            for (ExportData.AuditRow a : d.audit()) {
                Row row = s.createRow(r++);
                dateTime(row, 0, a.at());
                row.createCell(1).setCellValue(a.actor());
                row.createCell(2).setCellValue(a.action());
                row.createCell(3).setCellValue(a.entity());
                row.createCell(4).setCellValue(a.details());
            }
            finish(s, r, 5, new int[] {17, 18, 28, 14, 80});
        }

        // ---- cells --------------------------------------------------------------------------------------------------

        private void headers(Sheet s, String... names) {
            Row row = s.createRow(0);
            for (int i = 0; i < names.length; i++) {
                Cell c = row.createCell(i);
                c.setCellValue(names[i]);
                c.setCellStyle(header);
            }
        }

        /** Freeze the header, filter the table, set column widths (in characters). */
        private void finish(Sheet s, int rows, int cols, int[] widths) {
            s.createFreezePane(0, 1);
            if (rows > 1) {
                s.setAutoFilter(new CellRangeAddress(0, rows - 1, 0, cols - 1));
            }
            for (int i = 0; i < widths.length; i++) {
                s.setColumnWidth(i, Math.min(255, widths[i]) * 256);
            }
        }

        private void money(Row row, int col, BigDecimal v) {
            Cell c = row.createCell(col);
            c.setCellValue(v == null ? 0 : v.doubleValue());
            c.setCellStyle(money);
        }

        private void formula(Row row, int col, String f, CellStyle style) {
            Cell c = row.createCell(col);
            c.setCellFormula(f);
            c.setCellStyle(style);
        }

        private void dateTime(Row row, int col, Instant at) {
            if (at == null) {
                return;
            }
            Cell c = row.createCell(col);
            c.setCellValue(LocalDateTime.ofInstant(at, zone));
            c.setCellStyle(dateTime);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** A string literal inside a formula. */
    static String quote(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
