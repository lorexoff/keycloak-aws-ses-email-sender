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

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

class ServiceTextTest {

    @Test
    void leavesOrdinaryTextAlone() {
        assertThat(ServiceText.safe("Email address is not verified: è così"),
                is("Email address is not verified: è così"));
        assertThat(ServiceText.safe("x".repeat(500)), is("x".repeat(500)));
        assertThat(ServiceText.safe(null), is(nullValue()));
    }

    @Test
    void redactsAddresses() {
        assertThat(ServiceText.safe("Rejected user.name+tag@mail.example.com, sorry"),
                is("Rejected <address redacted>, sorry"));
    }

    /** NEL and the Unicode separators end a line in some log viewers just as a line feed does. */
    @Test
    void replacesEachRunOfControlCharactersWithOneSpace() {
        assertThat(ServiceText.safe("first\r\n\tsecond\u0085third\u2028\u2029fourth\u0000"),
                is("first second third fourth "));
    }

    @Test
    void capsTheLength() {
        String safe = ServiceText.safe("word ".repeat(200_000));

        assertThat(safe.length(), is(lessThanOrEqualTo(500)));
        assertThat(safe, startsWith("word word"));
        assertThat(safe, endsWith("…"));
    }

    /** Cut in the middle, an address no longer looks like one, and redaction would let the rest through. */
    @Test
    void neverLeavesPartOfAnAddressAtTheCut() {
        for (int padding = 470; padding <= 500; padding++) {
            String safe = ServiceText.safe(" ".repeat(padding) + "alice@example.com was refused");

            assertThat("padding " + padding, safe, not(containsString("alice")));
            assertThat("padding " + padding, safe.length(), is(lessThanOrEqualTo(500)));
        }
    }

    /** At every position of the cut: in the quotes, right after them, in the domain. */
    @ParameterizedTest
    @ValueSource(strings = {
            "o'alice+alice@alice.example",
            "\"alice@alice.example,alice alice\"@alice.example",
            "\"alice\\\"alice\\\\ alice\"@alice.example",
            "alice.\"alice, alice\".alice@alice.example"})
    void neverLeavesPartOfAnUnusualAddressAtTheCut(String address) {
        for (int visible = 1; visible <= address.length(); visible++) {
            String safe = ServiceText.safe("Bad \"to\": ".repeat(60).substring(0, 500 - visible - 1) + " " + address
                    + " was refused");

            for (String fragment : List.of("al", "o'", "\\")) {
                assertThat(visible + " visible characters", safe, not(containsString(fragment)));
            }
            assertThat(safe, startsWith("Bad \"to\": Bad"));
            assertThat("the text before the address stays", safe.length(), is(greaterThanOrEqualTo(350)));
        }
    }

    @Test
    void capsATextThatRedactionMadeLonger() {
        assertThat(ServiceText.safe("a@b.co ".repeat(70)).length(), is(500));
    }
}
