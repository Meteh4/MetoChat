//! Feasibility experiment only. This crate is never linked into the app.
//!
//! API calls follow the MIT-licensed OpenMLS 0.9.0 book examples in
//! `openmls/tests/book_code.rs`; passing this test does not validate a mobile binding,
//! persistent storage, device authentication, or the MetoChat security design.

mod native_probe;

#[cfg(any(test, feature = "experimental-persistence"))]
mod experimental_local_cache;

/// Isolated SQLite experiment; not an application dependency or an approved API.
#[cfg(any(test, feature = "experimental-persistence"))]
#[doc(hidden)]
pub mod experimental_sender;

/// Feature-gated transactional receive with a caller-supplied local cache key (still not shipped).
#[cfg(any(test, feature = "experimental-persistence"))]
#[doc(hidden)]
pub mod experimental_receiver;

/// Initial multi-device Welcome creation and verified joining on the same disposable store.
#[cfg(any(test, feature = "experimental-persistence"))]
#[doc(hidden)]
pub mod experimental_bootstrap;

/// Opt-in C/Swift interoperability check for an owner-bound SQLCipher store, not an app ABI.
#[cfg(feature = "experimental-sqlcipher")]
mod experimental_store_probe;

#[cfg(test)]
mod tests {
    use openmls::prelude::*;
    use openmls::prelude::tls_codec::Deserialize;
    use openmls_basic_credential::SignatureKeyPair;
    use openmls_rust_crypto::OpenMlsRustCrypto;

    #[test]
    fn welcome_message_and_authenticated_application_message_round_trip() {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let alice = OpenMlsRustCrypto::default();
        let bob = OpenMlsRustCrypto::default();

        let alice_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        alice_signer.store(alice.storage()).unwrap();
        let bob_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        bob_signer.store(bob.storage()).unwrap();

        let alice_credential = CredentialWithKey {
            credential: BasicCredential::new(b"alice/device-1".to_vec()).into(),
            signature_key: alice_signer.to_public_vec().into(),
        };
        let bob_credential = CredentialWithKey {
            credential: BasicCredential::new(b"bob/device-1".to_vec()).into(),
            signature_key: bob_signer.to_public_vec().into(),
        };
        let bob_package = KeyPackage::builder()
            .build(suite, &bob, &bob_signer, bob_credential)
            .unwrap();

        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(suite)
            .use_ratchet_tree_extension(true)
            .build();
        let mut alice_group = MlsGroup::new_with_group_id(
            &alice,
            &alice_signer,
            &config,
            GroupId::from_slice(b"metochat-feasibility-group"),
            alice_credential,
        )
        .unwrap();
        let group_id = alice_group.group_id().clone();

        // A device with a published key package joins asynchronously from a welcome.
        let (_commit, welcome, _group_info) = alice_group
            .add_members(&alice, &alice_signer, &[bob_package.key_package().clone()])
            .unwrap();
        alice_group.merge_pending_commit(&alice).unwrap();
        // `into_welcome()` is only available with OpenMLS's test-utils feature. Parse the
        // serialized transport message using its public, production API instead.
        let welcome_wire = welcome.to_bytes().unwrap();
        let welcome = match MlsMessageIn::tls_deserialize_exact(welcome_wire)
            .unwrap()
            .extract()
        {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => panic!("unexpected MLS welcome message type"),
        };
        let join_config = MlsGroupJoinConfig::builder()
            .use_ratchet_tree_extension(true)
            .build();
        let mut bob_group = StagedWelcome::new_from_welcome(&bob, &join_config, welcome, None)
            .unwrap()
            .into_group(&bob)
            .unwrap();

        let sent = alice_group
            .create_message(&alice, &alice_signer, b"encrypted on Alice, read on Bob")
            .unwrap();
        let wire = sent.to_bytes().unwrap();
        let received = MlsMessageIn::tls_deserialize_exact(wire)
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        let opened = bob_group.process_message(&bob, received).unwrap();
        match opened.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => {
                assert_eq!(message.into_bytes(), b"encrypted on Alice, read on Bob");
            }
            _ => panic!("unexpected MLS message type"),
        }

