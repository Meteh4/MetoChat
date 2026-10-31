use super::*;

use openmls::prelude::tls_codec::Serialize;
use rusqlite::params;
use tempfile::TempDir;
use std::path::{Path, PathBuf};

const CONVERSATION: [u8; 16] = [1; 16];
const BOOTSTRAP: [u8; 16] = [2; 16];
const GROUP: [u8; 32] = [3; 32];
const REVISION: u32 = 4;

struct Device {
    path: PathBuf,
    store: ExperimentalDevice,
    signer: SignatureKeyPair,
    member: TrustedMember,
    package: Option<KeyPackageBundle>,
}

impl Device {
    fn new(directory: &Path, name: &str, credential: &str, with_package: bool) -> Self {
        let path = directory.join(format!("{name}.sqlite"));
        let store = ExperimentalDevice::open(&path).unwrap();
        let signer = SignatureKeyPair::new(SUITE.signature_algorithm()).unwrap();
        signer.store(store.storage()).unwrap();
        let member = TrustedMember {
            credential: credential.as_bytes().to_vec(),
            signature_key: signer.to_public_vec(),
        };
        let package = if with_package {
            Some(KeyPackage::builder().build(
                SUITE, &store, &signer,
                CredentialWithKey {
                    credential: BasicCredential::new(member.credential.clone()).into(),
                    signature_key: signer.to_public_vec().into(),
                },
            ).unwrap())
        } else {
            None
        };
        Self { path, store, signer, member, package }
    }

    fn claimed(&self) -> ClaimedPackage {
        let package = self.package.as_ref().unwrap().key_package();
        ClaimedPackage {
            target: PackageTarget {
                member: self.member.clone(),
                package_ref: package.hash_ref(self.store.crypto()).unwrap()
                    .as_slice().try_into().unwrap(),
            },
            key_package_wire: package.tls_serialize_detached().unwrap(),
        }
    }

    fn pin(&self, member: &TrustedMember) {
        self.store.connection.execute(
            "insert into experimental_device_pins(credential,signature_key) values (?1,?2)",
            params![&member.credential, &member.signature_key],
        ).unwrap();
    }
}

struct Fixture {
    _directory: TempDir,
    alice: Device,
    bob: Device,
    tablet: Device,
}

impl Fixture {
    fn new() -> Self {
        let directory = tempfile::tempdir().unwrap();
        let alice = Device::new(directory.path(), "alice",
            "metochat:mls:v1:33333333-3333-3333-3333-333333333333:alice-phone-01", false);
        let bob = Device::new(directory.path(), "bob",
            "metochat:mls:v1:44444444-4444-4444-4444-444444444444:bob-phone-01", true);
        let tablet = Device::new(directory.path(), "tablet",
            "metochat:mls:v1:44444444-4444-4444-4444-444444444444:bob-tablet-02", true);
        for device in [&alice, &bob, &tablet] {
            for member in [&alice.member, &bob.member, &tablet.member] {
                device.pin(member);
            }
        }
        Self { _directory: directory, alice, bob, tablet }
    }

    fn expected(&self) -> Vec<TrustedMember> {
        vec![self.alice.member.clone(), self.bob.member.clone(), self.tablet.member.clone()]
    }

    fn claimed(&self) -> Vec<ClaimedPackage> {
        vec![self.bob.claimed(), self.tablet.claimed()]
    }

    fn prepare(&self) -> Result<PreparedWelcome, BootstrapError> {
        self.alice.store.prepare_initial_welcome(
            &self.alice.signer, &self.alice.member, CONVERSATION, BOOTSTRAP, GROUP, REVISION,
            &self.expected(), &self.claimed(),
        )
    }

    fn join(&self, recipient: &Device, welcome: &PreparedWelcome) -> Result<JoinOutcome, BootstrapError> {
        self.join_with(recipient, welcome, &self.expected(), &welcome.recipients, &welcome.wire)
    }

