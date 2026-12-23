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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SecretTest {

    @Test
    void dropsTheNewlineThatAMountedSecretEndsWith() {
        assertThat(new Secret(" \tkey-123\r\n").value(), is("key-123"));
    }

    @Test
    void printsNothingOfTheValue() {
        record Holder(Secret apiKey) {
        }

        assertThat(new Secret("key-123").toString(), is("<secret>"));
        assertThat(new Holder(new Secret("key-123")).toString(), not(containsString("key-123")));
    }

    /** It goes into a header, where a line break would start another one. */
    @ParameterizedTest
    @ValueSource(strings = {"key-123\r\nX-Injected: 1", "key-123\n456", "key-123\u0000456", "key-123\u007f456",
            "key-123\tb", "key-123è", "\u201ckey-123\u201d"})
    void refusesWhatCannotGoIntoAHeaderWithoutQuotingIt(String value) {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> new Secret(value));

        assertThat(thrown.getMessage(), is("contains a character that is not printable ASCII"));
    }

    @Test
    void refusesAnEmptyValue() {
        assertThrows(IllegalArgumentException.class, () -> new Secret(" \n"));
    }
}
