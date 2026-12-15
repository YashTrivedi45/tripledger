package app.tripledger.app.ai;

import app.tripledger.ai.application.TransactionExtractor;
import app.tripledger.ai.domain.Intent;
import io.quarkus.test.Mock;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Stands in for the model in tests: returns the reading scripted for a message text, or nothing. */
@Mock
@ApplicationScoped
public class ScriptedExtractor implements TransactionExtractor {

    private static final Map<String, List<Intent>> SCRIPT = new ConcurrentHashMap<>();
    static final AtomicInteger CALLS = new AtomicInteger();

    static void script(String text, Intent... intents) {
        SCRIPT.put(text, List.of(intents));
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public Result extract(Request request) {
        CALLS.incrementAndGet();
        return new Result(SCRIPT.getOrDefault(request.text(), List.of()), "scripted", 100, 20, false);
    }
}
