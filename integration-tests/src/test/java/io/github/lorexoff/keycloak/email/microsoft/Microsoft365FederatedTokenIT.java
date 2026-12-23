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

package io.github.lorexoff.keycloak.email.microsoft;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.keycloak.models.UserModel;
import org.keycloak.testframework.annotations.InjectHttpServer;
import org.keycloak.testframework.annotations.InjectRealm;
import org.keycloak.testframework.annotations.InjectUser;
import org.keycloak.testframework.annotations.KeycloakIntegrationTest;
import org.keycloak.testframework.realm.ManagedRealm;
import org.keycloak.testframework.realm.ManagedUser;
import org.keycloak.testframework.server.KeycloakServerConfig;
import org.keycloak.testframework.server.KeycloakServerConfigBuilder;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

/** Workload identity federation: a server of its own, because a server authenticates in one way. */
@KeycloakIntegrationTest(config = Microsoft365FederatedTokenIT.ServerConfig.class)
public class Microsoft365FederatedTokenIT {

    private static final String FAKE_ASSERTION = "fake.service-account.jwt";

    @InjectRealm(config = Microsoft365EmailSenderIT.SenderRealmConfig.class)
    ManagedRealm realm;

    @InjectUser(config = Microsoft365EmailSenderIT.RecipientConfig.class)
    ManagedUser user;

    @InjectHttpServer
    HttpServer httpServer;

    private final GraphStub stub = new GraphStub();

    @BeforeEach
    public void registerStub() {
        stub.register(httpServer);
    }

    @AfterEach
    public void unregisterStub() {
        GraphStub.unregister(httpServer);
    }

    @Test
    public void exchangesTheTokenOfThePlatform() {
        realm.admin().users().get(user.getId())
                .executeActionsEmail(List.of(UserModel.RequiredAction.UPDATE_PASSWORD.name()));

        assertThat(stub.tokenRequests, hasSize(1));
        assertThat(List.of(stub.tokenRequests.get(0).body().split("&")).stream().sorted().toList(), equalTo(List.of(
                "client_assertion=" + FAKE_ASSERTION,
                "client_assertion_type=urn%3Aietf%3Aparams%3Aoauth%3Aclient-assertion-type%3Ajwt-bearer",
                "client_id=" + Microsoft365EmailSenderIT.CLIENT_ID,
                "grant_type=client_credentials",
                "scope=https%3A%2F%2Fgraph.microsoft.com%2F.default")));
        assertThat(stub.messages, hasSize(1));
        assertThat(stub.messages.get(0).headers().get("Authorization"),
                equalTo(List.of("Bearer " + GraphStub.lastToken())));
    }

    public static class ServerConfig implements KeycloakServerConfig {

        @Override
        public KeycloakServerConfigBuilder configure(KeycloakServerConfigBuilder config) {
            try {
                Path file = Files.createTempFile("federated-token", null);
                file.toFile().deleteOnExit();
                Files.writeString(file, FAKE_ASSERTION + "\n");
                return Microsoft365EmailSenderIT.sender(config).spiOption("email-sender",
                        Microsoft365EmailSenderProviderFactory.PROVIDER_ID, "federated-token-file", file.toString());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
