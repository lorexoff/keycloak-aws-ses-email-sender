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

package io.github.lorexoff.keycloak.email.postmark;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.lorexoff.keycloak.email.core.ApiEmailSenderProvider;
import io.github.lorexoff.keycloak.email.core.ComposedMessage;
import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.ServiceText;
import io.github.lorexoff.keycloak.email.core.Timeouts;
import io.github.lorexoff.keycloak.email.core.TransportRequest;
import io.github.lorexoff.keycloak.email.core.TransportResponse;

import org.keycloak.email.EmailException;

import com.fasterxml.jackson.databind.JsonNode;
import org.jboss.logging.Logger;

import static org.keycloak.utils.StringUtil.isNotBlank;

/** Sends Keycloak's transactional email with one call of Postmark's {@code POST /email}. */
class PostmarkEmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(PostmarkEmailSenderProvider.class);

    /** Said once per server: on every send it would be noise. */
    private static final AtomicBoolean ENVELOPE_FROM_WARNING_EMITTED = new AtomicBoolean();

    private final PostmarkConfig config;

    PostmarkEmailSenderProvider(PostmarkConfig config, HttpTransport transport) {
        super(PostmarkConfig.SERVICE_NAME, transport, config.timeouts());
        this.config = config;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        if (isNotBlank(realmConfig.get("envelopeFrom"))
                && ENVELOPE_FROM_WARNING_EMITTED.compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which is ignored: Postmark sets the envelope"
                    + " sender itself, to the Return-Path configured for the sending domain in Postmark.");
        }

        TransportRequest request = TransportRequest.postJson(config.endpoint(),
                Map.of("Accept", "application/json", "X-Postmark-Server-Token", config.serverToken().value()),
                payload(message), timeouts);
        TransportResponse response = transport.send(PostmarkConfig.SERVICE_NAME, request);

        JsonNode body = response.json();
        JsonNode errorCode = body.path("ErrorCode");
        // A 2xx answer that says nothing is not a refusal: failing it would report a failure for an email that
        // may well arrive, and the user would ask for another.
        boolean refused = !response.isSuccessful() || !errorCode.isMissingNode() && errorCode.asInt(-1) != 0;
        if (refused) {
            throw refusal(response, body);
        }
        String messageId = body.path("MessageID").asText("");
        return "messageId=" + (messageId.isBlank() ? "unknown" : ServiceText.safe(messageId));
    }

    private Map<String, Object> payload(ComposedMessage message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("From", message.fromMailbox());
        payload.put("To", message.recipient());
        payload.put("ReplyTo", message.replyToMailbox());
        payload.put("Subject", message.subject());
        if (message.textBody() != null) {
            payload.put("TextBody", message.textBody());
        }
        if (message.htmlBody() != null) {
            payload.put("HtmlBody", message.htmlBody());
        }
        payload.put("MessageStream", config.messageStream());
        // Tracking rewrites the action links through Postmark's redirector and adds a pixel. The server's
        // settings can turn it on, so it is switched off on every message.
        payload.put("TrackOpens", false);
        payload.put("TrackLinks", "None");
        return payload;
    }

    private static EmailException refusal(TransportResponse response, JsonNode body) {
        int status = response.status();
        JsonNode code = body.path("ErrorCode");
        String errorCode = code.isValueNode() ? ServiceText.safe(code.asText()) : null;
        String text = ServiceText.safe(body.path("Message").asText(null));
        // The text stays out of the log: it can name a recipient.
        logger.warnf("Postmark refused an email: status=%d error=%s", status,
                errorCode == null ? "unknown" : errorCode);

        StringBuilder description = new StringBuilder("Postmark rejected the message (HTTP ").append(status);
        if (errorCode != null) {
            description.append(", ").append(errorCode);
        }
        description.append(')');
        if (text != null && !text.isBlank()) {
            description.append(": ").append(text);
        }
        String advice = advice(status, code.asInt(0));
        if (advice != null) {
            description.append(" [").append(advice).append(']');
        }
        return new EmailException(description.toString());
    }

    private static String advice(int status, int errorCode) {
        // The status 413 and the ErrorCode 413 mean different things.
        if (status == 413) {
            return "the message is larger than Postmark accepts";
        }
        return switch (errorCode) {
            case 10 -> "check that server-token is the Server API token of the sending server, not an account token";
            case 300 -> "check the realm's From and Reply to settings";
            case 406 -> "the recipient is suppressed: reactivate the address under Suppressions of the message stream";
            case 412 -> "the account is pending approval: until then it can only send to the From domain";
            case 413 -> "the account is not approved to send: contact Postmark";
            case 1235 -> "the message-stream option names a stream that the server does not have";
            default -> status == 429 || status >= 500 ? "temporary: try again later" : null;
        };
    }
}
