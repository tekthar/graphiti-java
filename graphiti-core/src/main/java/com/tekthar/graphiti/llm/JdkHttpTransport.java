// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: the default HTTP transport, over java.net.http.

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.CancellationToken;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Sends requests with a {@link HttpClient}. The request is sent asynchronously and the calling thread waits for it;
 * cancelling the token cancels the request.
 */
public final class JdkHttpTransport implements HttpTransport {
    /** The default time to wait for a response: ten minutes, as long generations take a while. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(10);

    private static final HttpClient SHARED = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final HttpClient client;
    private final Duration timeout;

    /** A transport over a shared {@link HttpClient}, with {@link #DEFAULT_TIMEOUT}. */
    public JdkHttpTransport() {
        this(SHARED, DEFAULT_TIMEOUT);
    }

    /**
     * A transport over the given client.
     *
     * @param client the client
     * @param timeout how long to wait for each response; {@code null} waits forever
     */
    public JdkHttpTransport(HttpClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = timeout;
    }

    @Override
    public Response send(Request request, CancellationToken cancellationToken) throws IOException {
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.getUri());
        if (timeout != null) {
            builder.timeout(timeout);
        }
        for (Map.Entry<String, String> header : request.getHeaders().entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }
        if (request.getBody() != null) {
            builder.method(request.getMethod(),
                    HttpRequest.BodyPublishers.ofString(request.getBody(), StandardCharsets.UTF_8));
        } else {
            builder.method(request.getMethod(), HttpRequest.BodyPublishers.noBody());
        }
        CompletableFuture<HttpResponse<String>> future =
                client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        // The token keeps its callbacks until it fires; the reference is cleared when the request ends, so a
        // long-lived token does not keep finished responses alive. (On Java 11 cancelling the future stops the wait;
        // later JDKs also abort the exchange.)
        AtomicReference<CompletableFuture<?>> pending = new AtomicReference<>(future);
        if (token != CancellationToken.NONE) {
            token.onCancel(() -> {
                CompletableFuture<?> f = pending.getAndSet(null);
                if (f != null) {
                    f.cancel(true);
                }
            });
        }
        try {
            HttpResponse<String> response = future.get();
            return new Response(response.statusCode(), response.headers().map(), response.body());
        } catch (CancellationException e) {
            throw new CancellationException("The operation was cancelled.");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            CancellationException cancelled = new CancellationException("The operation was interrupted.");
            cancelled.initCause(e);
            throw cancelled;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            if (cause instanceof CancellationException) {
                throw (CancellationException) cause;
            }
            throw new IOException(cause == null ? e.getMessage() : cause.getMessage(), cause);
        } finally {
            pending.set(null);
        }
    }
}
