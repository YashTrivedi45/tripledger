package app.tripledger.ai.domain;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Cheap, deterministic check run on every chat message before any AI call (§6.1 step 1). Lets through anything with
 * a number, an amount word or a money verb, in English or Hinglish; plain chatter ("kal milte hai") is skipped.
 * It errs on the side of letting messages through: the model decides whether they are financial.
 */
public final class Prefilter {

    private static final Pattern DIGIT = Pattern.compile("\\d");
    private static final Pattern CURRENCY = Pattern.compile("₹|\\brs\\.?\\b|\\binr\\b|/-", Pattern.CASE_INSENSITIVE);

    static final Set<String> MONEY_WORDS = Set.of(
            // English
            "paid",
            "pay",
            "paying",
            "pays",
            "gave",
            "give",
            "given",
            "spent",
            "spend",
            "transfer",
            "transferred",
            "sent",
            "contribute",
            "contributed",
            "contribution",
            "refund",
            "refunded",
            "owe",
            "owes",
            "owed",
            "bill",
            "bills",
            "cost",
            "costs",
            "rupees",
            "rupee",
            "bucks",
            "fund",
            "deposit",
            "deposited",
            "reimburse",
            "advance",
            "split",
            "upi",
            "gpay",
            "paytm",
            "phonepe",
            "cash",
            "thousand",
            "hundred",
            "lakh",
            "lakhs",
            "lac",
            "crore",
            "k",
            // Hinglish
            "diya",
            "diye",
            "di",
            "de",
            "dena",
            "dedo",
            "bheja",
            "bheje",
            "bhej",
            "kharcha",
            "kharch",
            "kharche",
            "paisa",
            "paise",
            "paisay",
            "rupaye",
            "rupay",
            "rs",
            "hazaar",
            "hazar",
            "hajar",
            "hajaar",
            "sau",
            "udhaar",
            "udhar",
            "chukaya",
            "bhara",
            "bhar",
            "lagaya",
            "lage",
            "lagge",
            "jama");

    private Prefilter() {}

    public static boolean isCandidate(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (DIGIT.matcher(text).find() || CURRENCY.matcher(text).find()) {
            return true;
        }
        for (String t : Text.tokens(text)) {
            if (MONEY_WORDS.contains(t) || AmountParser.isNumberWord(t)) {
                return true;
            }
        }
        return false;
    }
}
