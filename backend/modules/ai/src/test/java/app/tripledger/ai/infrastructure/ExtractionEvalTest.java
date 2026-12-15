package app.tripledger.ai.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.ai.application.TransactionExtractor;
import app.tripledger.ai.domain.Intent;
import app.tripledger.ai.domain.MemberResolver;
import app.tripledger.ai.domain.RosterEntry;
import app.tripledger.ai.domain.TxType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Measures the real model on the eval set (src/test/resources/eval/messages.jsonl): accuracy of transaction type,
 * amount and payer, judged after the app's own name matching. It calls the Claude API and costs money, so it runs
 * only on demand, with ANTHROPIC_API_KEY set:
 *
 * <pre>./mvnw -pl modules/ai test -Dtest=ExtractionEvalTest -Deval.threshold=0.95</pre>
 *
 * The report is written to target/eval-report.json.
 */
@Tag("eval")
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
class ExtractionEvalTest {

    private static final List<String> MEMBERS = List.of("Yash", "Ankit", "Kedar", "Dhruv", "Priya", "Rohan");
    private static final Set<TxType> NOT_RECORDED = Set.of(TxType.NOT_FINANCIAL, TxType.CONTRIBUTION_TARGET);

    record Expected(TxType type, BigDecimal amount, String payer) {}

    record Case(String id, String speaker, String text, List<Expected> expect) {}

