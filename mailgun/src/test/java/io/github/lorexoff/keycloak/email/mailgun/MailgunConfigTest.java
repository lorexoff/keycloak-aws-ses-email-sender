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
package io.github.lorexoff.keycloak.email.mailgun;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import io.github.lorexoff.keycloak.email.core.TestSessions;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.provider.ProviderConfigProperty;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MailgunConfigTest {

    private static final String KEY = "fake-mailgun-key";

    private final Map<String, String> options = new HashMap<>(Map.of("api-key", KEY, "domain", "mg.example.com"));
    private final Map<String, String> environment = new HashMap<>();

    private MailgunConfig config() {
        return MailgunConfig.from(new SenderOptions("mailgun", "Mailgun", options::get, environment::get));
    }

    private String error() {
        return assertThrows(SenderConfigurationException.class, this::config).getMessage();
    }

    @Test
    void defaultsToTheUsRegionAndTenSeconds() {
        MailgunConfig config = config();

        assertThat(config.endpoint(), is(URI.create("https://api.mailgun.net/v3/mg.example.com/messages.mime")));
        assertThat(config.timeouts(), is(new Timeouts(10_000, 10_000)));
        assertThat(config.description(), is("domain mg.example.com, region us"));
        assertThat(config.toString(), not(containsString(KEY)));
    }

    @Test
    void takesTheHostFromTheRegion() {
        options.put("region", "eu");
        assertThat(config().endpoint().getHost(), is("api.eu.mailgun.net"));
        options.put("region", "au");
        assertThat(config().endpoint().getHost(), is("api.au.mailgun.net"));
    }

    @Test
    void letsTheEndpointOverrideTheHost() {
        options.put("region", "eu");
        options.put("endpoint", "http://localhost:8500/stub/");

        assertThat(config().endpoint(), is(URI.create("http://localhost:8500/stub/v3/mg.example.com/messages.mime")));
    }

    @Test
    void readsTheTimeouts() {
        options.put("connect-timeout", "1000");
        options.put("read-timeout", "2000");

        assertThat(config().timeouts(), is(new Timeouts(1000, 2000)));
    }

    @Test
    void fallsBackToTheEnvironmentAndPrefersTheOptions() {
        environment.put("MAILGUN_API_KEY", "fake-environment-key");
        environment.put("MAILGUN_DOMAIN", "env.example.com");
        assertThat(config().apiKey().value(), is(KEY));
        assertThat(config().domain(), is("mg.example.com"));

        options.clear();
        assertThat(config().apiKey().value(), is("fake-environment-key"));
        assertThat(config().domain(), is("env.example.com"));
    }

    @Test
    void requiresTheKeyAndTheDomain() {
        options.remove("api-key");
        assertThat(error(), allOf(containsString("spi-email-sender--mailgun--api-key"),
                containsString("MAILGUN_API_KEY")));

        options.put("api-key", KEY);
        options.remove("domain");
        assertThat(error(), allOf(containsString("spi-email-sender--mailgun--domain"),
                containsString("MAILGUN_DOMAIN")));
    }

    @Test
    void refusesADomainThatIsNotAHostName() {
        for (String domain : List.of("localhost", "mg.example.com/x", "../v4", "mg..example.com", "-mg.example.com",
                "mg.example.com.", "mg.example.com?a=b", "mg.example.com#a", "mg.example.com:443", "user@example.com",
                "https://mg.example.com", "mg.example.com\n", "mg.ex%2Fample.com", "straße.example.com",
                "a".repeat(64) + ".com", ("a".repeat(60) + ".").repeat(5) + "com")) {
            options.put("domain", domain);
            assertThat(domain, error(), containsString("not a valid Mailgun sending domain"));
        }
    }

    @Test
    void refusesBadValuesWithoutQuotingTheKey() {
        options.put("region", "EU");
        assertThat(error(), containsString("must be one of us, eu, au"));

        options.remove("region");
        options.put("api-key", "fake-key\nsecond-line");
        assertThat(error(), not(containsString("second-line")));

        options.put("api-key", KEY);
        options.put("read-timeout", "10s");
        assertThat(error(), containsString("whole number"));
    }

    @Test
    void describesItsOptionsAndMarksTheKeyAsSecret() {
        MailgunEmailSenderProviderFactory factory = new MailgunEmailSenderProviderFactory();

        assertThat(factory.getId(), is("mailgun"));
        assertThat(factory.getConfigMetadata().stream().map(ProviderConfigProperty::getName).toList(),
                contains("api-key", "domain", "region", "endpoint", "connect-timeout", "read-timeout"));
        assertThat(factory.getConfigMetadata().stream().filter(ProviderConfigProperty::isSecret)
                .map(ProviderConfigProperty::getName).toList(), contains("api-key"));
        assertThat(factory.createSender(config(), request -> null), instanceOf(MailgunEmailSenderProvider.class));
        assertThrows(SenderConfigurationException.class, () -> factory.create(TestSessions.withHttpClient()));
    }
}