        // This only proves in-process storage can be read back, not crash-safe persistence.
        assert!(MlsGroup::load(bob.storage(), &group_id).unwrap().is_some());
    }

    fn assert_application_message(
        group: &mut MlsGroup,
        provider: &OpenMlsRustCrypto,
        wire: &[u8],
        expected: &[u8],
    ) {
        let incoming = MlsMessageIn::tls_deserialize_exact(wire)
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        let processed = group.process_message(provider, incoming).unwrap();
        assert_eq!(processed.credential().serialized_content(), b"alice/device-1");
        match processed.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => {
                let opened = message.into_bytes();
                assert_eq!(opened.as_slice(), expected);
            }
            _ => panic!("unexpected MLS application message type"),
        }
    }

    #[test]
    fn independent_devices_stop_receiving_after_one_is_removed() {
        let suite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;
        let alice = OpenMlsRustCrypto::default();
        let bob_first = OpenMlsRustCrypto::default();
        let bob_second = OpenMlsRustCrypto::default();

        let alice_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        let first_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        let second_signer = SignatureKeyPair::new(suite.signature_algorithm()).unwrap();
        alice_signer.store(alice.storage()).unwrap();
        first_signer.store(bob_first.storage()).unwrap();
        second_signer.store(bob_second.storage()).unwrap();
        assert_ne!(first_signer.to_public_vec(), second_signer.to_public_vec());

        let alice_credential = CredentialWithKey {
            credential: BasicCredential::new(b"alice/device-1".to_vec()).into(),
            signature_key: alice_signer.to_public_vec().into(),
        };
        let first_credential = CredentialWithKey {
            credential: BasicCredential::new(b"bob/device-1".to_vec()).into(),
            signature_key: first_signer.to_public_vec().into(),
        };
        let second_credential = CredentialWithKey {
            credential: BasicCredential::new(b"bob/device-2".to_vec()).into(),
            signature_key: second_signer.to_public_vec().into(),
        };
        let first_package = KeyPackage::builder()
            .build(suite, &bob_first, &first_signer, first_credential)
            .unwrap();
        let second_package = KeyPackage::builder()
            .build(suite, &bob_second, &second_signer, second_credential)
            .unwrap();
        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(suite)
            .use_ratchet_tree_extension(true)
            .build();
        let mut alice_group = MlsGroup::new_with_group_id(
            &alice,
            &alice_signer,
            &config,
            GroupId::from_slice(b"metochat-feasibility-device-group"),
            alice_credential,
        )
        .unwrap();

        // Both installations get the same Welcome, but use their own, distinct key packages.
        let (_commit, welcome, _group_info) = alice_group
            .add_members(
                &alice,
                &alice_signer,
                &[
                    first_package.key_package().clone(),
                    second_package.key_package().clone(),
                ],
            )
            .unwrap();
        alice_group.merge_pending_commit(&alice).unwrap();
        assert_eq!(alice_group.members().count(), 3);
        let welcome = match MlsMessageIn::tls_deserialize_exact(welcome.to_bytes().unwrap())
            .unwrap()
            .extract()
        {
            MlsMessageBodyIn::Welcome(welcome) => welcome,
            _ => panic!("unexpected MLS welcome message type"),
        };
        let join_config = MlsGroupJoinConfig::builder()
            .use_ratchet_tree_extension(true)
            .build();
        let mut first_group = StagedWelcome::new_from_welcome(
            &bob_first,
            &join_config,
            welcome.clone(),
            None,
        )
        .unwrap()
        .into_group(&bob_first)
        .unwrap();
        let mut second_group = StagedWelcome::new_from_welcome(
            &bob_second,
            &join_config,
            welcome,
            None,
        )
        .unwrap()
        .into_group(&bob_second)
        .unwrap();
        assert_ne!(first_group.own_leaf_index(), second_group.own_leaf_index());

        let before = alice_group
            .create_message(&alice, &alice_signer, b"before removal")
            .unwrap()
            .to_bytes()
            .unwrap();
        assert_application_message(&mut first_group, &bob_first, &before, b"before removal");
        assert_application_message(&mut second_group, &bob_second, &before, b"before removal");

        // A remove commit advances the group epoch. Every surviving device must merge it.
        let (commit, _welcome, _group_info) = alice_group
            .remove_members(
                &alice,
                &alice_signer,
                &[second_group.own_leaf_index()],
            )
            .unwrap();
        alice_group.merge_pending_commit(&alice).unwrap();
        let commit_wire = commit.to_bytes().unwrap();
        let first_commit = MlsMessageIn::tls_deserialize_exact(&commit_wire)
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        let first_commit = first_group.process_message(&bob_first, first_commit).unwrap();
        match first_commit.into_content() {
            ProcessedMessageContent::StagedCommitMessage(staged) => {
                first_group.merge_staged_commit(&bob_first, *staged).unwrap();
            }
            _ => panic!("unexpected MLS commit message type"),
        }
        let second_commit = MlsMessageIn::tls_deserialize_exact(&commit_wire)
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        let second_commit = second_group
            .process_message(&bob_second, second_commit)
            .unwrap();
        match second_commit.into_content() {
            ProcessedMessageContent::StagedCommitMessage(staged) => {
                second_group.merge_staged_commit(&bob_second, *staged).unwrap();
            }
            _ => panic!("unexpected MLS commit message type"),
        }
        assert_eq!(alice_group.members().count(), 2);
        assert!(first_group.is_active());
        assert!(!second_group.is_active());

        let after = alice_group
            .create_message(&alice, &alice_signer, b"after removal")
            .unwrap()
            .to_bytes()
            .unwrap();
        assert_application_message(&mut first_group, &bob_first, &after, b"after removal");
        let reply = first_group
            .create_message(&bob_first, &first_signer, b"still a member")
            .unwrap()
            .to_bytes()
            .unwrap();
        let reply = MlsMessageIn::tls_deserialize_exact(reply)
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        let reply = alice_group.process_message(&alice, reply).unwrap();
        assert_eq!(reply.credential().serialized_content(), b"bob/device-1");
        match reply.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => {
                assert_eq!(message.into_bytes(), b"still a member");
            }
            _ => panic!("unexpected MLS reply message type"),
        }
        let removed_incoming = MlsMessageIn::tls_deserialize_exact(&after)
            .unwrap()
            .try_into_protocol_message()
            .unwrap();
        assert!(second_group
            .process_message(&bob_second, removed_incoming)
            .is_err());
        assert!(second_group
            .create_message(&bob_second, &second_signer, b"should be refused")
            .is_err());
    }
}
