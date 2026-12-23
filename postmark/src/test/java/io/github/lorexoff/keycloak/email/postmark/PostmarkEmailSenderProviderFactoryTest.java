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
import java.util.List;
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

class PostmarkEmailSenderProviderFactoryTest {

    private static PostmarkConfig configure(Map<String, String> options, Map<String, String> environment) {
        return PostmarkConfig.from(new SenderOptions("postmark", "Postmark", options::get, environment::get));
    }

    @Test
    void needsOnlyAToken() {
        PostmarkConfig config = configure(Map.of("server-token", "fake-option-token"), Map.of());

        assertThat(config.serverToken().value(), is("fake-option-token"));
        assertThat(config.endpoint(), is(URI.create("https://api.postmarkapp.com/email")));
        assertThat(config.messageStream(), is("outbound"));
        assertThat(config.toString(), not(containsString("fake-option-token")));
    }

    @Test
    void takesTheTokenFromTheEnvironmentAndTheOptionFirst() {
        Map<String, String> environment = Map.of("POSTMARK_SERVER_TOKEN", "fake-environment-token");

        assertThat(configure(Map.of(), environment).serverToken().value(), is("fake-environment-token"));
        assertThat(configure(Map.of("server-token", "fake-option-token"), environment).serverToken().value(),
                is("fake-option-token"));
    }

    @Test
    void readsTheStreamAndTheEndpoint() {
        PostmarkConfig config = configure(Map.of("server-token", "fake", "message-stream", "keycloak",
                "endpoint", "http://localhost:8500/stub/"), Map.of());

        assertThat(config.messageStream(), is("keycloak"));
        assertThat(config.endpoint(), is(URI.create("http://localhost:8500/stub/email")));
    }

    @Test
    void refusesAMissingOrUnusableValue() {
        assertThat(assertThrows(SenderConfigurationException.class, () -> configure(Map.of(), Map.of()))
                .getMessage(), containsString("POSTMARK_SERVER_TOKEN"));
        assertThat(assertThrows(SenderConfigurationException.class,
                () -> configure(Map.of("server-token", "bad\ntoken"), Map.of()))
                .getMessage(), not(containsString("bad")));
        assertThrows(SenderConfigurationException.class,
                () -> configure(Map.of("server-token", "fake", "endpoint", "api.postmarkapp.com"), Map.of()));
    }

    @Test
    void describesItsOptionsAndMarksTheToken() {
        PostmarkEmailSenderProviderFactory factory = new PostmarkEmailSenderProviderFactory();
        List<ProviderConfigProperty> metadata = factory.getConfigMetadata();

        assertThat(factory.getId(), is("postmark"));
        assertThat(factory.order(), is(0));
        assertThat(metadata.stream().map(ProviderConfigProperty::getName).toList(),
                contains("server-token", "message-stream", "endpoint", "connect-timeout", "read-timeout"));
        assertThat(metadata.stream().filter(ProviderConfigProperty::isSecret)
                .map(ProviderConfigProperty::getName).toList(), contains("server-token"));
    }
}
