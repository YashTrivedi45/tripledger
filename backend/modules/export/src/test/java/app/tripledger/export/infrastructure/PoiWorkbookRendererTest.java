package app.tripledger.export.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.export.application.ExportData;
import app.tripledger.export.application.WorkbookRenderer;
import app.tripledger.export.domain.SheetText;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** The workbook's formulas must reproduce the ledger, including for names Excel would read as wildcards. */
class PoiWorkbookRendererTest {

    static final String YASH = "Yash";
    static final String RAVI = "Ravi*bhai";
    static final String KEDAR = "~Kedar";
    static final String MAYUR = ">5 Mayur";
    static final Instant T = Instant.parse("2026-12-20T10:00:00Z");

    static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    static ExportData data(BigDecimal mayurNet) {
        List<ExportData.MemberRow> members = List.of(
                member(YASH, "1000.00", "0.00", "525.00", "100.00", "575.00"),
                member(RAVI, "1000.00", "900.00", "525.00", "-100.00", "1275.00"),
                member(KEDAR, "0.00", "0.00", "525.00", "-200.00", "-725.00"),
                new ExportData.MemberRow(
                        MAYUR, "MEMBER", "ACTIVE", false, T, m("0.00"), m("0.00"), m("525.00"), m("0.00"), mayurNet));
        List<ExportData.ContributionRow> contributions = List.of(
                new ExportData.ContributionRow(T, YASH, m("1000.00"), "UPI", "441700210001", "CONFIRMED", YASH, ""),
                new ExportData.ContributionRow(T, RAVI, m("1000.00"), "CASH", null, "CONFIRMED", YASH, null),
                new ExportData.ContributionRow(T, MAYUR, m("500.00"), "CASH", null, "REJECTED", "", "not received"));
        Map<String, BigDecimal> quarter =
                Map.of(YASH, m("225.00"), RAVI, m("225.00"), KEDAR, m("225.00"), MAYUR, m("225.00"));
        Map<String, BigDecimal> threeHundred =
                Map.of(YASH, m("300.00"), RAVI, m("300.00"), KEDAR, m("300.00"), MAYUR, m("300.00"));
        List<ExportData.ExpenseRow> expenses = List.of(
                new ExportData.ExpenseRow(
                        LocalDate.parse("2026-12-18"),
                        "=HYPERLINK(\"x\") cab",
                        "TRANSPORT",
                        "CONFIRMED",
                        m("900.00"),
                        m("0.00"),
                        Map.of(RAVI, m("900.00")),
                        quarter,
                        "EQUAL",
                        RAVI,
                        YASH,
                        null),
                new ExportData.ExpenseRow(
                        LocalDate.parse("2026-12-19"),
                        "Hotel",
                        "ACCOMMODATION",
                        "CONFIRMED",
                        m("1200.00"),
                        m("1200.00"),
                        Map.of(),
                        threeHundred,
                        "EQUAL",
                        YASH,
                        YASH,
                        null),
                new ExportData.ExpenseRow(
                        LocalDate.parse("2026-12-19"),
                        "Dup",
                        "FOOD",
                        "REVERSED",
                        m("500.00"),
                        m("0.00"),
                        Map.of(KEDAR, m("500.00")),
                        quarter,
                        "EQUAL",
                        KEDAR,
                        YASH,
                        "duplicate"));
        List<ExportData.FundRow> fund = List.of(
                new ExportData.FundRow(T, "CONTRIBUTION", YASH, "", m("1000.00"), m("1000.00")),
                new ExportData.FundRow(T, "CONTRIBUTION", RAVI, "", m("1000.00"), m("2000.00")),
                new ExportData.FundRow(T, "EXPENSE", "", "Hotel", m("-1200.00"), m("800.00")),
                new ExportData.FundRow(T, "PAYOUT", KEDAR, "", m("-200.00"), m("600.00")));
        List<ExportData.PaymentRow> payments = List.of(
                payment(YASH, RAVI, "100.00", "CONFIRMED"),
                payment(SheetText.FUND, KEDAR, "200.00", "CONFIRMED"),
                payment(KEDAR, RAVI, "50.00", "CLAIMED"));
        return new ExportData(
                new ExportData.Info(
                        "Goa",
                        "INR",
                        "SETTLING",
                        LocalDate.parse("2026-12-18"),
                        null,
                        T,
                        ZoneId.of("Asia/Kolkata"),
                        YASH,
                        12,
                        YASH),
                members,
                List.of(new ExportData.ChatRow(1, T, YASH, "USER_TEXT", "Ravi paid 900 for the cab", false, false)),
                false,
                contributions,
                expenses,
                fund,
                new ExportData.Plan(
                        3,
                        "PUBLISHED",
                        12,
                        "GREEDY_FUND_FIRST_V1",
                        T,
                        false,
                        List.of(new ExportData.PlanRow("TRANSFER", MAYUR, RAVI, MAYUR, m("525.00"), "To pay"))),
                payments,
                List.of(new ExportData.AuditRow(T, YASH, "EXPENSE_CONFIRMED", "expense", "amount=900.00")),
                false,
                new ExportData.Totals(
                        m("2100.00"),
                        m("900.00"),
                        m("2100.00"),
                        m("2000.00"),
                        m("1400.00"),
                        m("600.00"),
                        m("1850.00"),
                        m("1250.00"),
                        true));
    }

