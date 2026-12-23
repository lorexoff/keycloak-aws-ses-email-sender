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

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.TransportRequest;

/** What the test classes share: options that are complete for each way to authenticate, and Google's answers. */
final class Fixtures {

    static final String SERVICE_ACCOUNT = "keycloak@fake-project.iam.gserviceaccount.com";
    static final String AUDIENCE = "//iam.googleapis.com/projects/123456789/locations/global/workloadIdentityPools/"
            + "fake-pool/providers/fake-provider";
    static final String SENDER = "mailer@example.com";
    static final String FROM = "noreply@example.com";
    static final String RECIPIENT = "user@example.org";

    static final String GMAIL_TOKEN = "fake-gmail-token";
    static final String CALLER_TOKEN = "fake-caller-token";

    private Fixtures() {
    }

    static Map<String, String> metadataOptions() {
        return new HashMap<>(Map.of("service-account", SERVICE_ACCOUNT, "sender", SENDER));
    }

    static GoogleWorkspaceConfig config(Map<String, String> options, HttpTransport metadata, Clock clock) {
        return config(options, Map.of(), metadata, clock);
    }

    static GoogleWorkspaceConfig config(Map<String, String> options, Map<String, String> environment,
                                        HttpTransport metadata, Clock clock) {
        return GoogleWorkspaceConfig.from(new SenderOptions(GoogleWorkspaceEmailSenderProviderFactory.PROVIDER_ID,
                GoogleWorkspaceConfig.SERVICE_NAME, options::get, environment::get), metadata, clock);
    }

    static String token(String token) {
        return "{\"access_token\":\"" + token + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}";
    }

    static Map<String, String> form(TransportRequest request) {
        Map<String, String> form = new HashMap<>();
        for (String field : request.bodyAsString().split("&")) {
            String[] parts = field.split("=", 2);
            form.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return form;
    }

    /** A clock that a test moves. */
    static final class TestClock extends Clock {

        private Instant now = Instant.parse("2026-12-23T10:00:00Z");

        void advance(Duration duration) {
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
            throw new UnsupportedOperationException();
        }
    }
}
