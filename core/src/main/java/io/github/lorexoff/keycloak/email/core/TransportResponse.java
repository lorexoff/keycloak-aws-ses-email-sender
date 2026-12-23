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
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;

/**
 * The response of an {@link HttpTransport} exchange.
 *
 * @param status  HTTP status code
 * @param headers response headers; look them up through {@link #header(String)}, never directly:
 *                services do not always send the casing they document
 * @param body    response body, empty when there is none
 */
public record TransportResponse(int status, Map<String, String> headers, byte[] body) {

    public TransportResponse {
        headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        body = body == null ? new byte[0] : body.clone();
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /**
     * The body as JSON, or a missing node when it is anything else.
     * <p>
     * A body that is not JSON is unremarkable in an error — a proxy or a load balancer in front of the
     * service answers in HTML — and the status still carries the diagnosis.
     */
    public JsonNode json() {
        try {
            JsonNode json = JsonSerialization.mapper.readTree(body);
            return json == null ? MissingNode.getInstance() : json;
        } catch (IOException e) {
            return MissingNode.getInstance();
        }
    }

    /** Without the headers and the body, which can carry a token. */
    @Override
    public String toString() {
        return "HTTP " + status;
    }

    public boolean isSuccessful() {
        return status >= 200 && status < 300;
    }

    /** Case-insensitive header lookup, as HTTP requires. */
    public String header(String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
