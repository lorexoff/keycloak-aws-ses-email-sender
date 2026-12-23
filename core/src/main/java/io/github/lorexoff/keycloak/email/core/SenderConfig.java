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

import java.net.URI;

/** What a service read from its server options, kept for the life of the server. */
public interface SenderConfig {

    /**
     * Where the messages go. It is logged at startup, so it must hold no secret and nothing about a realm,
     * and it is checked for HTTPS.
     */
    URI endpoint();

    /** What tells this configuration from another in the startup log, such as {@code region eu-central-1}, or empty. */
    default String description() {
        return "";
    }
}
