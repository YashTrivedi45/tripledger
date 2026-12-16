package app.tripledger.export.application;

import java.util.List;

/** Builds the workbook, then reopens it and evaluates every formula. */
public interface WorkbookRenderer {

    /**
     * @param bytes the .xlsx, with formula results cached so viewers that do not recalculate show them too
     * @param mismatches every place where the workbook's own formulas disagree with the ledger; empty when it agrees
     */
    record Rendered(byte[] bytes, List<String> mismatches) {}

    Rendered render(ExportData data);
}
