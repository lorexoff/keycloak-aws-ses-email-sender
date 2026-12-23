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

package io.github.lorexoff.keycloak.email.aws;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.aws.credentials.AwsEnvironment;
import io.github.lorexoff.keycloak.email.core.SenderOptions;

import org.keycloak.Config;

/** An {@link AwsEnvironment} backed by plain maps, so tests never touch the real process state. */
public final class TestEnvironment implements AwsEnvironment {

    private final Map<String, String> variables = new HashMap<>();
    private final Map<String, String> properties = new HashMap<>();

    private Path userHome = Paths.get("/nonexistent-home");

    public static TestEnvironment empty() {
        return new TestEnvironment();
    }

    public TestEnvironment with(String name, String value) {
        variables.put(name, value);
        return this;
    }

    public TestEnvironment withProperty(String name, String value) {
        properties.put(name, value);
        return this;
    }

    public TestEnvironment withUserHome(Path home) {
        this.userHome = home;
        return this;
    }

    /** The sender's options as a server reads them, with this environment as their fallback. */
    SenderOptions senderOptions() {
        return new SenderOptions(AwsSesEmailSenderProviderFactory.PROVIDER_ID, AwsSesConfig.SERVICE_NAME,
                Config.scope("emailSender", "aws-ses")::get, this::getenv);
    }

    @Override
    public String getenv(String name) {
        return variables.get(name);
    }

    @Override
    public String getProperty(String name) {
        return properties.get(name);
    }

    @Override
    public Path userHome() {
        return userHome;
    }
}
