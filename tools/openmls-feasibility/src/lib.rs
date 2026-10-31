//! Feasibility experiment only. This crate is never linked into the app.
//!
//! API calls follow the MIT-licensed OpenMLS 0.9.0 book examples in
//! `openmls/tests/book_code.rs`; passing this test does not validate a mobile binding,
//! persistent storage, device authentication, or the MetoChat security design.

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
}
