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

import java.util.Base64;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.AccessToken;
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

/**
 * Sends Keycloak's email as a Google Workspace user, through the Gmail API.
 * <p>
 * The API takes the complete MIME message, so a recipient gets the same bytes Keycloak's SMTP sender would
 * have sent.
 */
public class GoogleWorkspaceEmailSenderProvider extends ApiEmailSenderProvider {

    private static final Logger logger = Logger.getLogger(GoogleWorkspaceEmailSenderProvider.class);

    private final GoogleWorkspaceConfig config;

    GoogleWorkspaceEmailSenderProvider(GoogleWorkspaceConfig config, HttpTransport transport) {
        super(GoogleWorkspaceConfig.SERVICE_NAME, transport, config.timeouts());
        this.config = config;
    }

    @Override
    protected String deliver(HttpTransport transport, Timeouts timeouts, ComposedMessage message,
                             Map<String, String> realmConfig) throws EmailException {
        if (isNotBlank(realmConfig.get("envelopeFrom")) && config.envelopeFromWarning().compareAndSet(false, true)) {
            logger.warn("The realm sets an envelope-from address, which is ignored: the Gmail API has no parameter for"
                    + " it, and Gmail chooses the envelope sender for the Workspace user that sends the message.");
        }

        AccessToken token = config.accessToken().get(transport, timeouts);
        // Google's samples send the message both with and without padding.
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(message.mime());
        TransportResponse response = transport.send(GoogleWorkspaceConfig.SERVICE_NAME, TransportRequest.postJson(
                config.endpoint(), Map.of("Authorization", token.bearer()), Map.of("raw", raw), timeouts));
        if (response.status() == 401) {
            config.accessToken().invalidate(token);
        }

        JsonNode body = response.json();
        if (!response.isSuccessful() || body.path("error").isObject()) {
            GoogleApiError error = GoogleApiError.parse(response);
            throw new EmailException(error.describe(GoogleWorkspaceConfig.SERVICE_NAME + " rejected the message")
                    + ("domainPolicy".equals(error.reason()) ? " [the Workspace administrator does not let this service"
                            + " account use Gmail: check the domain-wide delegation and the API controls in the Admin"
                            + " console, and that Gmail is on for the sender]" : ""));
        }
        // An accepted message without an id is still an accepted message: failing would make the user ask for another.
        String id = body.path("id").asText("");
        return "id=" + (id.isBlank() ? "unknown" : ServiceText.safe(id));
    }
}
