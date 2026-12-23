# Google Workspace

Provider id `google-workspace`, jar `keycloak-email-sender-google-workspace-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

This provider sends realm email as a **Google Workspace user**, through the **Gmail API**. It authenticates as a
Google Cloud service account that your Workspace administrator has allowed to send mail for your users
(*domain-wide delegation*).

- **No stored secret** with two of the three ways to authenticate. Google keeps the service account's key and signs
  with it (`signJwt`), and Keycloak proves who it is with the identity of its platform: GKE, Compute Engine, or any
  Kubernetes cluster that Google Cloud trusts. A service account key file works too, and is a secret.
- **The same email as with SMTP.** Gmail receives the complete message, built the way Keycloak's SMTP sender builds it.
- **No extra dependencies.** No Google SDK and no third-party library in the jar.

> [!WARNING]
> **Domain-wide delegation cannot be limited to one user.** Whoever controls the service account can send as
> **anyone in the domain**. Read [Permissions](#permissions) before you set it up.

### How it works

```mermaid
sequenceDiagram
    autonumber
    participant KC as Keycloak (google-workspace provider)
    participant ID as Metadata server or Google STS
    participant IAM as IAM Credentials API
    participant OA as Google OAuth 2.0
    participant GM as Gmail API
    KC->>ID: Identity of the platform
    ID-->>KC: Google Cloud access token
    KC->>IAM: signJwt "service account, on behalf of the sender"
    IAM-->>KC: Signed JWT
    KC->>OA: Exchange the JWT
    OA-->>KC: Access token of the sender, scope gmail.send only
    KC->>GM: POST /gmail/v1/users/me/messages/send (MIME message)
    GM-->>KC: Message id
```

The token is kept for about an hour, so most emails need only the last request. With a key file,
Keycloak signs the JWT itself and the first two steps do not exist.

**Not tried with a real account.** The provider was written from Google's documentation and tested against stubs
of these APIs. What the documentation does not settle is marked as *not verified* on this page.

## Requirements

- A Keycloak version listed under [Compatibility](../../README.md#compatibility).
- A Google Workspace domain, and a super administrator to authorise the delegation. A personal Gmail account cannot be
  used: it has no domain-wide delegation.
- A Workspace user to send as, with Gmail. A dedicated one, such as `noreply@example.com`, is advisable: it receives
  the replies, keeps a copy of every email, and its sending limits are not shared with a person.
- A Google Cloud project. [Google recommends](https://knowledge.workspace.google.com/admin/apps/domain-wide-delegation-best-practices)
  one that holds only this service account.

## Set up the service

### 1. Create the service account

Enable the APIs and
[create a service account](https://docs.cloud.google.com/iam/docs/service-accounts-create) for Keycloak. It needs no
role in the project.

```bash
gcloud services enable gmail.googleapis.com iamcredentials.googleapis.com --project=PROJECT_ID
gcloud iam service-accounts create keycloak-mail --project=PROJECT_ID
gcloud iam service-accounts describe keycloak-mail@PROJECT_ID.iam.gserviceaccount.com --format='value(oauth2ClientId)'
```

The last command prints the numeric **client ID** for the next step.

### 2. Authorise it in Google Workspace

As a super administrator, following
[Google's instructions](https://knowledge.workspace.google.com/admin/apps/control-api-access-with-domain-wide-delegation):

1. In the [Admin console](https://admin.google.com), open **Security › Access and data control › API controls ›
   Manage Domain Wide Delegation**.
2. Click **Add new**.
3. In **Client ID**, enter the numeric client ID, not the email address.
4. In **OAuth scopes**, enter `https://www.googleapis.com/auth/gmail.send` and nothing else.
5. Click **Authorize**.

It usually works within minutes, but Google says that it can take up to 24 hours. If your organisation uses multi-party
approval, a second super administrator has to approve it.

### 3. Let Keycloak use the service account

Choose one.

#### On GKE (`metadata`, the default)

