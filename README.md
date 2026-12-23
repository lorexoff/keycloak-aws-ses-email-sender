<p align="center">
  <img src="docs/assets/banner.svg" alt="Keycloak email via Amazon SES: no SMTP password stored in Keycloak, the SES v2 API signed with SigV4 and your IAM role" width="100%">
</p>

<p align="center">
  <a href="https://github.com/lorexoff/keycloak-aws-ses-email-sender/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/lorexoff/keycloak-aws-ses-email-sender?label=release&color=ff9900"></a>
  <a href="https://github.com/lorexoff/keycloak-aws-ses-email-sender/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/lorexoff/keycloak-aws-ses-email-sender/actions/workflows/ci.yml/badge.svg"></a>
  <img alt="Keycloak 26.8" src="https://img.shields.io/badge/Keycloak-26.8-4d9fff">
  <a href="LICENSE"><img alt="License: Apache 2.0" src="https://img.shields.io/badge/license-Apache%202.0-blue"></a>
</p>

<p align="center">
  <b>A Keycloak email sender that delivers realm email through the Amazon SES v2 API,<br>authenticated with the IAM role your platform already gives Keycloak.</b>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#configuration">Configuration</a> ·
  <a href="#iam-policy">IAM policy</a> ·
  <a href="#security">Security</a> ·
  <a href="#troubleshooting">Troubleshooting</a>
</p>

---

## Why

Amazon SES can receive mail over SMTP, but its SMTP password is derived from the secret access key of a
**long-lived IAM user**. It cannot come from an IAM role, AWS does not rotate it, and it has to be stored
in every realm's email settings.

This provider sends the same message through the **SES v2 HTTPS API** instead. Each request is signed with
**AWS Signature Version 4**, using credentials from the standard AWS credential chain. On EKS, ECS or EC2,
Keycloak therefore uses the role it already runs as, and **no email secret is stored in Keycloak**.

## Highlights

