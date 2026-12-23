# Microsoft 365

Provider id `microsoft-365`, jar `keycloak-email-sender-microsoft-365-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

The provider sends the email of every realm from one mailbox in Exchange Online, which the server's administrator
chooses. It uses [`sendMail`](https://learn.microsoft.com/en-us/graph/api/user-sendmail) of Microsoft Graph instead of
SMTP. The message is the complete MIME message that Keycloak's SMTP sender would build: same text and HTML, headers and
realm settings.

Keycloak authenticates as an application registered in Microsoft Entra ID, in one of two ways:

- **Workload identity federation**: the token of Keycloak's Kubernetes service account. **No secret is stored.**
- **A client secret**, in the server's environment or configuration, never in the realm settings.

**Exchange Online keeps a copy of every email in the mailbox's Sent Items, with its password reset and activation
links.** Read [Copies in Sent Items](#copies-in-sent-items) before you choose the mailbox.

## Requirements

- A Keycloak version listed under [Compatibility](../../README.md#compatibility).
- A Microsoft 365 organization with Exchange Online, and a mailbox to send from.
- An administrator who can register an application in Microsoft Entra ID, and one who can assign roles in Exchange
  Online.
- Outbound HTTPS from Keycloak to two [Microsoft hosts](#clouds-and-hosts).

## Set up the service

The setup has four parts: a mailbox that sends, an app registration that Keycloak authenticates as, a credential for
it, and the [permission](#permissions) to send from that one mailbox. These steps follow Microsoft's documentation and
have not been tried on a real tenant.

### 1. The sending mailbox

Use a mailbox that only Keycloak sends from, such as `no-reply@example.org`. It has to be hosted in Exchange Online:
an on-premises mailbox, a distribution list or an alias alone cannot send through Microsoft Graph.

A [shared mailbox](https://learn.microsoft.com/en-us/microsoft-365/admin/email/create-a-shared-mailbox) is enough for
most servers. Microsoft says that it usually needs no licence, and sign-in to it is blocked by default, which is what
you want here.

Nobody else should have access to it: Exchange Online keeps a copy of every email in Sent Items, with the password reset
and activation links in it. Set up a retention policy that deletes them, as described in
[Copies in Sent Items](#copies-in-sent-items).

The `sender` option names the mailbox, by its
[user principal name](https://learn.microsoft.com/en-us/graph/api/user-sendmail), which can differ from its email
address. It is required, and it applies to every realm of the server.

Do not send from an `onmicrosoft.com` address: Exchange Online
[limits](https://learn.microsoft.com/en-us/office365/servicedescriptions/exchange-online-service-description/exchange-online-limits)
such domains to 100 external recipients a day for the whole organization.

### 2. The app registration

[Register an application](https://learn.microsoft.com/en-us/entra/identity-platform/quickstart-register-app) in the
Microsoft Entra admin center, for accounts in your organization only and without a redirect URI. From its *Overview*
page, note the **Directory (tenant) ID** and the **Application (client) ID**.

Add no API permission here. [Permissions](#permissions) explains why.

### 3. The credential

There are two ways to authenticate. Prefer the first, which stores no secret.

| | Workload identity federation | Client secret |
|---|---|---|
| Stored secret | none | yes |
| Expires | never; the platform replaces the token | after 24 months at most, and email stops with it |
| Needs | a Kubernetes cluster whose issuer Microsoft Entra ID can reach | nothing |

A certificate and the managed identity of an Azure VM, App Service or Container App are not supported in this release.

#### Workload identity federation

Keycloak presents the token of its Kubernetes service account, and Microsoft Entra ID exchanges it for an access token.
This works with any Kubernetes cluster, not only AKS, if its
[OIDC issuer](https://azure.github.io/azure-workload-identity/docs/installation/self-managed-clusters/oidc-issuer.html)
publishes its keys at an HTTPS address that Microsoft Entra ID can reach.

In the app registration, open *Certificates & secrets* › *Federated credentials* › *Add credential* and
[choose the Kubernetes scenario](https://learn.microsoft.com/en-us/entra/workload-id/workload-identity-federation-create-trust#kubernetes):

| Field | Value |
|---|---|
| Cluster issuer URL | the `issuer` in the output of `kubectl get --raw /.well-known/openid-configuration` |
| Namespace | the namespace of Keycloak |
| Service account name | the service account of the Keycloak pods |
| Audience | `api://AzureADTokenExchange` |

