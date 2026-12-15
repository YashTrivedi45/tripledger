package app.tripledger.ai.infrastructure;

import app.tripledger.ai.application.TransactionExtractor;
import app.tripledger.ai.domain.Intent;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicRetryableException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessage;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Reads messages with Claude through the Anthropic Java SDK: one structured-output request per message, at low
 * effort, with the fixed instructions cached. Server-side refusal fallbacks are on by default, so a message that the
 * primary model declines is retried by the API on a fallback model. Without an API key the assistant is simply off.
 */
@ApplicationScoped
class ClaudeExtractor implements TransactionExtractor {

    private static final Logger LOG = Logger.getLogger(ClaudeExtractor.class);

    private final String model;
    private final BetaOutputConfig.Effort effort;
    private final long maxTokens;
    private final boolean serverFallbacks;
    private final AnthropicClient client;

    ClaudeExtractor(
            @ConfigProperty(name = "tripledger.ai.api-key") Optional<String> apiKey,
            @ConfigProperty(name = "tripledger.ai.base-url") Optional<String> baseUrl,
            @ConfigProperty(name = "tripledger.ai.model", defaultValue = "claude-opus-5-5") String model,
            @ConfigProperty(name = "tripledger.ai.effort", defaultValue = "low") String effort,
            @ConfigProperty(name = "tripledger.ai.max-tokens", defaultValue = "8000") long maxTokens,
            @ConfigProperty(name = "tripledger.ai.timeout", defaultValue = "60s") Duration timeout,
            @ConfigProperty(name = "tripledger.ai.server-fallbacks", defaultValue = "true") boolean serverFallbacks) {
        this.model = model;
        this.effort = BetaOutputConfig.Effort.of(effort.toLowerCase(Locale.ROOT));
        this.maxTokens = maxTokens;
        this.serverFallbacks = serverFallbacks;
        String key = apiKey.map(String::strip).filter(s -> !s.isEmpty()).orElse(null);
        if (key == null) {
            this.client = null;
            LOG.info("No Anthropic API key configured (ANTHROPIC_API_KEY): the chat assistant is off");
        } else {
            AnthropicOkHttpClient.Builder b =
                    AnthropicOkHttpClient.builder().apiKey(key).timeout(timeout).maxRetries(2);
            baseUrl.filter(s -> !s.isBlank()).ifPresent(b::baseUrl);
            this.client = b.build();
        }
    }

    @Override
    public boolean available() {
        return client != null;
    }

    @Override
    public Result extract(Request request) throws ExtractorException {
        if (client == null) {
            throw new ExtractorException("The assistant is not configured", false, null);
        }
        MessageCreateParams.Builder base = MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .systemOfBetaTextBlockParams(List.of(BetaTextBlockParam.builder()
                        .text(ExtractionPrompt.SYSTEM)
                        .cacheControl(BetaCacheControlEphemeral.builder().build())
                        .build()))
                .addUserMessage(ExtractionPrompt.user(request));
        StructuredMessageCreateParams.Builder<ExtractionOutput> params =
                base.outputConfig(ExtractionOutput.class, effort);
        if (serverFallbacks) {
            params.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault();
        }
        StructuredMessage<ExtractionOutput> response;
        try {
            response = client.beta().messages().create(params.build());
        } catch (AnthropicServiceException e) {
            int status = e.statusCode();
            boolean retryable = status == 408 || status == 429 || status >= 500;
            throw new ExtractorException("Model call failed with HTTP " + status, retryable, e);
        } catch (AnthropicIoException | AnthropicRetryableException e) {
            throw new ExtractorException("Model unreachable: " + e.getMessage(), true, e);
        }
        String served = response._model().asString().orElse(model);
        long in = response.usage().inputTokens()
                + response.usage().cacheReadInputTokens().orElse(0L)
                + response.usage().cacheCreationInputTokens().orElse(0L);
        long out = response.usage().outputTokens();
        if (response.stopReason().filter(BetaStopReason.REFUSAL::equals).isPresent()) {
            return new Result(List.of(), served, in, out, true);
        }
        if (response.stopReason().filter(BetaStopReason.MAX_TOKENS::equals).isPresent()) {
            throw new ExtractorException("The model ran out of output tokens", false, null);
        }
        List<Intent> intents = response.content().stream()
                .flatMap(block -> block.text().stream())
                .flatMap(text -> {
                    ExtractionOutput o = text.text();
                    return o == null || o.transactions() == null
                            ? java.util.stream.Stream.empty()
                            : o.transactions().stream();
                })
                .filter(t -> t != null && t.type() != null)
                .map(ExtractionOutput.Transaction::toIntent)
                .toList();
        return new Result(intents, served, in, out, false);
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}
