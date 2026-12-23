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

package io.github.lorexoff.keycloak.email.microsoft;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

/** Microsoft Entra ID and Microsoft Graph, on two paths of the test framework's HTTP server. */
final class GraphStub implements HttpHandler {

    /**
     * The framework's server is shared by every test class, so the context path is unique. Its address is a
     * constant because the server configuration is built before the server is injected; {@link #register} checks it.
     */
    private static final String AUTHORITY = "127.0.0.1:8500";
    private static final String CONTEXT_PATH = "/microsoft-365-integration-test";

    static final String ENTRA_URL = "http://" + AUTHORITY + CONTEXT_PATH + "/entra";
    static final String GRAPH_URL = "http://" + AUTHORITY + CONTEXT_PATH + "/graph";
    static final String TOKEN_PREFIX = "fake.graph.token.";

    final List<Request> tokenRequests = Collections.synchronizedList(new ArrayList<>());
    final List<Request> messages = Collections.synchronizedList(new ArrayList<>());

    /** How Graph answers the next messages. */
    volatile int status = 202;
    volatile String body = "";

    /** Never repeats within a test run, although each test has its own stub and the server keeps the token. */
    private static volatile int issuedTokens;

    void register(HttpServer server) {
        assertThat("the endpoint options must point at the injected HTTP server",
                server.getAddress().getHostString() + ":" + server.getAddress().getPort(), equalTo(AUTHORITY));
        server.createContext(CONTEXT_PATH, this);
    }

    static void unregister(HttpServer server) {
        server.removeContext(CONTEXT_PATH);
    }

    static String lastToken() {
        return TOKEN_PREFIX + issuedTokens;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        Request request = Request.read(exchange);
        if (request.path().startsWith("/entra/")) {
            tokenRequests.add(request);
            issuedTokens++;
            respond(exchange, 200, "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + lastToken()
                    + "\"}");
        } else {
            messages.add(request);
            respond(exchange, status, body);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("request-id", "graph-request-1");
        try {
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        } finally {
            exchange.close();
        }
    }

    /** @param path decoded, below the context path */
    record Request(String method, String path, Headers headers, String body) {

        private static Request read(HttpExchange exchange) throws IOException {
            Headers headers = new Headers();
            headers.putAll(exchange.getRequestHeaders());
            return new Request(exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath().substring(CONTEXT_PATH.length()), headers,
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
