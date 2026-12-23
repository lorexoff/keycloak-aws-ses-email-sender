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

import java.util.Arrays;
import java.util.List;

/**
 * The clouds that have Exchange Online and Microsoft Graph. They are separate: an application registered in one,
 * and a token issued by it, are unknown to the others.
 * <p>
 * The hosts are those of <a href="https://learn.microsoft.com/en-us/graph/deployments">Microsoft Graph national cloud
 * deployments</a>. That page names {@code login.chinacloudapi.cn} for China, while the Microsoft Entra page on
 * national clouds and the list of hosts to allow name {@code login.partner.microsoftonline.cn}. Microsoft Entra's own
 * instance metadata settles it: the second is the preferred name and the first an alias of it.
 */
enum MicrosoftCloud {

    GLOBAL("global", "https://login.microsoftonline.com", "https://graph.microsoft.com"),
    US_GOV("us-gov", "https://login.microsoftonline.us", "https://graph.microsoft.us"),
    US_DOD("us-dod", "https://login.microsoftonline.us", "https://dod-graph.microsoft.us"),
    CHINA("china", "https://login.partner.microsoftonline.cn", "https://microsoftgraph.chinacloudapi.cn");

    private final String id;
    private final String authorityHost;
    private final String graphRoot;

    MicrosoftCloud(String id, String authorityHost, String graphRoot) {
        this.id = id;
        this.authorityHost = authorityHost;
        this.graphRoot = graphRoot;
    }

    static List<String> ids() {
        return Arrays.stream(values()).map(MicrosoftCloud::id).toList();
    }

    /** @param id one of {@link #ids()} */
    static MicrosoftCloud of(String id) {
        return Arrays.stream(values()).filter(cloud -> cloud.id.equals(id)).findFirst().orElseThrow();
    }

    String id() {
        return id;
    }

    String authorityHost() {
        return authorityHost;
    }

    String graphRoot() {
        return graphRoot;
    }
}
