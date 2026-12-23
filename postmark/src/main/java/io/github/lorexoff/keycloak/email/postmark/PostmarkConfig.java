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

import java.net.URI;

import io.github.lorexoff.keycloak.email.core.Secret;
import io.github.lorexoff.keycloak.email.core.SenderConfig;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

/** The server options of the Postmark sender. */
record PostmarkConfig(URI endpoint, Secret serverToken, String messageStream, Timeouts timeouts)
        implements SenderConfig {

    static final String SERVICE_NAME = "Postmark";

    static final String DEFAULT_URL = "https://api.postmarkapp.com";

    /** The transactional stream every Postmark server has. */
    static final String DEFAULT_MESSAGE_STREAM = "outbound";

    static PostmarkConfig from(SenderOptions options) {
        Secret token = options.requiredSecret("server-token", "POSTMARK_SERVER_TOKEN");
        URI base = options.url(SenderOptions.ENDPOINT, DEFAULT_URL);
        String stream = options.optional("message-stream");
        return new PostmarkConfig(URI.create(base + "/email"), token,
                stream == null ? DEFAULT_MESSAGE_STREAM : stream.strip(), options.timeouts());
    }

    @Override
    public String description() {
        return "message stream " + messageStream;
    }
}
