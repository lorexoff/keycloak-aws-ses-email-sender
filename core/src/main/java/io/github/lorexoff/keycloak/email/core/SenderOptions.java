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
import java.net.URISyntaxException;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Reads the server options of one email sender ({@code --spi-email-sender--<provider id>--<key>}), each
 * with environment variables as a fallback, tried in order.
 * <p>
 * A blank value counts as absent, in both places: docker compose's {@code KEY: ${VAR:-}} form injects an
 * empty string rather than omitting the variable. Every failure is a {@link SenderConfigurationException}
 * that names the option, or the variable the value came from.
 */
public final class SenderOptions {

    public static final String ENDPOINT = "endpoint";
    public static final String CONNECT_TIMEOUT = "connect-timeout";
    public static final String READ_TIMEOUT = "read-timeout";

    static final int DEFAULT_TIMEOUT_MILLIS = 10_000;

    private final String providerId;
    private final String serviceName;
    private final UnaryOperator<String> options;
    private final UnaryOperator<String> environment;

    /**
     * @param options     looks up an option by its key, {@code Config.Scope::get} on a server
     * @param environment looks up an environment variable, {@code System::getenv} on a server
     */
    public SenderOptions(String providerId, String serviceName, UnaryOperator<String> options,
                         UnaryOperator<String> environment) {
        this.providerId = providerId;
        this.serviceName = serviceName;
        this.options = options;
        this.environment = environment;
    }

    /** @return the value exactly as it was configured, or {@code null} when there is none */
    public String optional(String key, String... environmentVariables) {
        Setting setting = find(key, environmentVariables);
        return setting == null ? null : setting.value;
    }

    public String required(String key, String... environmentVariables) {
        return require(key, environmentVariables).value;
    }

    /**
     * One of a fixed set of values, such as a region or a cloud.
     *
     * @param defaultValue the value when none is configured, or {@code null} to require one
     */
    public String oneOf(String key, List<String> allowed, String defaultValue, String... environmentVariables) {
        Setting setting = defaultValue == null ? require(key, environmentVariables) : find(key, environmentVariables);
        if (setting == null) {
            return defaultValue;
        }
        if (!allowed.contains(setting.value)) {
            throw new SenderConfigurationException(setting.name + " must be one of " + String.join(", ", allowed)
                    + ", but is '" + setting.value + "'");
        }
        return setting.value;
    }

    /** @return the secret, or {@code null} when there is none */
    public Secret optionalSecret(String key, String... environmentVariables) {
        Setting setting = find(key, environmentVariables);
        return setting == null ? null : secret(setting);
    }

    public Secret requiredSecret(String key, String... environmentVariables) {
        return secret(require(key, environmentVariables));
    }

    private static Secret secret(Setting setting) {
        try {
            return new Secret(setting.value);
        } catch (IllegalArgumentException e) {
            throw new SenderConfigurationException(setting.name + " " + e.getMessage());
        }
    }

    /**
     * An absolute HTTP URL, to which a path can be appended.
     *
     * @param defaultUrl the URL when none is configured, also the example in the error messages
     */
    public URI url(String key, String defaultUrl, String... environmentVariables) {
        Setting setting = find(key, environmentVariables);
        return setting == null ? URI.create(defaultUrl)
                : parseUrl(setting.value, serviceName + " " + key + " URL (" + setting.name + ")", defaultUrl);
    }

