//! Test-backed, canonical transport-context encoding for MLS AAD.
//!
//! The canonical encoder and plaintext-release gate are production Rust primitives for the future
//! OpenMLS adapter. The module does not yet expose a group operation or connect the gate to UniFFI;
//! its OpenMLS flow is exercised by tests only. The wire projection mirrors
//! `MlsTransportContext.authenticatedData()` in `core:crypto`.

const AAD_DOMAIN: &[u8] = b"MetoChat MLS transport AAD\0";
const VERSION_AND_CIPHERSUITE: [u8; 3] = [2, 0, 1];
const MAX_IDENTIFIER_BYTES: usize = 128;
const MAX_GROUP_ID_BYTES: usize = 255;
const EPOCH_BYTES: usize = 8;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum AadContextError {
    EmptyField,
    FieldTooLarge,
    ContextMismatch,
}

#[derive(Clone, Copy)]
pub(crate) struct TransportAadContext<'a> {
    pub(crate) account_id: &'a str,
    pub(crate) conversation_id: &'a str,
    pub(crate) group_id: &'a [u8],
    pub(crate) sender_device_id: &'a str,
    pub(crate) client_message_id: &'a str,
    pub(crate) epoch: i64,
}

impl TransportAadContext<'_> {
    pub(crate) fn authenticated_data(&self) -> Result<Vec<u8>, AadContextError> {
        let epoch = self.epoch.to_be_bytes();
        let fields = [
            self.account_id.as_bytes(),
            self.conversation_id.as_bytes(),
            self.group_id,
            self.sender_device_id.as_bytes(),
            self.client_message_id.as_bytes(),
            &epoch,
        ];
        if self.epoch < 0 || fields.iter().any(|field| field.is_empty()) {
            return Err(AadContextError::EmptyField);
        }
        if fields[0].len() > MAX_IDENTIFIER_BYTES
            || fields[1].len() > MAX_IDENTIFIER_BYTES
            || fields[2].len() > MAX_GROUP_ID_BYTES
            || fields[3].len() > MAX_IDENTIFIER_BYTES
            || fields[4].len() > MAX_IDENTIFIER_BYTES
            || fields[5].len() != EPOCH_BYTES
        {
            return Err(AadContextError::FieldTooLarge);
        }

        let encoded_len = AAD_DOMAIN.len()
            + VERSION_AND_CIPHERSUITE.len()
            + fields.iter().map(|field| 4 + field.len()).sum::<usize>();
        let mut output = Vec::with_capacity(encoded_len);
        output.extend_from_slice(AAD_DOMAIN);
        output.extend_from_slice(&VERSION_AND_CIPHERSUITE);
        for field in fields {
            let length = u32::try_from(field.len()).map_err(|_| AadContextError::FieldTooLarge)?;
            output.extend_from_slice(&length.to_be_bytes());
            output.extend_from_slice(field);
        }
        Ok(output)
    }
}

/// OpenMLS authenticates AAD but cannot know the receiver's expected application route. The
/// adapter must compare the authenticated AAD returned by `process_message` before releasing any
/// application plaintext.
pub(crate) fn require_expected_aad(actual: &[u8], expected: &[u8]) -> Result<(), AadContextError> {
    if actual == expected {
        Ok(())
    } else {
        Err(AadContextError::ContextMismatch)
    }
}

pub(crate) fn release_application_plaintext(
    processed: openmls::prelude::ProcessedMessage,
    expected: &[u8],
) -> Result<Vec<u8>, AadContextError> {
    // Do not call `into_content` until authenticated routing context matches the receiver's route.
    require_expected_aad(processed.aad(), expected)?;
    match processed.into_content() {
        openmls::prelude::ProcessedMessageContent::ApplicationMessage(plaintext) => {
            Ok(plaintext.into_bytes())
        }
        _ => Err(AadContextError::ContextMismatch),
    }
}

#[cfg(test)]
mod tests {
    use super::{
        release_application_plaintext, require_expected_aad, AadContextError, TransportAadContext,
    };
    use crate::operational_policy::MlsOperationalConfig;
    use openmls::prelude::{tls_codec::*, *};
    use openmls_basic_credential::SignatureKeyPair;
    use openmls_rust_crypto::OpenMlsRustCrypto;

    fn credential(
        name: &[u8],
        suite: Ciphersuite,
        provider: &OpenMlsRustCrypto,
    ) -> (CredentialWithKey, SignatureKeyPair) {
        let signature_key =
            SignatureKeyPair::new(suite.signature_algorithm()).expect("create MLS signing key");
        signature_key
            .store(provider.storage())
            .expect("store MLS signing key");
        let credential = CredentialWithKey {
            credential: BasicCredential::new(name.to_vec()).into(),
            signature_key: signature_key.public().into(),
        };
        (credential, signature_key)
    }

