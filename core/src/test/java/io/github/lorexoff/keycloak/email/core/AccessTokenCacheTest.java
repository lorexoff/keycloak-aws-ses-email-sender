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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AccessTokenCacheTest {

    /** Long enough that no waiting thread gives up during a test, short enough to end a broken one. */
    private static final Timeouts TIMEOUTS = new Timeouts(10_000, 10_000);

    private final MutableClock clock = new MutableClock();
    private final AtomicInteger fetches = new AtomicInteger();
    private final ExecutorService threads = Executors.newCachedThreadPool();

    private Duration lifetime = Duration.ofHours(1);

    @AfterEach
    void stopTheThreads() {
        threads.shutdownNow();
    }

    /** Five minutes before the end, or half the lifetime before when that is shorter. */
    @ParameterizedTest
    @CsvSource({"3600,3300", "600,300", "360,180", "60,30"})
    void refreshesAheadOfTheExpiry(int lifetimeSeconds, int refreshAfterSeconds) throws Exception {
        lifetime = Duration.ofSeconds(lifetimeSeconds);
        AccessTokenCache cache = new AccessTokenCache(this::nextToken, clock);

        assertThat(get(cache), is("Bearer token-1"));
        clock.advance(Duration.ofSeconds(refreshAfterSeconds - 1));
        assertThat(get(cache), is("Bearer token-1"));
        clock.advance(Duration.ofSeconds(1));
        assertThat(get(cache), is("Bearer token-2"));
    }

    @Test
    void countsTheLifetimeFromBeforeTheRequest() throws Exception {
        AccessTokenCache cache = new AccessTokenCache((transport, timeouts) -> {
            AccessToken token = nextToken(transport, timeouts);
            clock.advance(Duration.ofSeconds(100));
            return token;
        }, clock);

        get(cache);
        clock.advance(Duration.ofSeconds(3300 - 100));

        assertThat(get(cache), is("Bearer token-2"));
    }

    @Test
    void dropsOnlyTheTokenThatWasRefused() throws Exception {
        AccessTokenCache cache = new AccessTokenCache(this::nextToken, clock);
        AccessToken first = cache.get(null, TIMEOUTS);

        cache.invalidate(first);
        assertThat(get(cache), is("Bearer token-2"));

        // A slower send that used the first token reports it again: the second one must survive.
        cache.invalidate(first);
        assertThat(get(cache), is("Bearer token-2"));
    }

    @Test
    void doesNotRememberAFailure() throws Exception {
        AccessTokenCache cache = new AccessTokenCache((transport, timeouts) -> {
            if (fetches.get() == 0) {
                fetches.incrementAndGet();
                throw new EmailException("refused");
            }
            return nextToken(transport, timeouts);
        }, clock);

        assertThat(assertThrows(EmailException.class, () -> get(cache)).getMessage(), is("refused"));
        assertThat(get(cache), is("Bearer token-2"));
    }

    /** Refreshing early is an optimisation: its failure must not lose an email that a valid token can send. */
    @Test
    void usesTheCurrentTokenWhenAnEarlyRefreshFails() throws Exception {
        FailingAfterFirst source = new FailingAfterFirst();
        AccessTokenCache cache = new AccessTokenCache(source, clock);
        get(cache);
        clock.advance(Duration.ofMinutes(60).minusSeconds(1));

        try (CapturedLog log = new CapturedLog(AccessTokenCache.class)) {
            assertThat(get(cache), is("Bearer token-1"));

            assertThat(log.lines(), contains("WARN Could not refresh an access token ahead of its expiry, using the"
                    + " current one until 2026-12-23T11:00:00Z: refused for <address redacted> twice"));
        }
        // Not remembered: the next send tries again.
        get(cache);
        assertThat(source.failures.get(), is(2));
    }

    @Test
    void failsWhenTheRefreshFailsAfterTheExpiry() throws Exception {
        AccessTokenCache cache = new AccessTokenCache(new FailingAfterFirst(), clock);
        get(cache);
        clock.advance(Duration.ofMinutes(60));

        assertThrows(EmailException.class, () -> get(cache));
    }

    @Test
    void failsWhenTheTokenExpiresDuringTheFailedRefresh() throws Exception {
        FailingAfterFirst source = new FailingAfterFirst();
        AccessTokenCache cache = new AccessTokenCache(source, clock);
        get(cache);
        clock.advance(Duration.ofMinutes(59));
        source.beforeFailing = () -> clock.advance(Duration.ofMinutes(1));

        assertThrows(EmailException.class, () -> get(cache));
    }

    @Test
    void neverFallsBackToATokenThatWasRefused() throws Exception {
        FailingAfterFirst source = new FailingAfterFirst();
        AccessTokenCache cache = new AccessTokenCache(source, clock);
        AccessToken first = cache.get(null, TIMEOUTS);
        clock.advance(Duration.ofMinutes(56));

        // Another send reports the refusal while this one refreshes.
        source.beforeFailing = () -> cache.invalidate(first);
        assertThrows(EmailException.class, () -> get(cache));
        // And from then on there is nothing to fall back to.
        assertThrows(EmailException.class, () -> get(cache));
    }

    /** Some services need several requests in a row for one token. */
    @Test
    void waitsForAsManyRequestsAsARefreshCanTake() {
        AccessTokenSource threeRequests = new AccessTokenSource() {

            @Override
            public AccessToken fetch(HttpTransport transport, Timeouts timeouts) {
                return nextToken(transport, timeouts);
            }

            @Override
            public int maxRequests() {
                return 3;
            }
        };

        assertThat(new AccessTokenCache(this::nextToken, clock).maxWaitMillis(new Timeouts(1000, 2000)), is(3000L));
        assertThat(new AccessTokenCache(threeRequests, clock).maxWaitMillis(new Timeouts(1000, 2000)), is(9000L));
    }

    @Test
    void sharesOneRefreshBetweenConcurrentSends() throws Exception {
        BlockedSource source = new BlockedSource();
        AccessTokenCache cache = new AccessTokenCache(source, clock);

        Future<String> refreshing = threads.submit(() -> get(cache));
        source.awaitStart();
        Waiter waiting = new Waiter(cache);
        waiting.awaitBlocked();
        source.release.countDown();

        assertThat(refreshing.get(10, TimeUnit.SECONDS), is("Bearer token-1"));
        assertThat(waiting.result.get(10, TimeUnit.SECONDS), is("Bearer token-1"));
        assertThat(fetches.get(), is(1));
    }

    /** Repeating it one after the other would hold each waiting transaction for a timeout more than the last. */
    @Test
    void sharesAFailedRefreshWithTheSendsThatWaitedForIt() throws Exception {
        BlockedSource source = new BlockedSource();
        source.failure = new EmailException("refused");
        AccessTokenCache cache = new AccessTokenCache(source, clock);

        Future<String> refreshing = threads.submit(() -> get(cache));
        source.awaitStart();
        Waiter waiting = new Waiter(cache);
        waiting.awaitBlocked();
        source.release.countDown();

        for (Future<String> send : List.of(refreshing, waiting.result)) {
            Throwable cause = assertThrows(ExecutionException.class, () -> send.get(10, TimeUnit.SECONDS)).getCause();
            assertThat(cause, is(instanceOf(EmailException.class)));
            assertThat(cause.getMessage(), is("refused"));
        }
        assertThat(fetches.get(), is(1));
    }

    @Test
    void keepsUsingAValidTokenWhileAnotherSendRefreshesIt() throws Exception {
        BlockedSource source = new BlockedSource();
        source.release.countDown();
        AccessTokenCache cache = new AccessTokenCache(source, clock);
        get(cache);
        source.reset();
        clock.advance(Duration.ofMinutes(56));

        Future<String> refreshing = threads.submit(() -> get(cache));
        source.awaitStart();
        // On this thread: it would never return if it waited for the refresh.
        assertThat(get(cache), is("Bearer token-1"));
        source.release.countDown();

        assertThat(refreshing.get(10, TimeUnit.SECONDS), is("Bearer token-2"));
        assertThat(get(cache), is("Bearer token-2"));
    }

    @Test
    void stopsWaitingForASlowRefresh() throws Exception {
        BlockedSource source = new BlockedSource();
        AccessTokenCache cache = new AccessTokenCache(source, clock);
        threads.submit(() -> get(cache));
        source.awaitStart();

        EmailException thrown = assertThrows(EmailException.class, () -> cache.get(null, new Timeouts(1, 1)));

        assertThat(thrown.getMessage(), containsString("Timed out waiting for the access token"));
        assertThat(thrown.getMessage(), not(containsString("token-1")));
        source.release.countDown();
    }

    private AccessToken nextToken(HttpTransport transport, Timeouts timeouts) {
        return new AccessToken(new Secret("token-" + fetches.incrementAndGet()), lifetime);
    }

    private static String get(AccessTokenCache cache) throws EmailException {
        return cache.get(null, TIMEOUTS).bearer();
    }

    /** A source that issues one token and refuses every other request. */
    private final class FailingAfterFirst implements AccessTokenSource {

        private final AtomicInteger failures = new AtomicInteger();
        private Runnable beforeFailing = () -> { };

        @Override
        public AccessToken fetch(HttpTransport transport, Timeouts timeouts) throws EmailException {
            if (fetches.get() == 0) {
                return nextToken(transport, timeouts);
            }
            failures.incrementAndGet();
            beforeFailing.run();
            throw new EmailException("refused for admin@example.com\ntwice");
        }
    }

    /** A source that answers when the test lets it. */
    private final class BlockedSource implements AccessTokenSource {

        private volatile CountDownLatch started = new CountDownLatch(1);
        private volatile CountDownLatch release = new CountDownLatch(1);
        private volatile EmailException failure;

        @Override
        public AccessToken fetch(HttpTransport transport, Timeouts timeouts) throws EmailException {
            AccessToken token = nextToken(transport, timeouts);
            started.countDown();
            try {
                assertThat(release.await(10, TimeUnit.SECONDS), is(true));
            } catch (InterruptedException e) {
                throw new EmailException("interrupted", e);
            }
            if (failure != null) {
                throw failure;
            }
            return token;
        }

        private void awaitStart() throws InterruptedException {
            assertThat(started.await(10, TimeUnit.SECONDS), is(true));
        }

        private void reset() {
            started = new CountDownLatch(1);
            release = new CountDownLatch(1);
        }
    }

    /** A send on a thread of its own, observed until it really waits for the other one's refresh. */
    private final class Waiter {

        private final CompletableFuture<Thread> thread = new CompletableFuture<>();
        private final Future<String> result;

        private Waiter(AccessTokenCache cache) {
            result = threads.submit(() -> {
                thread.complete(Thread.currentThread());
                return get(cache);
            });
        }

        private void awaitBlocked() throws Exception {
            Thread waiter = thread.get(10, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (waiter.getState() != Thread.State.TIMED_WAITING) {
                assertThat("the send never waited", System.nanoTime() < deadline, is(true));
                Thread.onSpinWait();
            }
        }
    }

    private static final class MutableClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-23T10:00:00Z");

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
