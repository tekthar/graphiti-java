// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/llm_client/test_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.prompts.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@SuppressWarnings("try") // Scopes are held, not referenced.
class LLMClientTest {
    static final class TestPerson {
        @JsonProperty(required = true)
        private String name;

        @JsonProperty(required = true)
        private int age;

        @Nullable
        private String nickname;

        private TestPerson() {
        }

        TestPerson(String name, int age, String nickname) {
            this.name = name;
            this.age = age;
            this.nickname = nickname;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof TestPerson && Objects.equals(((TestPerson) o).name, name) && ((TestPerson) o).age == age
                    && Objects.equals(((TestPerson) o).nickname, nickname);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, age, nickname);
        }
    }

    private static List<Message> messages() {
        return new ArrayList<>(Arrays.asList(new Message("system", "s"), new Message("user", "u")));
    }

    static Stream<Arguments> cleanInputCases() {
        return Stream.of(
                // Basic text should remain unchanged
                Arguments.of("Hello World", "Hello World"),
                // Control characters should be removed
                Arguments.of("Hello\u0000World", "HelloWorld"),
                // Newlines, tabs, returns should be preserved
                Arguments.of("Hello\nWorld\tTest\r", "Hello\nWorld\tTest\r"),
                // Zero-width characters should be removed
                Arguments.of("Hello\u200bWorld", "HelloWorld"),
                Arguments.of("Test\ufeffWord", "TestWord"),
                // Empty string should remain empty
                Arguments.of("", ""),
                // Form feed and other control characters from the error case
                Arguments.of("{\"edges\":[{\"relation_typ...\f\u0004Hn\\?\"}]}", "{\"edges\":[{\"relation_typ...Hn\\?\"}]}"),
                // More specific control character tests
                Arguments.of("Hello\u000cWorld", "HelloWorld"),
                Arguments.of("Hello\u0004World", "HelloWorld"),
                // Combined JSON-like string with control characters
                Arguments.of("{\"test\": \"value\f\u0000\u0004\"}", "{\"test\": \"value\"}"),
                // Valid surrogate pairs survive
                Arguments.of("emoji 😀", "emoji 😀"),
                // Invalid Unicode should be removed
                Arguments.of("Hello\udcdeWorld", "HelloWorld"),
                // Multiple issues combined
                Arguments.of("Hello\u0000\u200b\nWorld\udcde", "Hello\nWorld"));
    }

    @ParameterizedTest
    @MethodSource("cleanInputCases")
    void cleanInput(String input, String expected) {
        assertEquals(expected, LLMClient.cleanInput(input));
    }

    @Test
    void attributeExtractionPreambleNoOpWhenDisabled() {
        List<Message> messages = new ArrayList<>(List.of(new Message("system", "base"), new Message("user", "hi")));
        LLMClient.applyAttributeExtractionPreamble(messages, false);
        assertEquals("base", messages.get(0).getContent());
        assertEquals("hi", messages.get(1).getContent());
    }

    @Test
    void attributeExtractionPreambleAppendsToSystem() {
        List<Message> messages = List.of(new Message("system", "You are helpful."), new Message("user", "hi"));
        LLMClient.applyAttributeExtractionPreamble(messages, true);
        assertTrue(messages.get(0).getContent().startsWith("You are helpful."));
        assertTrue(messages.get(0).getContent().contains("ATTRIBUTE EXTRACTION:"));
        assertTrue(messages.get(0).getContent().contains("NEVER themselves valid values"));
        assertEquals("hi", messages.get(1).getContent());
    }

    @Test
    void attributeExtractionPreambleIsIdempotent() {
        List<Message> messages = List.of(new Message("system", "You are helpful."), new Message("user", "hi"));
        LLMClient.applyAttributeExtractionPreamble(messages, true);
        String once = messages.get(0).getContent();
        LLMClient.applyAttributeExtractionPreamble(messages, true);
        assertEquals(once, messages.get(0).getContent());
    }

    @Test
    void attributeExtractionPreambleFallsBackToFirstMessageIfNoSystem() {
        List<Message> messages = List.of(new Message("user", "hi"));
        LLMClient.applyAttributeExtractionPreamble(messages, true);
        assertTrue(messages.get(0).getContent().contains("ATTRIBUTE EXTRACTION:"));
        assertTrue(messages.get(0).getContent().endsWith("hi"));
        // The sentinel must be at the front so the idempotency check finds it.
        assertTrue(messages.get(0).getContent().startsWith("<<graphiti.attr_extraction.preamble.v1>>"));
    }

    @Test
    void attributeExtractionPreambleHandlesEmptyMessages() {
        List<Message> messages = new ArrayList<>();
        LLMClient.applyAttributeExtractionPreamble(messages, true);
        assertTrue(messages.isEmpty());
    }

    @Test
    void generateResponseAppendsSchemaAndLanguageInstruction() {
        MockLLMClient client = new MockLLMClient().enqueue("{\"name\": \"Ada\", \"age\": 36}");
        List<Message> messages = new ArrayList<>(List.of(new Message("system", "sys"), new Message("user", "who?")));

        client.generateResponse(messages, TestPerson.class);

        List<Message> sent = client.getCalls().get(0);
        assertEquals("sys" + LLMClient.defaultExtractionLanguageInstruction(), sent.get(0).getContent());
        assertTrue(sent.get(1).getContent()
                .startsWith("who?\n\nRespond with a JSON object in the following format:\n\n{"));
        assertTrue(sent.get(1).getContent().contains("\"name\": {"));
        assertTrue(sent.get(1).getContent().contains("\"title\": \"TestPerson\""));
    }

    @Test
    void generateResponseAsDeserializesSnakeCaseModel() {
        MockLLMClient client = new MockLLMClient().enqueue("{\"name\": \"Ada\", \"age\": 36, \"nickname\": null}");

        TestPerson person = client.generateResponseAs(messages(), TestPerson.class);

        assertEquals(new TestPerson("Ada", 36, null), person);
    }

    @Test
    void generateResponseAsRejectsAMissingRequiredField() {
        MockLLMClient client = new MockLLMClient().enqueue("{\"name\": \"Ada\"}");

        assertThrows(JsonResponseException.class, () -> client.generateResponseAs(messages(), TestPerson.class));
    }

    @Test
    void generateResponseRecordsTokensPerPromptName() {
        MockLLMClient client = new MockLLMClient()
                .enqueue("{}", 100, 20)
                .enqueue("{}", 50, 5)
                .enqueue("{}", 7, 3);

        client.generateResponse(messages(), null, GenerateOptions.forPrompt("extract_nodes.extract_message"));
        client.generateResponse(messages(), null, GenerateOptions.forPrompt("extract_nodes.extract_message"));
        client.generateResponse(messages());

        Map<String, PromptTokenUsage> usage = client.getTokenTracker().getUsage();
        assertEquals(2, usage.get("extract_nodes.extract_message").getCallCount());
        assertEquals(150, usage.get("extract_nodes.extract_message").getTotalInputTokens());
        assertEquals(25, usage.get("extract_nodes.extract_message").getTotalOutputTokens());
        assertEquals(1, usage.get(TokenUsageTracker.UNKNOWN_PROMPT_NAME).getCallCount());
        assertEquals(new TokenUsage(157, 28), client.getTokenTracker().getTotalUsage());
    }

    @Test
    void generateResponseRecordsTokensInTheCallContextAndShowsThePromptName() {
        MockLLMClient client = new MockLLMClient().enqueue("{}", 10, 2);
        GraphitiCallContext context = GraphitiCallContext.builder("add_episode").groupId("g").build();
        List<String> seen = new ArrayList<>();
        LLMClient spy = new KeyClient(null) {
            @Override
            protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel,
                    int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken) {
                seen.add(GraphitiCallContext.current().getPromptName());
                return new LLMClientResponse(parseJson("{}"), 1, 1);
            }
        };

        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(context)) {
            client.generateResponse(messages(), null, GenerateOptions.forPrompt("dedupe_nodes.nodes"));
            spy.generateResponse(messages(), null, GenerateOptions.forPrompt("extract_edges.edge"));
            // The prompt scope is closed after the call.
            assertSame(context, GraphitiCallContext.current());
        }

        assertEquals(1, context.getUsage().getUsage().get("dedupe_nodes.nodes").getCallCount());
        assertEquals(14, context.getUsage().getTotalUsage().getTotalTokens());
        assertEquals(List.of("extract_edges.edge"), seen);
    }

    @Test
    void theModelCallGateCanRefuseACall() {
        MockLLMClient client = new MockLLMClient().enqueue("{}");
        List<ModelCallKind> asked = new ArrayList<>();
        GraphitiCallContext context = GraphitiCallContext.builder("add_episode")
                .modelCallGate((call, token) -> {
                    asked.add(call.getKind());
                    return !"dedupe_nodes.nodes".equals(call.getPromptName());
                })
                .build();

        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(context)) {
            ModelCallRefusedException refused = assertThrows(ModelCallRefusedException.class,
                    () -> client.generateResponse(messages(), null, GenerateOptions.forPrompt("dedupe_nodes.nodes")));
            assertEquals("dedupe_nodes.nodes", refused.getCall().getPromptName());
            assertTrue(client.getCalls().isEmpty());

            client.generateResponse(messages(), null, GenerateOptions.forPrompt("extract_nodes.extract_message"));
        }
        assertEquals(List.of(ModelCallKind.LLM, ModelCallKind.LLM), asked);
        assertEquals(1, client.getCalls().size());
    }

    @Test
    void generateResponseRetriesTransientErrorsWithBackoff() {
        MockLLMClient client = new MockLLMClient()
                .enqueueError(new RateLimitException())
                .enqueueError(new JsonResponseException("bad json"))
                .enqueueError(new EmptyResponseException("empty"))
                .enqueue("{\"ok\": true}");

        JsonNode result = client.generateResponse(messages());

        assertTrue(result.get("ok").booleanValue());
        assertEquals(4, client.getCalls().size());
        assertEquals(3, client.getDelays().size());
        for (Duration delay : client.getDelays()) {
            assertTrue(delay.toMillis() >= 5000 && delay.toMillis() <= 120_000, delay.toString());
        }
    }

    @Test
    void generateResponseGivesUpAfterFourAttempts() {
        MockLLMClient client = new MockLLMClient();
        for (int i = 0; i < 4; i++) {
            client.enqueueError(new ApiStatusException(0, "server error", null));
        }

        // A status of 0 (no response) is not retryable.
        assertThrows(ApiStatusException.class, () -> client.generateResponse(messages()));
        assertEquals(1, client.getCalls().size());

        MockLLMClient retrying = new MockLLMClient();
        for (int i = 0; i < 4; i++) {
            retrying.enqueueError(new RateLimitException());
        }

        assertThrows(RateLimitException.class, () -> retrying.generateResponse(messages()));
        assertEquals(LLMClient.RETRY_ATTEMPTS, retrying.getCalls().size());
    }

    @Test
    void generateResponseDoesNotRetryOtherErrors() {
        MockLLMClient client = new MockLLMClient().enqueueError(new IllegalStateException("bad response"));

        assertThrows(IllegalStateException.class, () -> client.generateResponse(messages()));
        assertEquals(1, client.getCalls().size());
    }

    @Test
    void cancellationStopsTheRetryLoop() {
        CancellationToken token = new CancellationToken();
        MockLLMClient client = new MockLLMClient();
        client.setRetrySleeper((delay, t) -> {
            throw new AssertionError("must not wait after cancellation");
        });
        client.enqueueError(new RateLimitException()).enqueue("{}");
        token.cancel();

        assertThrows(RateLimitException.class,
                () -> client.generateResponse(messages(), null, GenerateOptions.DEFAULT, token));
    }

    @Test
    void sleepWakesWhenTheTokenFires() {
        CancellationToken token = new CancellationToken();
        new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            token.cancel();
        }).start();
        long start = System.nanoTime();

        assertThrows(CancellationException.class, () -> LLMClient.sleep(Duration.ofSeconds(30), token));
        assertTrue(System.nanoTime() - start < Duration.ofSeconds(10).toNanos());
    }

    @Test
    void isServerOrRetryErrorClassifiesErrors() {
        assertTrue(LLMClient.isServerOrRetryError(new EmptyResponseException("empty")));
        assertTrue(LLMClient.isServerOrRetryError(new RateLimitException()));
        assertTrue(LLMClient.isServerOrRetryError(new JsonResponseException("bad")));
        assertTrue(LLMClient.isServerOrRetryError(new ApiStatusException(502, "boom", null)));
        assertFalse(LLMClient.isServerOrRetryError(new ApiStatusException(400, "nope", null)));
        assertFalse(LLMClient.isServerOrRetryError(new RefusalException("no")));
        assertFalse(LLMClient.isServerOrRetryError(new IllegalStateException()));
    }

    @Test
    void retryDelayFollowsRandomExponentialBounds() {
        for (int i = 0; i < 50; i++) {
            assertBetween(LLMClient.retryDelay(1), 5, 10);
            assertBetween(LLMClient.retryDelay(2), 5, 20);
            assertBetween(LLMClient.retryDelay(3), 5, 40);
            assertBetween(LLMClient.retryDelay(10), 5, 120);
        }
    }

    private static void assertBetween(Duration delay, double low, double high) {
        double seconds = delay.toNanos() / 1e9;
        assertTrue(seconds >= low && seconds <= high, delay.toString());
    }

    @Test
    void generateResponseUsesCacheWhenEnabled() throws IOException {
        Path directory = Files.createTempDirectory("graphiti-java-tests");
        try {
            LLMCache cache = new LLMCache(directory, null);
            MockLLMClient client = new MockLLMClient(LLMConfig.builder().model("m").build(), cache)
                    .enqueue("{\"v\": 1}");

            JsonNode first = client.generateResponse(messages());
            JsonNode second = client.generateResponse(messages());

            assertEquals(1, client.getCalls().size());
            assertEquals(1, first.get("v").intValue());
            assertEquals(1, second.get("v").intValue());
        } finally {
            deleteRecursively(directory);
        }
    }

    @Test
    void cacheKeyMatchesUpstreamFormat() {
        // hashlib.md5(b'm:[{"content": "hi", "role": "user"}]').hexdigest()
        KeyClient client = new KeyClient(LLMConfig.builder().model("m").build());
        String key = client.key(List.of(new Message("user", "hi")), null);
        assertEquals("eb285cfaeb1ed07fe53264b382723200", key);
        assertNotEquals(key, client.key(List.of(new Message("user", "hi")), "other-model"));
    }

    @Test
    void failedGenerationLogOmitsMessageContent() {
        String log = KeyClient.failedLog(List.of(new Message("system", "secret"), new Message("user", "secret")),
                "x".repeat(600));
        assertFalse(log.contains("secret"));
        assertTrue(log.contains("2 message(s)"));
        assertTrue(log.contains("['system', 'user']"));
        assertTrue(log.contains("x".repeat(500) + "..."));
    }

    @Test
    void stripCodeFencesHandlesCommonShapes() {
        assertEquals("{\"a\": 1}", LLMClient.stripCodeFences("{\"a\": 1}"));
        assertEquals("{\"a\": 1}", LLMClient.stripCodeFences("```json\n{\"a\": 1}\n```"));
        assertEquals("{\"a\": 1}", LLMClient.stripCodeFences("```\n{\"a\": 1}\n```  "));
        assertEquals("{\"a\": 1}", LLMClient.stripCodeFences("  ```JSON {\"a\": 1}```"));
    }

    @Test
    void concurrentCallsAreThreadSafe() throws Exception {
        MockLLMClient client = new MockLLMClient();
        for (int i = 0; i < 50; i++) {
            client.enqueue("{}", 1, 1);
        }
        AtomicInteger done = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 5; t++) {
            Thread thread = new Thread(() -> {
                for (int i = 0; i < 10; i++) {
                    client.generateResponse(messages(), null, GenerateOptions.forPrompt("p"));
                    done.incrementAndGet();
                }
            });
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(50, done.get());
        assertEquals(50, client.getTokenTracker().getUsage().get("p").getCallCount());
    }

    private static void deleteRecursively(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) {
                Files.delete(path);
            }
        }
    }

    private static class KeyClient extends LLMClient {
        KeyClient(LLMConfig config) {
            super(config);
        }

        String key(List<Message> messages, String model) {
            return getCacheKey(messages, model);
        }

        static String failedLog(List<Message> messages, String output) {
            return getFailedGenerationLog(messages, output);
        }

        @Override
        protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel,
                int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken) {
            throw new UnsupportedOperationException();
        }
    }
}