- 🔐 **No stored secret.** IAM roles via EKS IRSA, ECS and EKS Pod Identity, or EC2 instance profiles (IMDSv2). Temporary credentials are refreshed before they expire.
- ✉️ **The same email as with SMTP.** The message is built the way Keycloak's SMTP sender builds it: same MIME structure, headers, subject encoding and realm settings.
- 📦 **No extra dependencies.** No AWS SDK and nothing shaded. It uses the libraries Keycloak already ships, in a 75 KB jar.
- 🧪 **Tested against a real Keycloak.** Over 270 unit tests, SigV4 checked against AWS's published test vectors, and an integration test on a real Keycloak distribution.
- 🛡️ **Built to fail safely.** Addresses are validated, recipients are redacted from error messages, and response sizes and timeouts are bounded. See [Security](#security).

## How it works

```mermaid
sequenceDiagram
    autonumber
    participant KC as Keycloak (aws-ses provider)
    participant CC as AWS credential chain
    participant SES as Amazon SES v2 API
    KC->>KC: Build the MIME message from the realm's email settings
    KC->>CC: Resolve credentials (env, profile, IRSA, ECS, IMDSv2)
    CC-->>KC: Temporary credentials of the IAM role
    KC->>SES: POST /v2/email/outbound-emails (raw MIME, SigV4-signed)
    SES-->>KC: MessageId
```

## Quick start

**1. Install the provider.** Download `keycloak-aws-ses-email-sender-<version>.jar` from the
[latest release](https://github.com/lorexoff/keycloak-aws-ses-email-sender/releases/latest) into Keycloak's
`providers/` directory. Each release lists the jar's SHA-256.

**2. Select it and build the server.**

```bash
bin/kc.sh build --spi-email-sender--provider=aws-ses
bin/kc.sh start --optimized --spi-email-sender--aws-ses--region=eu-central-1
```

Selecting the provider is a build-time option, so it takes effect through `kc.sh build`, not through a
restart alone.

**3. Configure the realm email settings as usual.** *From*, *From display name*, *Reply to* and *Reply to
display name* keep their meaning. The SMTP port and credentials are ignored, because no SMTP connection is
made. The Admin Console still requires a *Host*: enter any placeholder, such as `ses`. It is ignored too.
**Test connection** then sends a real test email through SES.

### Container image

```dockerfile
# syntax=docker/dockerfile:1
FROM quay.io/keycloak/keycloak:26.8.3 AS builder
ADD --chmod=644 \
    --checksum=sha256:439eb8f5236f2132af21a064a13b949e6437f5fce302958ff7d0a52d60b1c259 \
    https://github.com/lorexoff/keycloak-aws-ses-email-sender/releases/download/v1.0.1/keycloak-aws-ses-email-sender-1.0.1.jar \
    /opt/keycloak/providers/
ENV KC_SPI_EMAIL_SENDER__PROVIDER=aws-ses
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.3
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

`--checksum` makes the build fail if the downloaded jar is not the released one.

### Kubernetes (EKS with IRSA)

Annotate the service account with the role, and give Keycloak the region:

```yaml
apiVersion: v1
kind: ServiceAccount
metadata:
  name: keycloak
  annotations:
    eks.amazonaws.com/role-arn: arn:aws:iam::111122223333:role/keycloak-ses
---
# in the Keycloak container spec
env:
  - name: KC_SPI_EMAIL_SENDER__AWS_SES__REGION
    value: eu-central-1
```

EKS injects `AWS_ROLE_ARN` and `AWS_WEB_IDENTITY_TOKEN_FILE`, and the provider exchanges the token with STS
for temporary credentials. No access key is involved at any point.

## Configuration

All options are set as `--spi-email-sender--aws-ses--<name>`, or as the environment variable
`KC_SPI_EMAIL_SENDER__AWS_SES__<NAME>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `region` | `AWS_REGION`, `AWS_DEFAULT_REGION` | **required** | Region of the verified SES identity. SES identities are per region: a send from another region is denied, not redirected. |
| `endpoint` | `AWS_ENDPOINT_URL_SESV2`, `AWS_ENDPOINT_URL` | `https://email.<region>.amazonaws.com` | Overrides the SES endpoint, for a VPC or FIPS endpoint, or a local stub in tests. |
| `configuration-set` | | none | SES configuration set to send through. This is how open, bounce and complaint events reach CloudWatch, SNS or EventBridge. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection to SES. |
| `read-timeout` | | `10000` | Milliseconds to wait for the SES response. Kept short on purpose, because the send runs inside a Keycloak transaction. |

There is **deliberately no option for credentials**, so that no secret can end up in Keycloak's configuration.

### Realm email settings

| Realm setting | What it does with SES |
|---|---|
| From, From display name | Sender of the message and the `FromEmailAddress` of the API call |
| Reply to, Reply to display name | `Reply-To` header, defaulting to From as with SMTP |
| Envelope from | SES feedback-forwarding address for bounces and complaints. The SMTP envelope sender is set by the identity's MAIL FROM domain and cannot be set per message over the API. |
| Connection timeout, Timeout | Take precedence over `connect-timeout` and `read-timeout` when set |
| Host, Port, Authentication, SSL, StartTLS | Ignored, because there is no SMTP connection. The console requires a Host: any placeholder works. |

### AWS credentials

Resolved in the order the AWS SDKs use:

1. JVM system properties (`aws.accessKeyId`, `aws.secretAccessKey`, `aws.sessionToken`)
2. Environment variables (`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`)
3. Web identity token (EKS IRSA)
4. Shared AWS config and credentials files (profile)
5. Container credentials (ECS, EKS Pod Identity)
6. EC2 instance metadata (IMDSv2)

Shared profiles are read for static keys only: a profile that delegates through `role_arn`,
`credential_process` or SSO is skipped rather than resolved. Outside AWS, set
`AWS_EC2_METADATA_DISABLED=true` to skip the metadata probe.

## IAM policy

The sending principal needs `ses:SendEmail` on the sending identity:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["ses:SendEmail"],
      "Resource": "arn:aws:ses:eu-central-1:111122223333:identity/example.org",
      "Condition": {
        "StringEquals": { "ses:FromAddress": "no-reply@example.org" }
      }
    }
  ]
}
```

Keycloak only ever sends from the realm's configured *From* address, so the `ses:FromAddress` condition can
be that address. This example policy has not been tested against an AWS account: check it against your own
identities.

A policy written for the SMTP interface grants `ses:SendRawEmail`, the v1 action, which does not authorize
the v2 `SendEmail` operation. Keep `ses:SendRawEmail` only if you want to be able to switch back to SMTP.

## Security

- **No secret in Keycloak.** No configuration option accepts a credential. Credentials come from the AWS
  credential chain and are redacted when they are printed.
- **Address validation.** Every address is validated before the request is built, including reply-to and
  envelope-from. An address carrying a line break is rejected, so it cannot inject headers, and rejected
  values are sanitised before they appear in an error message.
- **Internationalised domains are refused, not converted.** Java's punycode conversion (IDNA2003) maps some
  domains onto different ones: `straße.de` becomes `strasse.de`. A converted address could therefore deliver
  a password reset to someone else's domain (CVE-2026-133227). Configure the ASCII-compatible form (`xn--…`)
  instead. **Version 1.0.0 is affected: use 1.0.1 or later.**
- **Local credential endpoints are reached directly.** The ECS and EC2 metadata endpoints are called without
  any proxy, and only at the link-local addresses AWS documents or on loopback, so a proxy setting cannot
  redirect a credential request.
- **Bounded I/O.** Connect and read timeouts are always finite, and response bodies are capped at 1 MiB.
- **Private by default in logs.** Recipient addresses are redacted from SES error messages before they reach
  the server log.

To report a vulnerability, see [SECURITY.md](SECURITY.md).

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `Amazon SES rejected the message (HTTP 400, MessageRejected): Email address is not verified` | The account is in the SES sandbox, or the From identity is not verified in this region. Verify the identity, or request production access. |
| `HTTP 403`, `AccessDenied…` | The role lacks `ses:SendEmail` on the identity, or the `ses:FromAddress` condition does not match *From*. |
| A send fails although the identity is verified | The `region` option points at a region where the identity is not verified. Identities are per region. |
| Slow first email outside AWS | The credential chain probed the EC2 metadata endpoint. Set `AWS_EC2_METADATA_DISABLED=true`. |
| `…does not support internationalised … domains` | Configure the address with its ASCII-compatible domain (`xn--…`). See [Security](#security). |
| The provider is not used | Run `kc.sh build` after selecting it, or start without `--optimized`. |

## Compatibility

| Extension | Keycloak | Status |
|---|---|---|
| **1.0.1** | 26.8.3 | ✅ Supported |
| 1.0.0 | 26.8.2 | ⛔ Affected by CVE-2026-133227, do not use |

## Building from source

```bash
mvn verify
```

The jar to install is `aws-ses/target/keycloak-email-sender-aws-ses-<version>.jar`. The build has three modules:

| Module | Content |
|---|---|
| `core` | What every email service needs: the message, the address checks and the HTTP transport. Not installed on its own. |
| `aws-ses` | The Amazon SES sender. Its jar contains the core classes, relocated into its own package. |
| `integration-tests` | Runs the packaged jar in a real Keycloak distribution. Not released. |

`mvn test` runs the unit tests. `mvn verify` also runs the integration test, which starts a real
Keycloak 26.8.4 distribution with this provider deployed (Keycloak test framework) and checks the signed
request that reaches a stub of the SES API. It needs JDK 21 and network access to Maven Central. No AWS
account is involved.

## Contributing

Issues and pull requests are welcome. Please read [CONTRIBUTING.md](CONTRIBUTING.md) first.

## Maintainers

- [lorexoff](https://github.com/lorexoff)
- [Bosiux](https://github.com/Bosiux) — bosio@linux.it

## Support

This extension is maintained for two years from its first release, tracking each new Keycloak release.
If it sees real use, the maintainers will consider extending support for a further period.

## License

Apache License 2.0, see [LICENSE](LICENSE).

<sub>Amazon Web Services, AWS and Amazon SES are trademarks of Amazon.com, Inc. or its affiliates. Keycloak is a
trademark of its respective owners. This project is independent and is not affiliated with or endorsed by either.</sub>