Every value must match the token exactly, including upper and lower case. In the US Government clouds the audience is
`api://AzureADTokenExchangeUSGov`, and in China `api://AzureADTokenExchangeChina`. A new credential can take a few
minutes to work: until then the send fails with `AADSTS70021`.

On **AKS** with
[Microsoft Entra Workload ID](https://learn.microsoft.com/en-us/azure/aks/workload-identity-overview), or on any
cluster with its webhook, annotate the service account and label the pods. The webhook then mounts the token and sets
`AZURE_TENANT_ID`, `AZURE_CLIENT_ID`, `AZURE_FEDERATED_TOKEN_FILE` and `AZURE_AUTHORITY_HOST`, which the provider reads:

```yaml
apiVersion: v1
kind: ServiceAccount
metadata:
  name: keycloak
  annotations:
    azure.workload.identity/client-id: <application (client) ID>
---
# in the Keycloak pod template
metadata:
  labels:
    azure.workload.identity/use: "true"
spec:
  serviceAccountName: keycloak
  containers:
    - name: keycloak
      env:
        - name: KC_SPI_EMAIL_SENDER__MICROSOFT_365__SENDER
          value: no-reply@example.org
```

On **any other cluster**, mount the token yourself:

```yaml
# in the Keycloak pod spec
serviceAccountName: keycloak
containers:
  - name: keycloak
    env:
      - name: KC_SPI_EMAIL_SENDER__MICROSOFT_365__SENDER
        value: no-reply@example.org
      - name: AZURE_TENANT_ID
        value: <directory (tenant) ID>
      - name: AZURE_CLIENT_ID
        value: <application (client) ID>
      - name: AZURE_FEDERATED_TOKEN_FILE
        value: /var/run/secrets/microsoft-entra/token
    volumeMounts:
      - name: microsoft-entra-token
        mountPath: /var/run/secrets/microsoft-entra
        readOnly: true
volumes:
  - name: microsoft-entra-token
    projected:
      sources:
        - serviceAccountToken:
            path: token
            audience: api://AzureADTokenExchange
            expirationSeconds: 3600
```

Use this form on AKS too when the cluster has *identity bindings*: the token that the webhook mounts then has another
audience, and the exchange fails with `AADSTS700212`. Set the `federated-token-file` option to your own file.

Kubernetes replaces the token before it expires. The provider reads the file again each time it needs a new access
token.

#### Client secret

In the app registration, open *Certificates & secrets* › *Client secrets* › *New client secret*, and
[copy its **Value**](https://learn.microsoft.com/en-us/entra/identity-platform/how-to-add-credentials), not its ID. Give
it to Keycloak as `AZURE_CLIENT_SECRET`, from a Kubernetes secret or your platform's equivalent. Microsoft advises
against client secrets in production. If you use one, set a reminder for its expiry: no email leaves the server after
it.

## Install

Download `keycloak-email-sender-microsoft-365-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-email-senders/releases/latest) into Keycloak's `providers/`
directory. Each release lists the jar's SHA-256. Then select the provider and build the server:

```bash
bin/kc.sh build --spi-email-sender--provider=microsoft-365
export AZURE_TENANT_ID=... AZURE_CLIENT_ID=...
export AZURE_CLIENT_SECRET=...   # from your secret store; not with workload identity federation
bin/kc.sh start --optimized --spi-email-sender--microsoft-365--sender=no-reply@example.org
```

**Test connection** in the realm's email settings sends a real email.

### Container image

The pod gets the variables as shown [above](#workload-identity-federation).

```dockerfile
# syntax=docker/dockerfile:1
FROM quay.io/keycloak/keycloak:26.8.4 AS builder
# Replace <version> and <sha256> with the values of the release you install.
ADD --chmod=644 --checksum=sha256:<sha256> \
    https://github.com/lorexoff/keycloak-email-senders/releases/download/v<version>/keycloak-email-sender-microsoft-365-<version>.jar \
    /opt/keycloak/providers/
ENV KC_SPI_EMAIL_SENDER__PROVIDER=microsoft-365
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.4
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

## Configuration

All options are set as `--spi-email-sender--microsoft-365--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__MICROSOFT_365__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `tenant-id` | `AZURE_TENANT_ID` | **required** | Directory (tenant) ID, or a domain of the tenant. |
| `client-id` | `AZURE_CLIENT_ID` | **required** | Application (client) ID of the app registration. |
| `federated-token-file` | `AZURE_FEDERATED_TOKEN_FILE` | none | File with the token of the platform, for workload identity federation. |
| `client-secret` | `AZURE_CLIENT_SECRET` | none | Client secret of the app registration. Prefer the environment variable to the option. |
| `sender` | | **required** | Mailbox that sends the email of every realm, by its user principal name. |
| `cloud` | | `global` | `global` (GCC included), `us-gov` (GCC High), `us-dod` or `china` (21Vianet). |
| `endpoint` | | the one of the cloud | Overrides the root of Microsoft Graph, without `/v1.0`, for a proxy or a local stub in tests. |
| `authority-host` | `AZURE_AUTHORITY_HOST`, only when `cloud` is not set | the one of the cloud | Overrides the URL of the host that issues the access tokens. It must be HTTPS, except on a loopback address. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection, for each request. |
| `read-timeout` | | `10000` | Milliseconds to wait for the response, for each request. Kept short on purpose, because the send runs inside a Keycloak transaction. |

**One credential is required.** The server does not start with this provider selected when there is none, or when both
`federated-token-file` and `client-secret` are set as options. An option wins over the environment. When only the
environment has them and it has both, the federated token is used. The startup log says which one is in use.

### Clouds and hosts

Each cloud has its own app registrations and tokens. If the server's outbound traffic is filtered, allow HTTPS to both
hosts of your cloud:

| `cloud` | Access tokens | Microsoft Graph |
|---|---|---|
| `global` | `login.microsoftonline.com` | `graph.microsoft.com` |
| `us-gov` | `login.microsoftonline.us` | `graph.microsoft.us` |
| `us-dod` | `login.microsoftonline.us` | `dod-graph.microsoft.us` |
| `china` | `login.partner.microsoftonline.cn` | `microsoftgraph.chinacloudapi.cn` |

- The webhook of a cluster sets `AZURE_AUTHORITY_HOST` for the cloud that the cluster is in. Set `cloud` whenever the
  organization is not in the global cloud: the variable changes only the host of the access tokens, not Microsoft Graph.
  Once `cloud` is set, the variable is ignored.
- For China, some Microsoft pages name `login.chinacloudapi.cn`. Microsoft Entra ID lists it as an alias of the host
  above. Set `authority-host` to it if your network only allows that name.

## Realm email settings

| Realm setting | What it does with Microsoft 365 |
|---|---|
| From | The sender that recipients see. It must be an address that the `sender` mailbox [can send as](#one-mailbox-for-every-realm), and it never selects the mailbox. |
| From display name | Sent in the message. Microsoft does not document whether Exchange Online keeps it or shows the mailbox's own name. |
| Reply to, Reply to display name | `Reply-To` header, defaulting to From as with SMTP |
| Envelope from | Ignored, with one warning per server: Exchange Online sets the envelope sender itself. |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

**Test connection** sends a real email, which also stays in Sent Items.

### One mailbox for every realm

Every realm sends from the mailbox in `sender`. A realm's *From* address never chooses another one: that is a decision
of the server's administrator, because the application may be allowed to send from more mailboxes than it should.

Each realm's *From* must therefore be an address that this mailbox can send as. The simplest is the address of the
mailbox itself. For any other address Exchange Online decides, and refuses with `ErrorSendAsDenied` when the mailbox
may not. Microsoft documents the
[Send As permission](https://learn.microsoft.com/en-us/graph/outlook-send-mail-from-other-user) for signed-in users
only, not for an application, so try it before you rely on it. The provider does not compare the two addresses.

## Permissions

The application needs `Mail.Send`, and there are two places to grant it:

| Granted in | What the application can do |
|---|---|
| **Exchange Online, limited to one mailbox** (recommended) | send from that mailbox only |
| Microsoft Entra ID, as an application permission with admin consent | send as **any user** of the organization |

**Do not grant it in both.** The two add up, so a `Mail.Send` consent in Microsoft Entra ID makes the limit in Exchange
Online useless. If the app registration already has that permission, remove it.

### Limit the application to one mailbox

[Role Based Access Control for Applications](https://learn.microsoft.com/en-us/exchange/permissions-exo/application-rbac)
is Microsoft's replacement for application access policies. It takes a member of the *Organization Management* role
group and the
[Exchange Online PowerShell module](https://learn.microsoft.com/en-us/powershell/exchange/connect-to-exchange-online-powershell):

```powershell
Connect-ExchangeOnline

# From Microsoft Entra ID > Enterprise applications, NOT from App registrations: its Object ID is a different one.
$appId    = "<application ID>"
$objectId = "<object ID of the enterprise application>"

New-ServicePrincipal -AppId $appId -ObjectId $objectId -DisplayName "Keycloak email"

# Matches one mailbox, also after it is renamed.
$mailbox = (Get-Mailbox "no-reply@example.org").ExternalDirectoryObjectId
New-ManagementScope -Name "Keycloak sender" -RecipientRestrictionFilter "ExternalDirectoryObjectId -eq '$mailbox'"

New-ManagementRoleAssignment -App $objectId -Role "Application Mail.Send" -CustomResourceScope "Keycloak sender"
```

Then check both sides of the limit. `InScope` must be `True` for the first mailbox and `False` for the second:

```powershell
Test-ServicePrincipalAuthorization -Identity $objectId -Resource "no-reply@example.org"
Test-ServicePrincipalAuthorization -Identity $objectId -Resource "someone.else@example.org"
```

This test does not see a permission granted in Microsoft Entra ID. Look at *API permissions* in the app registration
too: `Mail.Send` must not be there. A change takes between 30 minutes and 2 hours to apply to the application, although
the test shows it at once.

### If the credential leaks

With the limit above, whoever has it can send email from that one mailbox, to anyone, and can read nothing. Without the
limit, they can send as every user of the organization. A client secret works from anywhere until you delete it from the
app registration. The token of a Kubernetes service account stops working when it expires, after an hour with the
volume shown above, but the access token obtained with it stays valid for its own lifetime, usually about an hour.

## Limits and behaviour to know

### Copies in Sent Items

Exchange Online saves each message in the Sent Items folder of the mailbox that sends it. **The copy contains the action
links of the email**: password reset, activation, email verification. Whoever reads a link before it expires or is used
can act as that user. The provider cannot switch the copy off: Microsoft Graph allows it only for messages in its JSON
format, which cannot carry both the text and the HTML that Keycloak sends.

The copies can be read by anyone who signs in to the mailbox, by its delegates (*Full Access*), by administrators, who
can give themselves access, by applications with a mail permission on it, such as archives and backups, and by
eDiscovery searches. So:

- Use a mailbox that does nothing else, and give nobody access to it.
- Delete the copies with a retention policy. Exchange Online supports a
  [retention tag for the Sent Items folder](https://learn.microsoft.com/en-us/exchange/security-and-compliance/messaging-records-management/default-folders):
  choose *Permanently delete* and the shortest age that suits you, which is counted in days. For new policies Microsoft
  recommends [Microsoft Purview](https://learn.microsoft.com/en-us/purview/create-retention-policies), whose policies
  cover the whole mailbox. Deletion is not immediate, and a legal hold keeps the messages.
- Keep the links short-lived in the realm's *Tokens* settings. By default a link that an administrator sends is valid
  for 12 hours, and one that a user asks for, for 5 minutes.

### The rest

- **Sending limits.** A mailbox can send
  [30 messages a minute and reach 10,000 recipients a day](https://learn.microsoft.com/en-us/office365/servicedescriptions/exchange-online-service-description/exchange-online-limits),
  and the organization has a limit on external recipients that depends on its licences. Exchange Online is not made for
  bulk email: a server with many registrations needs one of the other [services](../../README.md#services).
- **Request limits.** Microsoft Graph allows an application
  [four requests at a time and 10,000 in ten minutes](https://learn.microsoft.com/en-us/graph/throttling-limits#outlook-service-limits)
  for each mailbox, and [4 MB](https://learn.microsoft.com/en-us/graph/use-the-api) for each request, about 3 MB of
  email.
- **One attempt per email.** Microsoft documents no way to recognise a repeated message, so the provider never sends a
  message again, not even after a refused access token. If `spi-connections-http-client--default--max-retries` is set,
  Keycloak's shared HTTP client can repeat a request and deliver the email twice; the provider logs a warning at
  startup.
- **Accepted is not delivered.** Microsoft Graph answers before Exchange Online delivers. A later failure arrives as a
  report in the mailbox, not in Keycloak.
- **Links.** The provider asks for no tracking and there is none to switch off. Exchange Online can still change
  outgoing messages when an administrator set it to: check mail flow rules that add disclaimers.
- **Access tokens** are kept in memory and replaced about five minutes before they expire. A permission that you revoke
  can keep working until then.
- **Address validation.** Every address is validated before the request is built. Internationalised domains are refused:
  configure their ASCII-compatible form (`xn--…`).
- **Logs.** The server log has no recipient, link, token or secret. At `DEBUG` it has the `request-id` and
  `client-request-id` of each accepted email, which Microsoft support can search for.
- **Not tried with a real account.** The provider is tested against a stub of the documented APIs.

To report a vulnerability, see [SECURITY.md](../../SECURITY.md).

## Troubleshooting

A refusal by Microsoft Graph reads
`Microsoft 365 rejected the message (HTTP <status>, <code>): <text from Microsoft> [<advice>] [request-id: <id>]`, and one
by Microsoft Entra ID `Microsoft Entra ID refused to issue an access token (HTTP <status>, <error>): <AADSTS code and text>
[trace id: <id>]`. Email addresses in the text are redacted. Microsoft lists the
[AADSTS codes](https://learn.microsoft.com/en-us/entra/identity-platform/reference-error-codes).

| Symptom | Cause and fix |
|---|---|
| `No credential configured for the Microsoft 365 email sender` at startup | Set `AZURE_FEDERATED_TOKEN_FILE` or `AZURE_CLIENT_SECRET`. On AKS, check the pod's label and that the webhook is enabled. |
| `No sender configured for the Microsoft 365 email sender` at startup | Set the `sender` option. |
| `Both --spi-email-sender--microsoft-365--federated-token-file and … are set` at startup | Remove one of the two options. |
| `The Microsoft 365 authority-host must be HTTPS` at startup | The option or `AZURE_AUTHORITY_HOST` has an `http` URL. |
| `AZURE_FEDERATED_TOKEN_FILE points at …, which cannot be read` | The token volume is not mounted there, or the Keycloak user cannot read it. |
| `AADSTS70021`, or a longer code that begins with it, such as `AADSTS700212` | The issuer, the audience or the subject of the federated credential does not match the token, or the credential is a few minutes old. |
| `AADSTS7000215` | The client secret is wrong. Often it is the secret's ID instead of its value. |
| `AADSTS7000222` | The client secret expired. Create a new one. |
| `AADSTS700016` or `AADSTS90002` | The client ID or the tenant ID is wrong, or belongs to another [cloud](#clouds-and-hosts). |
| `(HTTP 401, InvalidAuthenticationToken)` | Microsoft Graph refused the access token. The next email requests a new one. If it happens again, check `cloud` and `endpoint`. |
| `(HTTP 403, ErrorAccessDenied) … the application may not send from this mailbox` | The role assignment is missing, does not cover this mailbox, or is less than two hours old. See [Permissions](#permissions). |
| `ErrorSendAsDenied … may not send as the realm's From address` | *From* is not an address of the sending mailbox, nor one that it may send as. See [above](#one-mailbox-for-every-realm). |
| `(HTTP 404, …) … the sender must be a mailbox hosted in Exchange Online` | There is no such mailbox, it is on-premises, or `sender` is not its user principal name. |
| `(HTTP 429, …) … temporary` | Too many messages or requests. Try again later. |
| `(HTTP 5xx) … temporary` | A fault at Microsoft. Look for the email in Sent Items before you send it again. |
| `Could not reach Microsoft 365 at …` or `Could not reach Microsoft Entra ID at …` | DNS, firewall, proxy or timeout. After a read timeout from Microsoft 365 the email may still have been sent. |
| Keycloak reports success but no email arrives | Look for a delivery report in the mailbox, and in the message trace of the Exchange admin center. |
