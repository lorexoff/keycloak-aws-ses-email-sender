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

package io.github.lorexoff.keycloak.email.google;

import java.util.Set;

import io.github.lorexoff.keycloak.email.core.ServiceText;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * An error answer of the Gmail API or of the IAM Credentials API.
 *
 * @param status  the HTTP status
 * @param reason  Gmail's {@code errors[0].reason}, otherwise the canonical {@code status} that every Google API
 *                sends, or empty
 * @param message Google's text, safe to show, or empty
 */
record GoogleApiError(int status, String reason, String message) {

    /** For the administrator only: nothing sends the message again. */
    private static final String TEMPORARY = " [temporary: try again later]";

    /** Gmail reports an exceeded rate as 403 as well as 429. */
    private static final Set<String> RATE_REASONS = Set.of("rateLimitExceeded", "userRateLimitExceeded");

    static GoogleApiError parse(TransportResponse response) {
        JsonNode error = response.json().path("error");
        String reason = error.path("errors").path(0).path("reason").asText("");
        return new GoogleApiError(response.status(),
                ServiceText.safe(reason.isBlank() ? error.path("status").asText("") : reason),
                ServiceText.safe(error.path("message").asText("")));
    }

    String describe(String what) {
        return what + " (HTTP " + status + (reason.isBlank() ? "" : ", " + reason) + ")"
                + (message.isBlank() ? "" : ": " + message)
                + (RATE_REASONS.contains(reason) ? TEMPORARY : temporary(status));
    }

    /** The remark for a status that says "not now" rather than "no", or an empty string. */
    static String temporary(int status) {
        return status == 429 || status >= 500 ? TEMPORARY : "";
    }
}
