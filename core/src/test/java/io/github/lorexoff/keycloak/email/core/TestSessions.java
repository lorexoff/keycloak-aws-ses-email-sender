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

import java.lang.reflect.Proxy;

import org.keycloak.connections.httpclient.HttpClientProvider;
import org.keycloak.models.KeycloakSession;

/** A Keycloak session for the tests of a sender's factory. */
public final class TestSessions {

    private TestSessions() {
    }

    /**
     * A session that answers {@code getProvider} with an {@link HttpClientProvider} and does nothing
     * else. Both interfaces are JDK proxies rather than hand-written classes because both gain methods
     * between server versions, and an implementation of either would stop compiling on the next one.
     * There is no mocking framework on this classpath by design. The HTTP client itself is never touched
     * — {@code create} only stores it — so the provider proxy may answer {@code null}.
     */
    public static KeycloakSession withHttpClient() {
        Object httpClientProvider = Proxy.newProxyInstance(HttpClientProvider.class.getClassLoader(),
                new Class<?>[]{HttpClientProvider.class}, (proxy, method, arguments) -> null);
        return (KeycloakSession) Proxy.newProxyInstance(KeycloakSession.class.getClassLoader(),
                new Class<?>[]{KeycloakSession.class}, (proxy, method, arguments) ->
                        "getProvider".equals(method.getName()) ? httpClientProvider : null);
    }
}
