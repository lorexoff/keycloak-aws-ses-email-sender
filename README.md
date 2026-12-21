# Keycloak Amazon SES email sender

A Keycloak email sender provider (`aws-ses`) that sends realm email through the
[Amazon SES v2 API](https://docs.aws.amazon.com/ses/latest/APIReference-v2/API_SendEmail.html)
instead of SMTP.

## Why

The SES SMTP interface needs a dedicated SMTP username and password, which are derived from a
long-lived IAM user secret and stored in the realm's email settings. This provider calls the SES v2
HTTPS API, signs each request with AWS Signature Version 4, and takes its credentials from the standard
AWS credential chain, so a deployment on AWS can use an IAM role and no secret has to live in Keycloak.

The message itself is unchanged: it is built the way Keycloak's SMTP sender builds it (same MIME
structure, headers, subject encoding and address conversion), from the same realm email settings, and
handed to SES as a raw MIME message.

Credentials are resolved in the order the AWS SDKs use:

1. JVM system properties (`aws.accessKeyId`, `aws.secretAccessKey`, `aws.sessionToken`)
2. environment variables (`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`)
3. web identity token (EKS IRSA)
4. shared AWS config and credentials files (profile)
5. container credentials (ECS, EKS Pod Identity)
6. EC2 instance metadata (IMDSv2)

Shared profiles are read for static keys only: a profile that delegates through `role_arn`,
`credential_process` or SSO is skipped rather than resolved. Temporary credentials are refreshed before
they expire. On a server that is not on AWS, set `AWS_EC2_METADATA_DISABLED=true` to skip the metadata
probe.

The jar has no dependencies of its own: no AWS SDK, nothing shaded. It uses the libraries Keycloak
already ships.

## Compatibility

Built and tested against Keycloak **26.8.3**. Use 1.0.1 or later: 1.0.0 is affected by CVE-2026-133227 (see below).

## Install

1. Download `keycloak-aws-ses-email-sender-<version>.jar` from the [latest release](https://github.com/lorexoff/keycloak-aws-ses-email-sender/releases/latest) and copy it into Keycloak's `providers/` directory.
2. Select the provider and build the server:

   ```bash
   bin/kc.sh build --spi-email-sender--provider=aws-ses
   bin/kc.sh start --spi-email-sender--aws-ses--region=eu-central-1
   ```

   Selecting the provider is a build-time option, so it takes effect through `kc.sh build` (or
   `kc.sh start --optimized` after a build), not through a restart alone. The corresponding environment
   variables are `KC_SPI_EMAIL_SENDER__PROVIDER` and `KC_SPI_EMAIL_SENDER__AWS_SES__REGION`.

   The legacy single-dash spelling (`--spi-email-sender-provider`, `KC_SPI_EMAIL_SENDER_PROVIDER`) is
   still accepted and is the only form older servers understand.

3. Configure the realm's email settings as usual. *From*, *From Display Name*, *Reply To* and *Reply To
   Display Name* keep their meaning. *Envelope From* is mapped to the SES feedback-forwarding address,
   which routes bounces and complaints; the SMTP envelope sender itself is fixed by the sending
   identity's MAIL FROM domain and cannot be set per message over the API. The SMTP host, port and
   credentials are ignored, since no SMTP connection is made. The realm's connection and read timeouts,
   when set, take precedence over the options below.

Amazon SES only accepts ASCII addresses, so a non-ASCII address is rejected before the message is sent.
A non-ASCII local part would need the SMTPUTF8 extension, which SES does not implement. An
internationalised domain is not converted to punycode either. Since 26.8.3 Keycloak's own SMTP sender
refuses it by default too, because Java's conversion maps some domains onto different ones (`straße.de`
becomes `strasse.de`), which could deliver a password reset to someone else's domain (CVE-2026-133227). Configure
such an address with the ASCII-compatible form of its domain (`xn--...`) instead; version 1.0.0 of this
extension still converted it, so upgrade from 1.0.0.

## Options

All options are set as `--spi-email-sender--aws-ses--<name>`.

| Option | Environment fallback | Default | Description |
|---|---|---|---|
| `region` | `AWS_REGION`, `AWS_DEFAULT_REGION` | required | Region of the verified SES identity. SES identities are per region: a send from a different region is denied, not redirected. |
| `endpoint` | `AWS_ENDPOINT_URL_SESV2`, `AWS_ENDPOINT_URL` | `https://email.<region>.amazonaws.com` | Overrides the SES endpoint, for a VPC endpoint, a FIPS endpoint, or a local stub in tests. |
| `configuration-set` | | none | SES configuration set to send through, which is how open, bounce and complaint events are published to CloudWatch, SNS or EventBridge. |
| `connect-timeout` | | `10000` | Milliseconds to wait for the TCP connection to SES. |
| `read-timeout` | | `10000` | Milliseconds to wait for the SES response. Kept short on purpose: the send happens inside a Keycloak transaction. |

There is deliberately no option for credentials, so that no secret can end up in Keycloak's
configuration.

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

Keycloak only ever sends from the realm's configured *From* address, so the `ses:FromAddress` condition
can be that address.

A policy written for the SMTP interface grants `ses:SendRawEmail`, which is the action of the v1 API and
does not authorize the v2 `SendEmail` operation. Keep `ses:SendRawEmail` in the policy only if you want
to be able to switch back to SMTP.

## Build

```bash
mvn verify
```

`mvn test` runs the unit tests. `mvn verify` also runs the integration test, which starts a real
Keycloak 26.8.3 distribution with this provider deployed (Keycloak test framework) and checks the
signed request that reaches a stub of the SES API. It needs network access to Maven Central to download
the distribution, and JDK 21; no AWS account is involved.

## Maintainers

- [lorexoff](https://github.com/lorexoff)
- [Bosiux](https://github.com/Bosiux) — bosio@linux.it

## Support

This extension is maintained for two years from its first release, tracking each new Keycloak release.
If it sees real use, the maintainers will consider extending support for a further period.

## License

Apache License 2.0, see [LICENSE](LICENSE).
