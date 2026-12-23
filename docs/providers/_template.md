# <Service name>

Provider id `<id>`, jar `keycloak-email-sender-<id>-<version>.jar`. Part of
[Keycloak email senders](../../README.md).

## At a glance

What the provider does, how it authenticates, whether a secret is stored, and which API it calls.

## Requirements

The Keycloak versions, the account or plan, and the verified sender or domain needed before installing.

## Set up the service

The steps on the vendor's side, each with a link to the vendor's page.

## Install

Jar, `kc.sh build --spi-email-sender--provider=<id>`, start options, container and platform examples.

## Configuration

Every option as `--spi-email-sender--<id>--<option>`, its environment fallback, default and meaning.

## Realm email settings

What each realm email setting does with this service, and which ones are ignored.

## Permissions

The narrowest permission or API key scope that can send, and what a leaked credential would allow.

## Limits and behaviour to know

Size, recipient and rate limits, tracking, suppression lists, retries, and what is undocumented or unverified.

## Troubleshooting

A table of symptom, cause and fix, with the error messages the provider prints.
