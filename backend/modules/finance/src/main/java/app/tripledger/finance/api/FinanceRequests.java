package app.tripledger.finance.api;

import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.ExpenseService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Request bodies of the finance API. Amounts are decimal strings; rules are checked by the services. */
public final class FinanceRequests {

    private FinanceRequests() {}

    /** A payer: {@code type} MEMBER (memberId required) or FUND. With a single payer the amount may be left out. */
    public record SourceRequest(
            @Size(max = 10) String type,
            @Size(max = 24) String memberId,
            @Size(max = 20) String amount) {

        ExpenseService.SourceInput toInput(int index) {
            return new ExpenseService.SourceInput(
                    type, memberId, FinanceResponses.parseMoney("fundingSources[" + index + "].amount", amount));
        }
    }

    public record ExpenseRequest(
            @Size(max = 64) String clientRef,
            @Valid @Size(max = 50) List<SourceRequest> fundingSources,
            @Size(max = 20) String amount,
            @Size(max = 20) String category,
            @Size(max = 400) String description,
            LocalDate expenseDate,
            @Size(max = 12) String splitType,
            /** Omit for everyone currently in the group. */
            @Size(max = 200) List<@Size(max = 24) String> participantIds,
            /** EXACT amounts, PERCENTAGE values or SHARES weights by memberId. */
            @Size(max = 200) Map<String, @Size(max = 20) String> splitValues) {

        ExpenseService.ExpenseInput toInput() {
            return toInput(fundingSources);
        }

        ExpenseService.ExpenseInput toInput(List<SourceRequest> sources) {
            List<ExpenseService.SourceInput> in = null;
            if (sources != null) {
                in = new java.util.ArrayList<>();
                for (int i = 0; i < sources.size(); i++) {
                    SourceRequest s = sources.get(i);
                    in.add(s == null ? null : s.toInput(i));
                }
            }
            return new ExpenseService.ExpenseInput(
                    clientRef,
                    in,
                    FinanceResponses.parseMoney("amount", amount),
                    category,
                    description,
                    expenseDate,
                    splitType,
                    participantIds,
                    FinanceResponses.parseValues(splitValues));
        }
    }

    /** The corrected expense, and why. The original stays on record, linked to the correction. */
    public record CorrectionRequest(
            @Valid @NotNull ExpenseRequest expense,
            @Size(max = 600) String reason) {}

    public record ReasonRequest(@Size(max = 600) String reason) {}

    public record ContributionRequest(
            @Size(max = 64) String clientRef,
            /** Who gave the money; default: you. */
            @Size(max = 24) String memberId,
            @Size(max = 20) String amount,
            @Size(max = 10) String method,
            @Size(max = 80) String reference,
            @Size(max = 600) String note) {

        ContributionService.ContributionInput toInput() {
            return new ContributionService.ContributionInput(
                    clientRef, memberId, FinanceResponses.parseMoney("amount", amount), method, reference, note);
        }
    }
}