With [Workload Identity Federation for GKE](https://docs.cloud.google.com/kubernetes-engine/docs/how-to/workload-identity)
enabled on the cluster and its node pool, let Keycloak's Kubernetes service account sign as `keycloak-mail`:

```bash
gcloud iam service-accounts add-iam-policy-binding keycloak-mail@PROJECT_ID.iam.gserviceaccount.com \
  --role=roles/iam.serviceAccountTokenCreator \
  --member='principal://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/CLUSTER_PROJECT_ID.svc.id.goog/subject/ns/NAMESPACE/sa/KSA_NAME'
```

`PROJECT_NUMBER` is the number of the cluster's project. The `iam.gke.io/gcp-service-account` annotation is not needed.
If you use it anyway, Keycloak runs as the annotated service account, and that account is the one that needs the role:
`roles/iam.workloadIdentityUser` alone does not allow signing.

#### On Compute Engine (`metadata`)

Grant `roles/iam.serviceAccountTokenCreator` on `keycloak-mail` to the service account attached to the instance, as
`--member=serviceAccount:…`. The role is needed even if the attached account is `keycloak-mail` itself. The instance's
access scopes must include `cloud-platform`.

#### On another Kubernetes cluster (`workload-identity-federation`)

1. Follow [Google's guide](https://docs.cloud.google.com/iam/docs/workload-identity-federation-with-kubernetes) to
   create a workload identity pool and an OIDC provider that trusts your cluster, with the mapping
   `google.subject=assertion.sub`. Enable `sts.googleapis.com` in the project too.
2. Let Keycloak's Kubernetes service account sign as `keycloak-mail`:

   ```bash
   gcloud iam service-accounts add-iam-policy-binding keycloak-mail@PROJECT_ID.iam.gserviceaccount.com \
     --role=roles/iam.serviceAccountTokenCreator \
     --member='principal://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/subject/system:serviceaccount:NAMESPACE:KSA_NAME'
   ```

3. Mount a projected token whose audience is the provider, as shown under
   [Another Kubernetes cluster](#another-kubernetes-cluster).

Google's credential configuration file (`"type": "external_account"`) is not used: the two options below replace it.

#### Anywhere, with a key (`key-file`)

[Create a JSON key](https://docs.cloud.google.com/iam/docs/keys-create-delete) for `keycloak-mail` and mount it as a
file that only Keycloak can read. No role is needed. The key does not expire by default and works from anywhere, so
[Google advises against it](https://docs.cloud.google.com/iam/docs/best-practices-for-managing-service-account-keys)
for domain-wide delegation: use it only where the other two are impossible, and rotate it.

## Install

**1. Install the provider.** Download `keycloak-email-sender-google-workspace-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's `providers/`
directory. Each release lists the jar's SHA-256.

**2. Select it and build the server.**

```bash
bin/kc.sh build --spi-email-sender--provider=google-workspace
bin/kc.sh start --optimized \
  --spi-email-sender--google-workspace--service-account=keycloak-mail@PROJECT_ID.iam.gserviceaccount.com \
  --spi-email-sender--google-workspace--sender=noreply@example.com
```

Selecting the provider is a build-time option, so it takes effect through `kc.sh build`, not through a restart alone.

**3. Configure the realm email settings.** Set *From* to the address in `sender`, or to one of its verified
aliases. The Admin Console also requires a *Host*: enter any placeholder, such as `google`. **Test connection** then
sends a real email.

### Container image

```dockerfile
# syntax=docker/dockerfile:1
FROM quay.io/keycloak/keycloak:26.8.4 AS builder
# Replace <version> and <sha256> with the values of the release you install.
ADD --chmod=644 \
    --checksum=sha256:<sha256> \
    https://github.com/lorexoff/keycloak-email-senders/releases/download/v<version>/keycloak-email-sender-google-workspace-<version>.jar \
    /opt/keycloak/providers/
ENV KC_SPI_EMAIL_SENDER__PROVIDER=google-workspace
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.4
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

### GKE

```yaml
# in the Keycloak pod spec
serviceAccountName: KSA_NAME
containers:
  - name: keycloak
    env:
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__SERVICE_ACCOUNT
        value: keycloak-mail@PROJECT_ID.iam.gserviceaccount.com
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__SENDER
        value: noreply@example.com
```

### Another Kubernetes cluster

```yaml
# in the Keycloak pod spec
serviceAccountName: KSA_NAME
containers:
  - name: keycloak
    env:
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__AUTHENTICATION
        value: workload-identity-federation
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__SERVICE_ACCOUNT
        value: keycloak-mail@PROJECT_ID.iam.gserviceaccount.com
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__SENDER
        value: noreply@example.com
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__FEDERATED_TOKEN_FILE
        value: /var/run/secrets/google/token
      - name: KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__FEDERATION_AUDIENCE
        value: //iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID
    volumeMounts:
      - name: google-token
        mountPath: /var/run/secrets/google
        readOnly: true
volumes:
  - name: google-token
    projected:
      sources:
        - serviceAccountToken:
            path: token
            expirationSeconds: 3600
            # The same provider, with https: in front
            audience: https://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID
```

### Outbound connections

Allow HTTPS (443) to:

| Host | `metadata` | `workload-identity-federation` | `key-file` |
|---|---|---|---|
| `gmail.googleapis.com` | yes | yes | yes |
| `oauth2.googleapis.com` | yes | yes | yes |
| `iamcredentials.googleapis.com` | yes | yes | |
| `sts.googleapis.com` | | yes | |

`metadata` also needs the metadata server, `metadata.google.internal`. With a strict network policy on GKE, allow
`169.254.169.252/32` on port 988, and `169.254.169.254/32` on port 80 with Dataplane V2
([Google's note](https://docs.cloud.google.com/kubernetes-engine/docs/concepts/workload-identity)).

The four public hosts are called with Keycloak's own HTTP client, so its proxy and truststore settings apply. The
metadata server is always called directly.

## Configuration

All options are set as `--spi-email-sender--google-workspace--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__GOOGLE_WORKSPACE__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `authentication` | | `metadata` | `metadata`, `workload-identity-federation` or `key-file`. See [Let Keycloak use the service account](#3-let-keycloak-use-the-service-account). |
| `service-account` | | **required**, except with `key-file` | Email address of the service account that has domain-wide delegation. With `key-file` it comes from the file, and this option is ignored. |
| `sender` | | **required** | Address of the Workspace user that every realm sends as. See [Realm email settings](#realm-email-settings). |
| `federated-token-file` | | **required** with `workload-identity-federation` | Path of the projected token. It is read again whenever a token is needed. |
| `federation-audience` | | **required** with `workload-identity-federation` | Full resource name of the pool's provider, starting with `//iam.googleapis.com/projects/`. |
| `key-file` | `GOOGLE_APPLICATION_CREDENTIALS` | **required** with `key-file` | Path of the JSON key. The variable is read only with `authentication=key-file`. The file is read again whenever a token is needed, so a rotated key needs no restart. |
| `endpoint` | | `https://gmail.googleapis.com` | Overrides the Gmail API URL, for a local stub in tests. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection, for each request. |
| `read-timeout` | | `10000` | Milliseconds to wait for the response, for each request. Kept short on purpose, because the send runs inside a Keycloak transaction. |

Tokens are always requested from Google's own addresses. There is **deliberately no option to change them**, because
whoever receives the signed JWT can send as your users. The `token_uri` in a key file is ignored for the same reason.

## Realm email settings

| Realm setting | What it does with Google Workspace |
|---|---|
| From | Sender of the message. It must be the address in `sender` or one of its verified aliases, and it never changes the user that Keycloak sends as. |
| From display name | Display name in the message. Whether Gmail always keeps it is not verified. |
| Reply to, Reply to display name | `Reply-To` header, defaulting to From as with SMTP |
| Envelope from | Ignored, with one warning per server: the Gmail API has no parameter for it, and Gmail chooses the envelope sender. |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

**From must be the address in `sender` or one of its verified aliases**
([send-as aliases](https://developers.google.com/workspace/gmail/api/guides/alias_and_signature_settings)). Set
`sender` to the user's primary address, also when *From* is an alias. The provider does not check this: Gmail decides.
Google does not document what the API does with any other From: it may refuse the message or replace the address.

**With several realms**, every realm sends as the same user, and each realm's *From* has to be one of that user's
addresses. The realms also share its sending limits and its *Sent* folder. A realm administrator can choose among those
addresses, but cannot choose another user: delegation covers the whole domain, so that decision belongs to whoever
configures the server.

## Permissions

| What | Where | Why |
|---|---|---|
| `https://www.googleapis.com/auth/gmail.send` | Workspace domain-wide delegation | Sends mail. It cannot read a mailbox. |
| `roles/iam.serviceAccountTokenCreator` | On the service account itself, granted to Keycloak's identity | Signs the JWT (`iam.serviceAccounts.signJwt`). Not needed with `key-file`. |

- **Delegation covers the whole domain.** Google
  [states](https://knowledge.workspace.google.com/admin/apps/domain-wide-delegation-best-practices) that scopes "don't
  restrict which users the service account can impersonate". The `sender` option limits what this provider does: only
  the server administrator can set it, and a realm administrator cannot make Keycloak act as another user. It does not
  limit what the service account can do.
- **So whoever controls the service account can send as anyone in the domain**: a holder of the key file, anyone who
  can create keys or tokens for it, an owner or editor of its project, and anyone who can run a pod with Keycloak's
  Kubernetes service account.
- Never grant `roles/iam.serviceAccountTokenCreator` on the project: it would cover every service account in it.
- Do not add other scopes to the delegation, and do not reuse the service account for anything else.
- If a key or the server is compromised, delete the client under **Manage Domain Wide Delegation**. That stops new
  tokens for every user.

## Limits and behaviour to know

- **A copy of every email stays in the sender's *Sent* folder**, with its action link. Gmail
  [adds the label itself](https://developers.google.com/workspace/gmail/api/guides/labels), and no option to turn it off
  is documented. Whoever can read that mailbox can read password reset links while they are valid: restrict access to
  it, and consider a short retention rule.
- **Sending limits** ([Google's page](https://knowledge.workspace.google.com/admin/gmail/gmail-sending-limits-in-google-workspace)):
  2,000 messages a day for each user, 500 in a trial, and 3,000 external recipients a day, over a rolling 24 hours and
  shared with everything else the user sends. A user over the limit cannot send for up to 24 hours. For large realms,
  use a transactional email service.
- **API quota** ([Google's page](https://developers.google.com/workspace/gmail/api/guides/quotas)): a send costs 100
  units, and a user has 6,000 units a minute in each project, so about 60 emails a minute.
- **"Accepted" is not "delivered".** Google says that a successful answer does not guarantee that the email was sent, in
  particular shortly after the user passed a limit. Bounces are not reported to Keycloak.
- **Tracking.** The Gmail API has no open or click tracking, and the provider asks for no change to the message. Footers
  and routing rules that your Workspace administrator configured are outside its control.
- **Data residency.** The API has one global address. Where the sent copies are stored depends on the
  [data region](https://knowledge.workspace.google.com/admin/compliance/choose-a-geographic-location-for-your-data) of
  the sending user and on the Workspace edition.
- **One attempt per email.** The Gmail API has no idempotency key, so the provider never sends a message again, also
  after a temporary error. If `spi-connections-http-client--default--max-retries` is set, Keycloak's shared HTTP client
  can repeat a request and deliver the email twice; the provider logs a warning at startup.
- **The first email of each hour is slower.** It takes up to three more requests, each within the timeouts above.
- **Internationalised domains are refused, not converted.** Configure the ASCII-compatible form (`xn--…`).
- **Private in logs.** Addresses are removed from Google's error messages, and tokens and keys never appear in them.
- **Not tried with a real account.** The provider is tested against a stub of the documented APIs.

To report a vulnerability, see [SECURITY.md](../../SECURITY.md).

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `Google refused to issue an access token (HTTP 401, unauthorized_client)` or `access_denied` | The delegation is missing, was entered with the email address instead of the numeric client ID, has another scope, or is not active yet. Check [step 2](#2-authorise-it-in-google-workspace), and allow up to 24 hours. |
| `Google refused to issue an access token (HTTP 400, invalid_grant)` | `Invalid email or User ID`: `sender` is not a user of the domain. If it is an alias, set the primary address. `Invalid JWT … reasonable timeframe`: the server's clock is wrong. `Invalid JWT Signature`: the key was deleted or disabled. |
| `Google IAM Credentials API refused to sign (HTTP 403, PERMISSION_DENIED)` | Keycloak's identity lacks `roles/iam.serviceAccountTokenCreator` on the service account, the API is not enabled, or a Compute Engine instance lacks the `cloud-platform` access scope. |
| `Could not reach Google metadata server at metadata.google.internal` | Keycloak does not run on Google Cloud, or a network policy blocks the metadata server. Elsewhere, set `authentication`. |
| `Google Security Token Service refused to issue an access token (HTTP 400, invalid_target)` | `federation-audience` names a pool or provider that does not exist or is disabled. |
| `Google Security Token Service refused to issue an access token (HTTP 400, invalid_grant)` | The projected token is not accepted: check its audience, and the issuer configured in the provider. |
| `key-file points at …, which is not a service account key` | The file is another kind of credential, often a federation configuration. Use `workload-identity-federation` for that. |
| `Google Workspace rejected the message (HTTP 403, domainPolicy)` | The administrator has turned Gmail or API access off. Check the API controls, and that the sender has Gmail. |
| `Google Workspace rejected the message (HTTP 403)` with a text about an API that is not enabled | Enable `gmail.googleapis.com` in the service account's project. |
| `Google Workspace rejected the message (HTTP 429 …)`, `rateLimitExceeded` or `userRateLimitExceeded`, `[temporary: try again later]` | A rate or sending limit. A daily limit can last for hours. |
| `Google Workspace rejected the message (HTTP 401, authError)` | Google refused the token, for example because it was revoked. The next email requests a new one. |
| `No sender configured` | Set `sender`. The realm's *From* is not used in its place. |
| `No service-account configured` although `GOOGLE_APPLICATION_CREDENTIALS` is set | The variable is used only with `authentication=key-file`. |
| The provider is not used | Run `kc.sh build` after selecting it, or start without `--optimized`. |