    fn join_with(
        &self, recipient: &Device, welcome: &PreparedWelcome,
        expected: &[TrustedMember], refs: &[PackageTarget], wire: &[u8],
    ) -> Result<JoinOutcome, BootstrapError> {
        recipient.store.accept_initial_welcome(
            CONVERSATION, BOOTSTRAP, GROUP, REVISION, &recipient.member,
            recipient.claimed().target.package_ref, &self.alice.member,
            expected, refs, wire,
        )
    }
}

#[test]
fn initial_welcome_commits_one_three_installation_group_and_opens_after_each_restart() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    assert_eq!(prepared.membership_revision, REVISION);
    assert_eq!(prepared.recipients.len(), 2);
    assert_eq!(fixture.alice.store.load_prepared_initial_welcome(CONVERSATION, &fixture.expected())
        .unwrap(), Some(prepared.clone()));
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.join(&fixture.tablet, &prepared), Ok(JoinOutcome::Applied));
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::AlreadyStored));

    let reopened_alice = ExperimentalDevice::open(&fixture.alice.path).unwrap();
    let reopened_bob = ExperimentalDevice::open(&fixture.bob.path).unwrap();
    let reopened_tablet = ExperimentalDevice::open(&fixture.tablet.path).unwrap();
    assert_eq!(reopened_alice.load_prepared_initial_welcome(CONVERSATION, &fixture.expected())
        .unwrap(), Some(prepared.clone()));
    assert_eq!(reopened_bob.accept_initial_welcome(
        CONVERSATION, BOOTSTRAP, GROUP, REVISION, &fixture.bob.member,
        fixture.bob.claimed().target.package_ref, &fixture.alice.member,
        &fixture.expected(), &prepared.recipients, &prepared.wire,
    ), Ok(JoinOutcome::AlreadyStored));
    let id = GroupId::from_slice(&GROUP);
    let mut alice_group = MlsGroup::load(reopened_alice.storage(), &id).unwrap().unwrap();
    let mut bob_group = MlsGroup::load(reopened_bob.storage(), &id).unwrap().unwrap();
    let mut tablet_group = MlsGroup::load(reopened_tablet.storage(), &id).unwrap().unwrap();
    for group in [&alice_group, &bob_group, &tablet_group] {
        assert_eq!(group.epoch().as_u64(), 1);
        assert_eq!(group.members().count(), 3);
    }
    let signer = SignatureKeyPair::read(reopened_alice.storage(),
        &fixture.alice.member.signature_key, SUITE.signature_algorithm()).unwrap();
    let wire = alice_group.create_message(&reopened_alice, &signer, b"real MLS encrypted message")
        .unwrap().to_bytes().unwrap();
    for (provider, group) in [(&reopened_bob, &mut bob_group), (&reopened_tablet, &mut tablet_group)] {
        let input = MlsMessageIn::tls_deserialize_exact(&wire).unwrap()
            .try_into_protocol_message().unwrap();
        let message = group.process_message(provider, input).unwrap();
        assert_eq!(message.credential().serialized_content(), fixture.alice.member.credential);
        match message.into_content() {
            ProcessedMessageContent::ApplicationMessage(content) =>
                assert_eq!(content.into_bytes(), b"real MLS encrypted message"),
            _ => panic!("expected an authenticated MLS application message"),
        }
    }
}

#[test]
fn claimed_key_package_must_match_its_pinned_recipient_and_reference_before_group_creation() {
    let fixture = Fixture::new();
    let mut claimed = fixture.claimed();
    claimed[0].target.package_ref[0] ^= 1;
    assert_eq!(fixture.alice.store.prepare_initial_welcome(
        &fixture.alice.signer, &fixture.alice.member, CONVERSATION, BOOTSTRAP, GROUP, REVISION,
        &fixture.expected(), &claimed,
    ), Err(BootstrapError::PackageRefMismatch));
    let mut claimed = fixture.claimed();
    let last = claimed[0].key_package_wire.len() - 1;
    claimed[0].key_package_wire[last] ^= 1;
    assert_eq!(fixture.alice.store.prepare_initial_welcome(
        &fixture.alice.signer, &fixture.alice.member, CONVERSATION, BOOTSTRAP, GROUP, REVISION,
        &fixture.expected(), &claimed,
    ), Err(BootstrapError::InvalidKeyPackage));
    let mut claimed = fixture.claimed();
    claimed[0].target.member = fixture.tablet.member.clone();
    assert_eq!(fixture.alice.store.prepare_initial_welcome(
        &fixture.alice.signer, &fixture.alice.member, CONVERSATION, BOOTSTRAP, GROUP, REVISION,
        &fixture.expected(), &claimed,
    ), Err(BootstrapError::IncompleteRoster));
    assert!(MlsGroup::load(fixture.alice.store.storage(), &GroupId::from_slice(&GROUP))
        .unwrap().is_none());
    assert_eq!(fixture.prepare().unwrap().recipients.len(), 2);
}

