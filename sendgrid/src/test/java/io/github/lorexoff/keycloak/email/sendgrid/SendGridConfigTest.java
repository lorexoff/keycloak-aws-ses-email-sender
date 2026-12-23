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
package io.github.lorexoff.keycloak.email.sendgrid;

import java.util.HashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.SenderConfigurationException;
import io.github.lorexoff.keycloak.email.core.SenderOptions;
import org.keycloak.provider.ProviderConfigProperty;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SendGridConfigTest {

    private final Map<String, String> options = new HashMap<>();
    private final Map<String, String> environment = new HashMap<>();

    @Test
    void readsTheKeyFromTheEnvironmentAndSendsToTheGlobalRegion() {
        environment.put("SENDGRID_API_KEY", "SG.from-environment\n");

        SendGridConfig config = config();

        assertThat(config.apiKey().value(), is("SG.from-environment"));
        assertThat(config.endpoint().toString(), is("https://api.sendgrid.com/v3/mail/send"));
        assertThat(config.description(), is("region global"));
        assertThat(config.toString(), not(containsString("SG.from-environment")));
    }

    @Test
    void prefersTheOptionAndSelectsTheEuHost() {
        environment.put("SENDGRID_API_KEY", "SG.from-environment");
        options.put("api-key", "SG.from-option");
        options.put("region", "eu");

        assertThat(config().apiKey().value(), is("SG.from-option"));
        assertThat(config().endpoint().toString(), is("https://api.eu.sendgrid.com/v3/mail/send"));
    }

    @Test
    void letsTheEndpointOverrideTheRegionHost() {
        options.put("api-key", "SG.key");
        options.put("region", "eu");
        options.put("endpoint", "http://localhost:8080/stub/");

        assertThat(config().endpoint().toString(), is("http://localhost:8080/stub/v3/mail/send"));
    }

    @Test
    void refusesBadValuesWithoutQuotingTheKey() {
        assertThat(failure(), containsString("--spi-email-sender--sendgrid--api-key, or SENDGRID_API_KEY"));

        options.put("api-key", "SG.secret\nkey");
        assertThat(failure(), not(containsString("SG.secret")));

        options.put("api-key", "SG.key");
        options.put("region", "us");
        assertThat(failure(), containsString("must be one of global, eu, but is 'us'"));

        options.put("region", "eu");
        options.put("endpoint", "api.sendgrid.com");
        assertThat(failure(), containsString("SendGrid endpoint URL"));
    }

    @Test
    void marksOnlyTheKeyAsSecret() {
        SendGridEmailSenderProviderFactory factory = new SendGridEmailSenderProviderFactory();

        assertThat(factory.getConfigMetadata().stream().map(ProviderConfigProperty::getName).toList(),
                contains("api-key", "region", "endpoint", "connect-timeout", "read-timeout"));
        assertThat(factory.getConfigMetadata().stream().filter(ProviderConfigProperty::isSecret)
                .map(ProviderConfigProperty::getName).toList(), contains("api-key"));
    }

    private String failure() {
        return assertThrows(SenderConfigurationException.class, this::config).getMessage();
    }

    private SendGridConfig config() {
        return SendGridConfig.from(new SenderOptions("sendgrid", "SendGrid", options::get, environment::get));
    }
}
