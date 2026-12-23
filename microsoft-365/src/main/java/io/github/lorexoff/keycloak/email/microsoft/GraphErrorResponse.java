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

import java.util.Set;

import io.github.lorexoff.keycloak.email.core.ServiceText;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A refusal from Microsoft Graph, in the
 * <a href="https://learn.microsoft.com/en-us/graph/errors">documented error format</a>. Its texts are already safe
 * to log.
 *
 * @param code      the error code, or {@code null} when the body has none
 * @param message   the text that goes with it, or {@code null}
 * @param requestId what Microsoft support finds the request by, or {@code null}
 */
record GraphErrorResponse(int status, String code, String message, String requestId) {

    /** Documented for 404 at https://learn.microsoft.com/en-us/troubleshoot/exchange/user-and-shared-mailboxes/rest-api-is-not-yet-supported-for-this-mailbox-error */
    private static final Set<String> NO_CLOUD_MAILBOX =
            Set.of("MailboxNotEnabledForRESTAPI", "MailboxNotSupportedForRESTAPI");

    static GraphErrorResponse parse(TransportResponse response) {
        JsonNode error = response.json().path("error");
        String requestId = response.header("request-id");
        if (requestId == null) {
            // The same page spells the name in both ways.
            JsonNode inner = error.has("innerError") ? error.path("innerError") : error.path("innererror");
            requestId = text(inner, "request-id");
        }
        return new GraphErrorResponse(response.status(), ServiceText.safe(text(error, "code")),
                ServiceText.safe(text(error, "message")), ServiceText.safe(requestId));
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asText("");
        return value.isBlank() ? null : value;
    }

    /** For the administrator who reads the failure in the console or in the server log. */
    String describe() {
        StringBuilder description = new StringBuilder(Microsoft365Config.SERVICE_NAME)
                .append(" rejected the message (HTTP ").append(status);
        if (code != null) {
            description.append(", ").append(code);
        }
        description.append(')');
        if (message != null) {
            description.append(": ").append(message);
        }
        String advice = advice();
        if (advice != null) {
            description.append(" [").append(advice).append(']');
        }
        if (requestId != null) {
            description.append(" [request-id: ").append(requestId).append(']');
        }
        return description.toString();
    }

    /** What the usual refusals mean here: Microsoft's texts name neither the setting nor the permission. */
    private String advice() {
        if ("ErrorSendAsDenied".equals(code)) {
            return "the sending mailbox may not send as the realm's From address: use an address of the sending"
                    + " mailbox as From, or allow the mailbox to send as that address";
        }
        if (status == 403 || "ErrorAccessDenied".equals(code)) {
            return "the application may not send from this mailbox: check its Mail.Send permission, or the scope of"
                    + " its role assignment in Exchange Online, where a change takes up to two hours";
        }
        if (status == 404 || (code != null && NO_CLOUD_MAILBOX.contains(code))) {
            return "the sender must be a mailbox hosted in Exchange Online";
        }
        if (status == 429) {
            return "temporary: the mailbox or the application exceeded a sending or request limit";
        }
        return status >= 500 ? "temporary: the failure is on the side of Microsoft 365" : null;
    }
}
