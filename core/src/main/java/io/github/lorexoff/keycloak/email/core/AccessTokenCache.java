/*
 * Copyright 2026 The keycloak-email-senders authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.lorexoff.keycloak.email.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.keycloak.email.EmailException;

import org.jboss.logging.Logger;

/**
 * Keeps an access token until shortly before it expires. One per server, held by the service's
 * {@link SenderConfig}.
 * <p>
 * A token is replaced five minutes before it expires, or half its lifetime before when that is shorter.
 * One refresh runs at a time, on the thread of the send that found it necessary. What the other senders
 * do meanwhile is a deliberate choice, because each of them holds a Keycloak transaction open:
 * <ul>
 * <li>while the current token is still valid they use it and do not wait;</li>
 * <li>otherwise they wait for that refresh, for no longer than its requests may take (connect plus read
 * timeout, for each of {@link AccessTokenSource#maxRequests()}), and then fail.</li>
 * </ul>
 * They share the outcome, failures included. If each of them repeated a refresh that just failed, a slow
 * token endpoint would hold them one after the other, each for a full timeout longer than the one before.
 * A failure is not remembered beyond that: the next send tries again.
 * <p>
 * A refresh that fails ahead of the expiry does not cost an email: the send logs a warning and uses the token
 * that is still valid.
 */
public final class AccessTokenCache {

    private static final Logger logger = Logger.getLogger(AccessTokenCache.class);

    private static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);

    private final AccessTokenSource source;
    private final Clock clock;

    private final AtomicReference<Entry> cached = new AtomicReference<>();
    private final AtomicReference<CompletableFuture<AccessToken>> refresh = new AtomicReference<>();

    public AccessTokenCache(AccessTokenSource source, Clock clock) {
        this.source = source;
        this.clock = clock;
    }

    public AccessToken get(HttpTransport transport, Timeouts timeouts) throws EmailException {
        Entry current = cached.get();
        if (isFresh(current)) {
            return current.token();
        }
        CompletableFuture<AccessToken> own = new CompletableFuture<>();
        CompletableFuture<AccessToken> running = refresh.compareAndExchange(null, own);
        if (running != null) {
            return isValid(current) ? current.token() : await(running, timeouts);
        }
        try {
            AccessToken token = refresh(transport, timeouts);
            own.complete(token);
            return token;
        } catch (Throwable t) {
            own.completeExceptionally(t);
            throw t;
        } finally {
            refresh.set(null);
        }
    }

    /**
     * Drops a token that the service refused, so that the next send obtains a new one. A token that has
     * already replaced it stays.
     */
    public void invalidate(AccessToken refused) {
        cached.updateAndGet(entry -> entry != null && entry.token().equals(refused) ? null : entry);
    }

    private AccessToken refresh(HttpTransport transport, Timeouts timeouts) throws EmailException {
        // Another refresh can have finished between this thread's first look and its turn.
        Entry current = cached.get();
        if (isFresh(current)) {
            return current.token();
        }
        // The lifetime counts from before the request, so that a slow answer cannot make it look longer.
        Instant requestedAt = clock.instant();
        AccessToken token;
        try {
            token = source.fetch(transport, timeouts);
        } catch (EmailException e) {
            // Read again: the service can have refused the token during the refresh, or it can have expired.
            Entry last = cached.get();
            if (!isValid(last)) {
                throw e;
            }
            logger.warnf("Could not refresh an access token ahead of its expiry, using the current one until %s: %s",
                    last.expiresAt(), ServiceText.safe(e.getMessage()));
            return last.token();
        }
        Duration half = token.lifetime().dividedBy(2);
        Duration margin = half.compareTo(REFRESH_MARGIN) < 0 ? half : REFRESH_MARGIN;
        Instant expiresAt = requestedAt.plus(token.lifetime());
        cached.set(new Entry(token, expiresAt.minus(margin), expiresAt));
        return token;
    }

    private boolean isFresh(Entry entry) {
        return entry != null && clock.instant().isBefore(entry.refreshAt());
    }

    private boolean isValid(Entry entry) {
        return entry != null && clock.instant().isBefore(entry.expiresAt());
    }

    /** Visible for testing. */
    long maxWaitMillis(Timeouts timeouts) {
        return source.maxRequests() * ((long) timeouts.connectMillis() + timeouts.readMillis());
    }

    private AccessToken await(CompletableFuture<AccessToken> running, Timeouts timeouts) throws EmailException {
        try {
            return running.get(maxWaitMillis(timeouts), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new EmailException(e.getCause().getMessage(), e.getCause());
        } catch (TimeoutException e) {
            throw new EmailException("Timed out waiting for the access token that another send is requesting", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EmailException("Interrupted while waiting for an access token", e);
        }
    }

    private record Entry(AccessToken token, Instant refreshAt, Instant expiresAt) {
    }
}
