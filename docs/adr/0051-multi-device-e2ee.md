# ADR 0051: Per-device E2EE fan-out proposal (superseded)

- **Status:** Superseded by [ADR 0052](0052-shared-key-device-linking.md)
- **Date:** 2026-10-27
- **Superseded:** 2026-10-28, after the product owner clarified that a shared account identity is acceptable if it restores cross-device readability.
- **Review record:** [2026-10-27 multi-device review](../reviews/2026-10-27-e2ee-multi-device-review.md)

## Historical context

This ADR proposed independent identity keys for each installation, QR pairing, history re-sealing, and per-device ciphertext fan-out. It correctly identified the symptom: Desktop cannot open iPhone ciphertext when it lacks the iPhone's private identity key, and sign-in alone does not transfer that key.

The proposal was not implemented. In particular, the required per-device envelope schema, history transfer, recipient-key enumeration, revocation binding, and future-message fan-out were not present. Its statement that independent keys are the selected design is no longer current.

## Why this direction was superseded

The owner clarified that sharing the account identity key is acceptable if it works. A short-lived QR link that transmits the key only inside an AEAD-encrypted envelope is substantially smaller and preserves existing message ciphertext compatibility: after explicit linking, both installations hold the identity key already used by the account's history and future messages.

The shared-key design gives up independent key revocation. A linked installation can decrypt the account's encrypted history, and signing out/revoking its session cannot erase a key copy already transferred to that device. This limitation is a first-class product warning, not an implementation detail.

See ADR 0052 for the current decision, protocol boundaries, and remaining limitations. ADR 0051 remains as the record of the alternative considered, not as a shipping requirement.