#[test]
fn incomplete_pins_and_changed_roster_do_not_create_or_ack_a_group() {
    let fixture = Fixture::new();
    fixture.alice.store.connection.execute(
        "delete from experimental_device_pins where credential=?1",
        params![&fixture.tablet.member.credential],
    ).unwrap();
    assert_eq!(fixture.prepare(), Err(BootstrapError::MissingPin));
    fixture.alice.pin(&fixture.tablet.member);
    let prepared = fixture.prepare().unwrap();
    assert_eq!(fixture.alice.store.load_prepared_initial_welcome(
        CONVERSATION, &fixture.expected()[..2],
    ), Err(BootstrapError::IncompleteRoster));
    fixture.bob.store.connection.execute(
        "delete from experimental_device_pins where credential=?1",
        params![&fixture.tablet.member.credential],
    ).unwrap();
    assert_eq!(fixture.join(&fixture.bob, &prepared), Err(BootstrapError::MissingPin));
    fixture.bob.pin(&fixture.tablet.member);
    let mut missing = fixture.expected();
    missing.pop();
    assert_eq!(fixture.join_with(&fixture.bob, &prepared, &missing, &prepared.recipients, &prepared.wire),
        Err(BootstrapError::IncompleteRoster));
    let mut wrong_wire = prepared.wire.clone();
    let last = wrong_wire.len() - 1;
    wrong_wire[last] ^= 1;
    assert_eq!(fixture.join_with(&fixture.bob, &prepared, &fixture.expected(),
        &prepared.recipients, &wrong_wire), Err(BootstrapError::WrongWelcome));
    assert!(MlsGroup::load(fixture.bob.store.storage(), &GroupId::from_slice(&GROUP))
        .unwrap().is_none());
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
}

#[test]
fn changed_reference_replay_cannot_turn_an_existing_native_group_into_an_ack() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
    let mut wrong_refs = prepared.recipients.clone();
    wrong_refs[0].package_ref[0] ^= 1;
    assert_eq!(fixture.join_with(&fixture.bob, &prepared, &fixture.expected(),
        &wrong_refs, &prepared.wire), Err(BootstrapError::PackageRefMismatch));
    let mut wire = prepared.wire.clone();
    let last = wire.len() - 1;
    wire[last] ^= 1;
    assert_eq!(fixture.join_with(&fixture.bob, &prepared, &fixture.expected(),
        &prepared.recipients, &wire), Err(BootstrapError::Conflict));
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::AlreadyStored));
}

#[test]
fn a_replayed_receipt_cannot_claim_a_different_local_leaf() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
    // Simulate a corrupt local receipt and even a leaked second installation signer. The
    // signed roster still matches; only the native group's OWN leaf proves which device joined.
    fixture.tablet.signer.store(fixture.bob.store.storage()).unwrap();
    let tablet_ref = fixture.tablet.claimed().target.package_ref;
    fixture.bob.store.connection.execute(
        "update experimental_welcome_inbox set own_package_ref=?1 where conversation_id=?2",
        params![tablet_ref.as_slice(), CONVERSATION.as_slice()],
    ).unwrap();
    assert_eq!(fixture.bob.store.accept_initial_welcome(
        CONVERSATION, BOOTSTRAP, GROUP, REVISION, &fixture.tablet.member,
        tablet_ref, &fixture.alice.member, &fixture.expected(),
        &prepared.recipients, &prepared.wire,
    ), Err(BootstrapError::WrongWelcome));
}

