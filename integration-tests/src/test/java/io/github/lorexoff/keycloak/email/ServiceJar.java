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

package io.github.lorexoff.keycloak.email;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;

/**
 * Checks that the server runs the jar a user installs.
 * <p>
 * The test framework resolves a module of this build through Quarkus' workspace, which falls back to the
 * module's {@code target/classes} when it finds no jar. The server would then get a jar without the core
 * classes, or with the core classes in their original package, and not the shaded one that is released.
 */
public final class ServiceJar {

    private ServiceJar() {
    }

    /**
     * @param keycloakHome   the server's {@code kc.home.dir}, asked of the running server
     * @param artifactId     the service's artifact
     * @param servicePackage the service's own package, which must hold every class in the jar, the
     *                       relocated core included
     */
    public static void assertDeployedWithRelocatedCore(String keycloakHome, String artifactId, String servicePackage)
            throws IOException {
        List<Path> jars;
        try (Stream<Path> providers = Files.list(Path.of(keycloakHome, "providers"))) {
            jars = providers.filter(file -> file.getFileName().toString().endsWith(artifactId + ".jar")).toList();
        }
        assertThat("jars of " + artifactId + " in providers/", jars, hasSize(1));

        List<String> entries;
        try (JarFile jar = new JarFile(jars.get(0).toFile())) {
            entries = jar.stream().filter(entry -> !entry.isDirectory()).map(JarEntry::getName).toList();
        }
        String serviceDirectory = servicePackage.replace('.', '/') + "/";
        assertThat(entries, hasItem(startsWith(serviceDirectory + "internal/core/")));
        assertThat(entries, everyItem(anyOf(startsWith(serviceDirectory), startsWith("META-INF/"))));
    }
}