    static ExportData.MemberRow member(String label, String c, String p, String s, String st, String net) {
        return new ExportData.MemberRow(
                label, "ADMIN", "ACTIVE", label.equals(YASH), T, m(c), m(p), m(s), m(st), m(net));
    }

    static ExportData.PaymentRow payment(String from, String to, String amount, String status) {
        return new ExportData.PaymentRow(
                T, from, to, from, m(amount), "UPI", status, "", null, null, from, "", null, "");
    }

    @Test
    void formulasReproduceTheLedger() throws Exception {
        WorkbookRenderer.Rendered r = new PoiWorkbookRenderer().render(data(m("-525.00")));
        // For checking the file in another spreadsheet program: -Dtripledger.export.dump=/path/file.xlsx
        String dump = System.getProperty("tripledger.export.dump");
        if (dump != null) {
            java.nio.file.Files.write(java.nio.file.Path.of(dump), r.bytes());
        }
        assertThat(r.mismatches()).isEmpty();

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(r.bytes()))) {
            List<String> names = new ArrayList<>();
            wb.forEach(s -> names.add(s.getSheetName()));
            assertThat(names)
                    .containsExactly(
                            "Dashboard",
                            "Members",
                            "Chat History",
                            "Collections",
                            "Expense Register",
                            "Individual Balances",
                            "Common Fund Ledger",
                            "Settlement Plan",
                            "Payment History",
                            "Audit Log");
            Sheet dash = wb.getSheet("Dashboard");
            assertThat(dash.getRow(1).getCell(1).getCellFormula()).startsWith("SUMIFS(");
            assertThat(dash.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(2100.0); // cached result
            assertThat(dash.getRow(10).getCell(1).getStringCellValue()).isEqualTo("OK");
            Sheet bal = wb.getSheet("Individual Balances");
            assertThat(bal.getRow(2).getCell(5).getNumericCellValue()).isEqualTo(1275.0); // Ravi*bhai
            assertThat(bal.getRow(3).getCell(5).getNumericCellValue()).isEqualTo(-725.0); // ~Kedar
            assertThat(bal.getRow(4).getCell(5).getNumericCellValue()).isEqualTo(-525.0); // >5 Mayur
            assertThat(bal.isColumnHidden(8)).isTrue();
            // User text stays text: never a formula.
            assertThat(wb.getSheet("Expense Register").getRow(1).getCell(1).getStringCellValue())
                    .startsWith("=HYPERLINK");
            assertThat(wb.getForceFormulaRecalculation()).isTrue();
        }
    }

    @Test
    void aWorkbookThatDisagreesWithTheLedgerIsReported() {
        WorkbookRenderer.Rendered r = new PoiWorkbookRenderer().render(data(m("-524.00")));
        assertThat(r.mismatches()).anySatisfy(s -> assertThat(s).startsWith(">5 Mayur net"));
    }
}