    #[test]
    fn aad_encoding_matches_the_common_kotlin_projection_vector() {
        let context = TransportAadContext {
            account_id: "a",
            conversation_id: "c",
            group_id: &[0x01],
            sender_device_id: "d",
            client_message_id: "m",
            epoch: 0,
        };
        let expected = [
            0x4d, 0x65, 0x74, 0x6f, 0x43, 0x68, 0x61, 0x74, 0x20, 0x4d, 0x4c, 0x53, 0x20, 0x74,
            0x72, 0x61, 0x6e, 0x73, 0x70, 0x6f, 0x72, 0x74, 0x20, 0x41, 0x41, 0x44, 0x00, 0x02,
            0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x61, 0x00, 0x00, 0x00, 0x01, 0x63, 0x00, 0x00,
            0x00, 0x01, 0x01, 0x00, 0x00, 0x00, 0x01, 0x64, 0x00, 0x00, 0x00, 0x01, 0x6d, 0x00,
            0x00, 0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        ];
        assert_eq!(context.authenticated_data().unwrap(), expected);
    }

    #[test]
    fn openmls_authenticates_aad_and_moved_context_is_rejected_before_plaintext() {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let alice_provider = OpenMlsRustCrypto::default();
        let bob_provider = OpenMlsRustCrypto::default();
        let (alice_credential, alice_key) = credential(b"synthetic-alice", suite, &alice_provider);
        let (bob_credential, bob_key) = credential(b"synthetic-bob", suite, &bob_provider);
        let bob_key_package = KeyPackage::builder()
            .build(suite, &bob_provider, &bob_key, bob_credential)
            .expect("create Bob KeyPackage");
        let bob_packages = [bob_key_package.key_package().clone()];

        let mut alice_group = MlsGroup::new(
            &alice_provider,
            &alice_key,
            &MlsOperationalConfig::approved().create_group_config(),
            alice_credential,
        )
        .expect("create Alice group");
        let (_, welcome, _) = alice_group
            .add_members(&alice_provider, &alice_key, &bob_packages)
            .expect("add Bob");
        alice_group
            .merge_pending_commit(&alice_provider)
            .expect("merge add commit");

        let welcome_bytes = welcome.tls_serialize_detached().expect("serialize Welcome");
        let welcome_in = MlsMessageIn::tls_deserialize(&mut welcome_bytes.as_slice())
            .expect("deserialize Welcome");
        let welcome = match welcome_in.extract() {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => panic!("expected Welcome"),
        };
        let mut bob_group = StagedWelcome::new_from_welcome(
            &bob_provider,
            &MlsOperationalConfig::approved().join_group_config(),
            welcome,
            Some(alice_group.export_ratchet_tree().into()),
        )
        .expect("stage Welcome")
        .into_group(&bob_provider)
        .expect("join group");

        let group_id = alice_group.group_id().as_slice().to_vec();
        let sender_context = TransportAadContext {
            account_id: "account-a",
            conversation_id: "conversation-a",
            group_id: &group_id,
            sender_device_id: "device-a",
            client_message_id: "message-a",
            epoch: 0,
        };
        let expected_aad = sender_context
            .authenticated_data()
            .expect("valid sender context");
        alice_group.set_aad(expected_aad.clone());
        let message_out = alice_group
            .create_message(&alice_provider, &alice_key, b"authenticated plaintext")
            .expect("create MLS application message");
        let wire = message_out
            .tls_serialize_detached()
            .expect("serialize MLS application message");
        let message_in = MlsMessageIn::tls_deserialize(&mut wire.as_slice())
            .expect("deserialize MLS application message");
        let protocol_message = message_in
            .try_into_protocol_message()
            .expect("application message should be a protocol message");
        let processed = bob_group
            .process_message(&bob_provider, protocol_message)
            .expect("OpenMLS should authenticate and process the sender's message");
        assert_eq!(processed.aad(), expected_aad.as_slice());
        assert_eq!(
            release_application_plaintext(processed, &expected_aad).unwrap(),
            b"authenticated plaintext"
        );

        // A second authenticated MLS message is routed under a different expected context. The
        // OpenMLS authentication succeeds, but the adapter's gate refuses to expose its plaintext.
        let second_context = TransportAadContext {
            client_message_id: "message-b",
            epoch: 0,
            ..sender_context
        };
        alice_group.set_aad(expected_aad.clone());
        let moved_out = alice_group
            .create_message(&alice_provider, &alice_key, b"must not be released")
            .expect("create second MLS application message");
        let moved_wire = moved_out
            .tls_serialize_detached()
            .expect("serialize second MLS application message");
        let moved_in = MlsMessageIn::tls_deserialize(&mut moved_wire.as_slice())
            .expect("deserialize second MLS application message");
        let moved_protocol = moved_in
            .try_into_protocol_message()
            .expect("second message should be a protocol message");
        let moved_processed = bob_group
            .process_message(&bob_provider, moved_protocol)
            .expect("OpenMLS should authenticate the second message");

        for moved_context in [
            TransportAadContext {
                conversation_id: "conversation-b",
                ..sender_context
            },
            second_context,
        ] {
            let moved_aad = moved_context
                .authenticated_data()
                .expect("valid moved context");
            assert_ne!(expected_aad, moved_aad);
            // The same processed message's authenticated AAD is checked against each possible
            // substituted route before its content can be consumed.
            assert_eq!(
                moved_processed.aad(),
                expected_aad.as_slice(),
                "OpenMLS authenticates the original sender context"
            );
            assert_eq!(
                require_expected_aad(moved_processed.aad(), &moved_aad),
                Err(AadContextError::ContextMismatch)
            );
        }
        assert_eq!(
            release_application_plaintext(moved_processed, b"substituted route"),
            Err(AadContextError::ContextMismatch),
            "a moved message must be rejected before plaintext is released"
        );
    }
}
