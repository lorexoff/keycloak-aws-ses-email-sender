# AGENTS.md

Instructions for anyone, person or coding agent, who changes this repository. `CLAUDE.md` imports this file.
[CONTRIBUTING.md](CONTRIBUTING.md) describes the contribution process; this file holds the rules the code follows.

## What this is

Keycloak extensions that send realm email through the HTTP API of an email service instead of SMTP. A Keycloak
server handles password resets and account activation with them, so correctness and security come before features.

## Build and test

JDK 21 and Maven. The code compiles for Java 17.

```bash
mvn test                    # unit tests of every module, a few seconds
mvn test -pl aws-ses -am    # one module and what it depends on
mvn test -pl aws-ses -am -Dtest=SesClientTest -Dsurefire.failIfNoSpecifiedTests=false    # one class
mvn verify                  # unit tests plus the integration tests on a real Keycloak distribution
```

- Run targeted tests while you work, and `mvn verify` once when the change is complete. CI runs it on every pull
  request.
- Tests use stubs of the documented API. No test may need a real account, a credential or the internet, apart from
  Maven Central.
- **Never weaken a test to make it pass**: no skips, looser matchers, wider tolerances, or mocks on the failing path.
  Change an assertion only when the behaviour changed on purpose, keep it at least as strict, and say so in the commit.

Maintainers' machines: run Maven on the remote Docker context `macb`, not on the laptop. Hold `~/kc-build.lock` on
that host while a build runs and release it afterwards, also on failure. Copy the sources into the container with
`git archive | docker cp`; do not use bind mounts.

## Modules

- `core`: what every email service needs. It names no service: the service's display name is a parameter.
- One module per service, such as `aws-ses`, named after its provider id. Its artifact is
  `keycloak-email-sender-<module>`, and its jar is the one file a user installs.
- `integration-tests`: runs each service's packaged jar in a real Keycloak. It is never released.

To add a service, create its module with the shade plugin and a `core.relocation` property inside its own package
(`<service package>.internal.core`), then add one dependency and one IT class to `integration-tests`. The IT calls
`ServiceJar.assertDeployedWithRelocatedCore`, which proves that the server ran the released jar. The release workflow
publishes the new jar without a change.

## Design rules

- **No vendor SDK and no bundled dependency.** Use only libraries that Keycloak ships, in `provided` scope. A
  service's jar contains its own classes and the relocated core, nothing else.
- **No secret in the realm's email settings.** Realm settings are stored in the database and exported with the realm.
  Secrets come from server options or environment variables. Where the service supports it, authenticate with the
  platform's identity and store no secret at all.
- **The provider is opt-in.** The factory keeps `order()` at 0, so dropping the jar into `providers/` changes nothing.
  A broken configuration stops the boot only when the provider is the selected one.
- **`validate` makes static checks only.** It runs while an administrator saves the realm: no network calls.
- **Failures are `EmailException`s** with a message an administrator can act on. Redact email addresses, and never
  include a credential or a token. Do not log recipients.
- **Never resend a message whose request may have reached the service.** Without an idempotency key, a retry is a
  second email in someone's inbox.
- **All I/O is bounded**: finite connect and read timeouts, capped response bodies, no redirects. The send runs inside
  a Keycloak transaction.
- **Validate every address before building the request.** Refuse internationalised domains; do not convert them to
  punycode (CVE-2026-133227).
- **Check claims against the official documentation of the service**, and say in the code or docs when something is
  undocumented or unverified.

## Code style

- Follow the surrounding code: small final classes, records for values, package-private unless something outside the
  package needs it.
- Comments and Javadoc explain why, not what.
- Every source file starts with the Apache 2.0 header used by the others.
- Code, comments, documentation and commits are in English.

## Commits and pull requests

- Never commit to `main`. One concern per branch and per pull request.
- [Conventional Commits](https://www.conventionalcommits.org/): `type(scope): imperative subject`, lower case, no final
  period, about 72 characters at most. The body says why.
- No AI attribution in commits, pull requests, code or documentation.
- Changes that users can see go into `CHANGELOG.md` under *Unreleased*, and into the documentation in the same pull
  request.
- GitHub Actions are pinned to a full commit SHA, with the version in a comment.