    /**
     * Checks a URL that has to be absolute, HTTP or HTTPS, and without user info, query or fragment.
     *
     * @param what    what the URL is, for the error messages
     * @param example a valid one, for the error messages
     * @return the URL without its trailing slashes: a path is appended to it, and {@code https://host//}
     *         would otherwise produce {@code //path}
     */
    public static URI parseUrl(String value, String what, String example) {
        // Everything before an @ may be a password, also in a value that does not parse as a URL.
        String quoted = "'" + value.replaceFirst("(?s)^.*@", "<redacted>@") + "'";
        URI url;
        try {
            url = new URI(stripTrailingSlashes(value));
        } catch (URISyntaxException e) {
            // The original exception carries the whole value in its own message.
            throw new SenderConfigurationException(quoted + " is not a valid " + what,
                    value.contains("@") ? new URISyntaxException(quoted, e.getReason()) : e);
        }
        if (url.getScheme() == null || url.getHost() == null) {
            throw new SenderConfigurationException(quoted + " is not a usable " + what
                    + ": it must be absolute, for example " + example);
        }
        if (!isHttps(url) && !"http".equalsIgnoreCase(url.getScheme())) {
            // The transport speaks HTTP only, so any other scheme parses happily at boot and then
            // fails on every single send.
            throw new SenderConfigurationException("The " + what + " must be http or https, but is " + quoted);
        }
        if (url.getRawUserInfo() != null) {
            // The senders would not use it, and the endpoint is logged at startup.
            throw new SenderConfigurationException("The " + what + " must carry no user name or password,"
                    + " but is " + quoted);
        }
        if (url.getRawQuery() != null || url.getRawFragment() != null) {
            // Appending the operation path to a URL that already has a query string would bury it
            // inside that query — the request would be posted to "/" and the service would answer 404,
            // a long way from the typo that caused it.
            throw new SenderConfigurationException("The " + what + " must carry no query string or fragment,"
                    + " but is " + quoted);
        }
        return url;
    }

    static boolean isHttps(URI url) {
        return "https".equalsIgnoreCase(url.getScheme());
    }

    private static String stripTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    /** The {@value #CONNECT_TIMEOUT} and {@value #READ_TIMEOUT} options, ten seconds each by default. */
    public Timeouts timeouts() {
        return new Timeouts(timeout(CONNECT_TIMEOUT), timeout(READ_TIMEOUT));
    }

    /**
     * Converts a malformed value into a configuration error rather than letting it escape.
     * <p>
     * {@code Config.Scope.getInt} throws a bare {@link NumberFormatException}, which would escape the
     * factory's "this provider is not the one in use" branch and stop a server that sends over SMTP from
     * booting at all. The typo is an easy one to make: most Keycloak duration options are written
     * {@code 10s}.
     */
    private int timeout(String key) {
        Setting setting = find(key);
        if (setting == null) {
            return DEFAULT_TIMEOUT_MILLIS;
        }
        int millis;
        try {
            millis = Integer.parseInt(setting.value.trim());
        } catch (NumberFormatException e) {
            throw new SenderConfigurationException(setting.name + " must be a whole number of"
                    + " milliseconds, but is '" + setting.value + "'");
        }
        if (millis <= 0) {
            throw new SenderConfigurationException(setting.name + " must be positive; an"
                    + " unbounded timeout would hold a Keycloak transaction open for as long as the network takes"
                    + " to give up");
        }
        return millis;
    }

    private Setting require(String key, String... environmentVariables) {
        Setting setting = find(key, environmentVariables);
        if (setting == null) {
            throw new SenderConfigurationException("No " + key + " configured for the " + serviceName
                    + " email sender. Set --" + optionName(key)
                    + (environmentVariables.length == 0 ? ""
                            : ", or " + String.join(" or ", environmentVariables) + " in the server environment"));
        }
        return setting;
    }

    private Setting find(String key, String... environmentVariables) {
        String option = options.apply(key);
        if (isPresent(option)) {
            return new Setting(optionName(key), option);
        }
        for (String variable : environmentVariables) {
            String value = environment.apply(variable);
            if (isPresent(value)) {
                return new Setting(variable, value);
            }
        }
        return null;
    }

    private String optionName(String key) {
        return "spi-email-sender--" + providerId + "--" + key;
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    /** A configured value and the name an administrator finds it under. Not a record: it can hold a secret. */
    private static final class Setting {

        private final String name;
        private final String value;

        private Setting(String name, String value) {
            this.name = name;
            this.value = value;
        }
    }
}
