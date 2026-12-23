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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SenderOptionsTest {

    private static final String DEFAULT_URL = "https://api.example.com";

    private final Map<String, String> configured = new HashMap<>();
    private final Map<String, String> environment = new HashMap<>();
    private final SenderOptions options = new SenderOptions("example", "Example Mail", configured::get, environment::get);

    @Test
    void prefersTheOptionThenTheVariablesInOrder() {
        assertThat(options.optional("domain", "FIRST", "SECOND"), is(nullValue()));

        environment.put("SECOND", "from-second");
        assertThat(options.optional("domain", "FIRST", "SECOND"), is("from-second"));
        environment.put("FIRST", "from-first");
        assertThat(options.optional("domain", "FIRST", "SECOND"), is("from-first"));
        configured.put("domain", "from-option");
        assertThat(options.required("domain", "FIRST", "SECOND"), is("from-option"));
    }

    @Test
    void treatsABlankValueAsAbsent() {
        configured.put("domain", "  ");
        environment.put("FIRST", "");

        assertThat(options.optional("domain", "FIRST"), is(nullValue()));
    }

    @Test
    void saysWhatToSetWhenARequiredOptionIsMissing() {
        assertThat(failure(() -> options.required("domain")),
                is("No domain configured for the Example Mail email sender. Set --spi-email-sender--example--domain"));
        assertThat(failure(() -> options.requiredSecret("api-key", "FIRST", "SECOND")),
                is("No api-key configured for the Example Mail email sender. Set --spi-email-sender--example--api-key,"
                        + " or FIRST or SECOND in the server environment"));
        assertThat(failure(() -> options.oneOf("region", List.of("eu", "us"), null)),
                containsString("--spi-email-sender--example--region"));
    }

    @Test
    void acceptsOnlyTheListedValues() {
        assertThat(options.oneOf("region", List.of("eu", "us"), "us"), is("us"));

        configured.put("region", "eu");
        assertThat(options.oneOf("region", List.of("eu", "us"), "us"), is("eu"));

        configured.put("region", "evil.example.com/");
        assertThat(failure(() -> options.oneOf("region", List.of("eu", "us"), "us")),
                is("spi-email-sender--example--region must be one of eu, us, but is 'evil.example.com/'"));
    }

    @Test
    void namesTheVariableWhenTheValueCameFromIt() {
        environment.put("EXAMPLE_REGION", "mars");

        assertThat(failure(() -> options.oneOf("region", List.of("eu", "us"), "us", "EXAMPLE_REGION")),
                is("EXAMPLE_REGION must be one of eu, us, but is 'mars'"));
    }

    @Test
    void readsASecretFromTheOptionOrTheEnvironment() {
        assertThat(options.optionalSecret("api-key", "EXAMPLE_API_KEY"), is(nullValue()));

        environment.put("EXAMPLE_API_KEY", "key-from-env\n");
        assertThat(options.requiredSecret("api-key", "EXAMPLE_API_KEY").value(), is("key-from-env"));
        configured.put("api-key", "key-from-option");
        assertThat(options.optionalSecret("api-key", "EXAMPLE_API_KEY").value(), is("key-from-option"));
    }

    @Test
    void namesTheSettingButNeverTheSecretItRefuses() {
        configured.put("api-key", "key-123\r\nX-Injected: 1");

        SenderConfigurationException thrown =
                assertThrows(SenderConfigurationException.class, () -> options.requiredSecret("api-key"));

        assertThat(thrown.getMessage(),
                is("spi-email-sender--example--api-key contains a character that is not printable ASCII"));
        assertThat(thrown.getCause(), is(nullValue()));
    }

    @Test
    void readsAUrlWithoutItsTrailingSlashes() {
        assertThat(options.url("endpoint", DEFAULT_URL), is(URI.create(DEFAULT_URL)));

        configured.put("endpoint", "http://localhost:8080/base//");
        assertThat(options.url("endpoint", DEFAULT_URL), is(URI.create("http://localhost:8080/base")));
    }

    @ParameterizedTest
    @CsvSource({
            "localhost:8080,             must be absolute",
            "/relative,                  must be absolute",
            "ftp://example.com,          must be http or https",
            "https://example.com/?x=1,   no query string or fragment",
            "https://example.com/#x,     no query string or fragment",
            "https://exa mple.com,       is not a valid Example Mail endpoint URL"})
    void refusesAUrlThatCannotTakeAPath(String url, String reason) {
        configured.put("endpoint", url);

        String message = failure(() -> options.url("endpoint", DEFAULT_URL));

        assertThat(message, containsString(reason));
        assertThat(message, containsString("'" + url + "'"));
        assertThat(message, containsString("spi-email-sender--example--endpoint"));
    }

    /** The endpoint is logged at startup, and the errors are too. */
    @ParameterizedTest
    @ValueSource(strings = {"https://user:hunter2@example.com", "https://hunter2@example.com/?x=1",
            "https://user:hunter2/@example.com", "https://user:hunter2 @example.com", "user:hunter2@example.com",
            "ftp://user:hunter2@example.com"})
    void neverQuotesThePasswordInAUrl(String url) {
        configured.put("endpoint", url);

        SenderConfigurationException thrown =
                assertThrows(SenderConfigurationException.class, () -> options.url("endpoint", DEFAULT_URL));

        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertThat(t.toString(), not(containsString("hunter2")));
        }
    }

    @Test
    void readsTheTimeouts() {
        assertThat(options.timeouts(), is(new Timeouts(10_000, 10_000)));

        configured.put("connect-timeout", "2500");
        configured.put("read-timeout", " 7000 ");
        assertThat(options.timeouts(), is(new Timeouts(2500, 7000)));
    }

    @ParameterizedTest
    @CsvSource({"0,must be positive", "-1,must be positive", "10s,must be a whole number of milliseconds"})
    void refusesAnUnusableTimeout(String value, String reason) {
        configured.put("read-timeout", value);

        assertThat(failure(options::timeouts), containsString("spi-email-sender--example--read-timeout " + reason));
    }

    private static String failure(Executable executable) {
        return assertThrows(SenderConfigurationException.class, executable).getMessage();
    }
}