#[test]
fn rejected_signed_sender_and_wrong_group_roll_back_consumed_local_key_package() {
    let fixture = Fixture::new();
    let prepared = fixture.prepare().unwrap();
    let mut wrong_group = GROUP;
    wrong_group[0] ^= 1;
    assert_eq!(fixture.bob.store.accept_initial_welcome(
        CONVERSATION, BOOTSTRAP, wrong_group, REVISION, &fixture.bob.member,
        fixture.bob.claimed().target.package_ref, &fixture.alice.member,
        &fixture.expected(), &prepared.recipients, &prepared.wire,
    ), Err(BootstrapError::WrongWelcome));
    let mut changed = fixture.expected();
    changed[0].signature_key = vec![0x99; 32];
    fixture.bob.store.connection.execute(
        "update experimental_device_pins set signature_key=?1 where credential=?2",
        params![&changed[0].signature_key, &changed[0].credential],
    ).unwrap();
    assert_eq!(fixture.bob.store.accept_initial_welcome(
        CONVERSATION, BOOTSTRAP, GROUP, REVISION, &fixture.bob.member,
        fixture.bob.claimed().target.package_ref, &changed[0],
        &changed, &prepared.recipients, &prepared.wire,
    ), Err(BootstrapError::WrongWelcome));
    assert!(MlsGroup::load(fixture.bob.store.storage(), &GroupId::from_slice(&GROUP))
        .unwrap().is_none());
    fixture.bob.store.connection.execute(
        "update experimental_device_pins set signature_key=?1 where credential=?2",
        params![&fixture.alice.member.signature_key, &fixture.alice.member.credential],
    ).unwrap();
    assert_eq!(fixture.join(&fixture.bob, &prepared), Ok(JoinOutcome::Applied));
}

#[test]
fn a_consumed_initial_package_ref_cannot_create_a_second_group() {
    let fixture = Fixture::new();
    let first = fixture.prepare().unwrap();
    let second_group = [0x31; 32];
    assert_eq!(fixture.alice.store.prepare_initial_welcome(
        &fixture.alice.signer, &fixture.alice.member, [0x42; 16], [0x43; 16],
        second_group, REVISION, &fixture.expected(), &fixture.claimed(),
    ), Err(BootstrapError::Conflict));
    assert!(MlsGroup::load(fixture.alice.store.storage(), &GroupId::from_slice(&second_group))
        .unwrap().is_none());
    assert_eq!(fixture.alice.store.load_prepared_initial_welcome(CONVERSATION, &fixture.expected())
        .unwrap(), Some(first));
}

#[cfg(feature = "experimental-sqlcipher")]
#[test]
fn initial_welcome_on_owner_bound_sqlcipher_store_survives_restart_without_plaintext_header() {
    let fixture = Fixture::new();
    let encrypted_path = fixture._directory.path().join("protected.sqlite");
    let owner = [0x91; 16];
    let key = [0x28; 32];
    let sender = ExperimentalDevice::create_encrypted(&encrypted_path, owner, &key).unwrap();
    fixture.alice.signer.store(sender.storage()).unwrap();
    for member in fixture.expected() {
        sender.connection.execute(
            "insert into experimental_device_pins(credential,signature_key) values (?1,?2)",
            params![member.credential, member.signature_key],
        ).unwrap();
    }
    let prepared = sender.prepare_initial_welcome(
        &fixture.alice.signer, &fixture.alice.member, CONVERSATION, BOOTSTRAP, GROUP,
        REVISION, &fixture.expected(), &fixture.claimed(),
    ).unwrap();
    drop(sender);
    let disk = std::fs::read(&encrypted_path).unwrap();
    assert_ne!(&disk[..16], b"SQLite format 3\0");
    let reopened = ExperimentalDevice::open_encrypted(&encrypted_path, owner, &key).unwrap();
    assert_eq!(reopened.load_prepared_initial_welcome(CONVERSATION, &fixture.expected()).unwrap(),
        Some(prepared));
}