    @Test
    void accuracyOnTypeAmountAndPayer() throws Exception {
        List<Case> cases = load();
        ClaudeExtractor extractor = new ClaudeExtractor(
                Optional.ofNullable(System.getenv("ANTHROPIC_API_KEY")),
                Optional.empty(),
                System.getProperty("eval.model", "claude-opus-5-5"),
                System.getProperty("eval.effort", "low"),
                8000,
                Duration.ofSeconds(120),
                true);
        List<RosterEntry> roster = MEMBERS.stream()
                .map(n -> new RosterEntry(n.toLowerCase(), n, List.of(), true))
                .toList();
        List<TransactionExtractor.Person> people = MEMBERS.stream()
                .map(n -> new TransactionExtractor.Person(n, List.of()))
                .toList();

        ExecutorService pool = Executors.newFixedThreadPool(Integer.getInteger("eval.parallel", 4));
        List<Future<TransactionExtractor.Result>> futures = new ArrayList<>();
        for (Case c : cases) {
            futures.add(pool.submit(() -> extractor.extract(new TransactionExtractor.Request(
                    c.text(), c.speaker(), people, "Yash", true, "INR", LocalDate.now()))));
        }

        int typeOk = 0, amountOk = 0, payerOk = 0, payerTotal = 0, total = 0, messagesOk = 0;
        long in = 0, out = 0;
        List<Map<String, Object>> misses = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            Case c = cases.get(i);
            TransactionExtractor.Result r;
            try {
                r = futures.get(i).get();
            } catch (Exception e) {
                misses.add(Map.of("id", c.id(), "error", String.valueOf(e.getCause())));
                total += c.expect().size();
                continue;
            }
            in += r.inputTokens();
            out += r.outputTokens();
            List<Intent> got = r.intents().stream()
                    .filter(x -> !NOT_RECORDED.contains(x.type()))
                    .toList();
            List<Expected> want = c.expect().stream()
                    .filter(x -> !NOT_RECORDED.contains(x.type()))
                    .toList();
            boolean allOk = got.size() == want.size();
            if (want.isEmpty()) {
                total++;
                boolean ok = got.isEmpty();
                typeOk += ok ? 1 : 0;
                amountOk += ok ? 1 : 0;
                allOk = ok;
            }
            MemberResolver resolver = new MemberResolver(roster, c.speaker().toLowerCase());
            for (int k = 0; k < want.size(); k++) {
                Expected e = want.get(k);
                Intent g = k < got.size() ? got.get(k) : null;
                total++;
                boolean t = g != null && g.type() == e.type();
                boolean a = g != null && sameAmount(g.amount(), e.amount());
                typeOk += t ? 1 : 0;
                amountOk += a ? 1 : 0;
                boolean p = true;
                if (e.payer() != null) {
                    payerTotal++;
                    p = g != null && e.payer().equals(payerOf(g, c.speaker(), resolver));
                    payerOk += p ? 1 : 0;
                }
                allOk &= t && a && p;
            }
            if (allOk) {
                messagesOk++;
            } else {
                Map<String, Object> miss = new LinkedHashMap<>();
                miss.put("id", c.id());
                miss.put("text", c.text());
                miss.put("expected", c.expect().toString());
                miss.put(
                        "got",
                        r.intents().stream()
                                .map(x -> x.type() + " " + x.amount() + " " + payerOf(x, c.speaker(), resolver))
                                .toList());
                misses.add(miss);
            }
        }
        pool.shutdown();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("messages", cases.size());
        report.put("transactions", total);
        report.put("typeAccuracy", ratio(typeOk, total));
        report.put("amountAccuracy", ratio(amountOk, total));
        report.put("payerAccuracy", ratio(payerOk, payerTotal));
        report.put("messagesFullyCorrect", ratio(messagesOk, cases.size()));
        report.put("inputTokens", in);
        report.put("outputTokens", out);
        report.put("misses", misses);
        Path file = Path.of("target", "eval-report.json");
        Files.createDirectories(file.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), report);
        System.out.printf(
                "Eval: type %.3f, amount %.3f, payer %.3f, messages %.3f (%d misses) -> %s%n",
                ratio(typeOk, total),
                ratio(amountOk, total),
                ratio(payerOk, payerTotal),
                ratio(messagesOk, cases.size()),
                misses.size(),
                file.toAbsolutePath());

        double threshold = Double.parseDouble(System.getProperty("eval.threshold", "0.95"));
        assertThat(ratio(typeOk, total)).as("type accuracy").isGreaterThanOrEqualTo(threshold);
        assertThat(ratio(amountOk, total)).as("amount accuracy").isGreaterThanOrEqualTo(threshold);
        assertThat(ratio(payerOk, payerTotal)).as("payer accuracy").isGreaterThanOrEqualTo(threshold);
    }

    private static String payerOf(Intent g, String speaker, MemberResolver resolver) {
        if (g.payerIsSpeaker()) {
            return speaker;
        }
        if (g.payerMention() == null) {
            return null;
        }
        return resolver.resolve(g.payerMention()) instanceof MemberResolver.Resolution.Found f
                ? MEMBERS.stream()
                        .filter(n -> n.toLowerCase().equals(f.memberId()))
                        .findFirst()
                        .orElse(null)
                : null;
    }

    private static boolean sameAmount(String got, BigDecimal want) {
        if (want == null) {
            return got == null || got.isBlank();
        }
        try {
            return got != null && new BigDecimal(got.strip()).compareTo(want) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static double ratio(int ok, int all) {
        return all == 0 ? 1.0 : (double) ok / all;
    }

    static List<Case> load() throws Exception {
        ObjectMapper json = new ObjectMapper();
        List<Case> cases = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                ExtractionEvalTest.class.getResourceAsStream("/eval/messages.jsonl"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode n = json.readTree(line);
                List<Expected> expect = new ArrayList<>();
                for (JsonNode e : n.get("expect")) {
                    expect.add(new Expected(
                            TxType.valueOf(e.get("type").asText()),
                            e.get("amount").isNull()
                                    ? null
                                    : new BigDecimal(e.get("amount").asText()),
                            e.get("payer").isNull() ? null : e.get("payer").asText()));
                }
                cases.add(new Case(
                        n.get("id").asText(),
                        n.get("speaker").asText(),
                        n.get("text").asText(),
                        expect));
            }
        }
        return cases;
    }
}
