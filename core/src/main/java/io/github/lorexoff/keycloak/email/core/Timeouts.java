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

import java.util.Map;

/**
 * How long one HTTP request may take.
 *
 * @param connectMillis TCP connect timeout
 * @param readMillis    socket read timeout
 */
public record Timeouts(int connectMillis, int readMillis) {

    /**
     * The timeouts of a send for one realm.
     * <p>
     * Realm-level timeouts win over the server-wide ones, mirroring the SMTP sender, so an administrator
     * who has already tuned the realm's mail timeouts keeps them after the switch. An absent or unusable
     * value leaves the server-wide one.
     */
    public Timeouts forRealm(Map<String, String> realmConfig) {
        return new Timeouts(millis(realmConfig.get("connectionTimeout"), connectMillis),
                millis(realmConfig.get("timeout"), readMillis));
    }

    private static int millis(String realmValue, int fallback) {
        if (realmValue == null || realmValue.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(realmValue.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
