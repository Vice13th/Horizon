# Security and privacy

## Data handling

The current app records GNSS, location, cellular and sensor observations locally in its Room database. The current source does not upload session observations or user location traces to a remote service. Orbit catalog ingestion can perform an outbound HTTP fetch when explicitly invoked; that request retrieves catalog data and is not a session-observation upload.

Exports and reports may contain location, time, device and sensor information. Treat them as sensitive and share them only with intended recipients. The app-specific files directory is used for export/report output.

The Neural Lab importer reads a user-selected GNSSLogger CSV locally, returns aggregate statistics and does not retain the source URI or raw rows in its current implementation.

## Required protections

- Report vulnerabilities privately to the maintainer; do not publish exploit details in public issues.
- Never commit local.properties, secrets.h, credentials, signing keys, local databases, observation exports, raw GNSS traces, private datasets, model checkpoints, APKs or board flash dumps.
- Keep a real ESP32 secrets.h local and untracked. Do not publish a firmware binary built with private credentials.
- Preserve the signature-protected resilient-location provider permission boundary.
- Keep USB access behind Android's user-granted USB permission. The permission is temporary and is revoked when the device disconnects.
- Treat device names, CSV fields, imported identity tables, catalog responses and serial payloads as untrusted input.
- Keep exported CSV/HTML/report content safe from spreadsheet formula injection and markup/script injection.
- Minimize retention and do not add background uploads or telemetry without a reviewed privacy design and explicit user disclosure.

## Imported data and external content

Identity-table CSV input is bounded and validated. Neural Lab's GNSSLogger Raw parser is streaming and bounded to 10 MiB, 200,000 Raw rows, 64 KiB per physical line and 20 retained issue samples. These limits reduce resource-exhaustion risk; they do not prove that arbitrary input is semantically trustworthy.

External orbit catalog records must be parsed, validated and retained with source and retrieval provenance. Catalog content is not a command channel and must not be treated as trusted executable input.

## Vulnerability reporting

Send a private report to the repository maintainer with affected commit, reproduction conditions and impact. Avoid including real GNSS traces, passwords, signing material or other sensitive user data in the report unless an approved secure channel is provided.
