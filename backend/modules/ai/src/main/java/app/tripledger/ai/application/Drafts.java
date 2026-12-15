package app.tripledger.ai.application;

import app.tripledger.ai.domain.Plan;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.ExpenseService;

/** Turns confirmed drafts into the finance module's ordinary inputs. */
final class Drafts {

    private Drafts() {}

    static ExpenseService.ExpenseInput expenseInput(Plan.ExpenseDraft d, String clientRef) {
        return new ExpenseService.ExpenseInput(
                clientRef,
                d.sources().stream()
                        .map(s -> new ExpenseService.SourceInput(
                                s.memberId() == null ? "FUND" : "MEMBER", s.memberId(), s.amount()))
                        .toList(),
                d.amount(),
                d.category(),
                d.description(),
                d.expenseDate(),
                d.splitType(),
                d.participantIds(),
                d.splitValues());
    }

    static ContributionService.ContributionInput contributionInput(Plan.ContributionDraft d, String clientRef) {
        return new ContributionService.ContributionInput(
                clientRef, d.memberId(), d.amount(), d.method(), d.reference(), "Recorded from chat");
    }
}
