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

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

/**
 * One outbound HTTP call, described in full before it is executed.
 * <p>
 * The request is a value object on purpose: a service that authenticates by signature (AWS SigV4) signs
 * a byte-exact rendering of method, URI, headers and body, so the bytes that are signed and the bytes
 * that reach the socket must come from the same immutable object. Anything that lets a layer below add
 * or rewrite a signed header invalidates the signature.
 *
 * @param method               HTTP method, uppercase
 * @param uri                  absolute request URI
 * @param headers              headers to place on the request, insertion-ordered
 * @param body                 request body, empty (never {@code null}) for bodyless requests
 * @param connectTimeoutMillis TCP connect timeout
 * @param readTimeoutMillis    socket read timeout
 */
public record TransportRequest(String method, URI uri, Map<String, String> headers, byte[] body,
                             int connectTimeoutMillis, int readTimeoutMillis) {

    public static final byte[] NO_BODY = new byte[0];

    public TransportRequest {
        headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        body = body == null ? NO_BODY : body.clone();
    }

    public static TransportRequest get(URI uri, Map<String, String> headers, int connectTimeoutMillis, int readTimeoutMillis) {
        return new TransportRequest("GET", uri, headers, NO_BODY, connectTimeoutMillis, readTimeoutMillis);
    }

    /**
     * A POST of {@code payload} as JSON.
     *
     * @param headers what the service needs besides {@code Content-Type}
     */
    public static TransportRequest postJson(URI uri, Map<String, String> headers, Object payload, Timeouts timeouts)
            throws EmailException {
        try {
            return post(uri, headers, "application/json", JsonSerialization.writeValueAsBytes(payload), timeouts);
        } catch (IOException e) {
            throw new EmailException("Failed to serialise the request to " + uri.getHost(), e);
        }
    }

    /**
     * A POST of {@code form} as {@code application/x-www-form-urlencoded}.
     *
     * @param headers what the service needs besides {@code Content-Type}
     */
    public static TransportRequest postForm(URI uri, Map<String, String> headers, Map<String, String> form,
                                            Timeouts timeouts) {
        String body = form.entrySet().stream()
                .map(field -> encode(field.getKey()) + "=" + encode(field.getValue()))
                .collect(Collectors.joining("&"));
        return post(uri, headers, "application/x-www-form-urlencoded", body.getBytes(StandardCharsets.UTF_8), timeouts);
    }

    private static TransportRequest post(URI uri, Map<String, String> headers, String contentType, byte[] body,
                                         Timeouts timeouts) {
        return new TransportRequest("POST", uri, headers, body, timeouts.connectMillis(), timeouts.readMillis())
                .withHeaders(Map.of("Content-Type", contentType));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** Without the headers, the query and the body, which carry credentials and the message. */
    @Override
    public String toString() {
        return method + " " + uri.getScheme() + "://" + uri.getHost() + uri.getRawPath();
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public TransportRequest withHeaders(Map<String, String> additional) {
        Map<String, String> merged = new LinkedHashMap<>(headers);
        merged.putAll(additional);
        return new TransportRequest(method, uri, merged, body, connectTimeoutMillis, readTimeoutMillis);
    }
}
