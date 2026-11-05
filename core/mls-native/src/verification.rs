//! Historical per-installation comparison diagnostics. The product does not show a code/QR
//! ceremony or require a checked receipt to send. A first-observed directory or signed Welcome
//! is NOT independent identity authentication. Receipts remain local to SQLCipher for older
//! pre-release fixtures and never turn a first-observed signer into a product "verified" badge.
//! Send authorization instead checks a reopened signed tree, live relay state and native outbox.

use openmls::prelude::{OpenMlsCrypto, OpenMlsProvider};
use rusqlite::{params, OptionalExtension};

use crate::{application::ApplicationError, valid_device_id, MlsDeviceStore, StoreError, Transaction, SUITE};

const CONTEXT: &[u8] = b"metochat:mls:device-check:v1\0";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DeviceVerification {
    pub user_id: [u8; 16],
    pub device_id: String,
    pub comparison_code: String,
    pub independently_checked: bool,
    pub is_current_installation: bool,
}

/// A read-only, local MLS tree snapshot. These comparisons are NOT a send authorization:
/// neither a local tree nor a relay response can by itself prove fresh server activation.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LocalComparisonSnapshot {
    pub group_id: [u8; 32],
    pub epoch: u64,
    pub membership_revision: u32,
    pub roster: Vec<crate::initial::Member>,
    /// Same order as `roster`; this installation is always false (never self-certified).
    pub checked: Vec<bool>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum IdentityCheckError {
    InvalidInput, MissingGroup, UntrustedRoster, WrongSigner, Conflict, Storage,
}

impl From<rusqlite::Error> for IdentityCheckError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}

impl From<StoreError> for IdentityCheckError {
    fn from(value: StoreError) -> Self {
        match value {
            StoreError::InvalidInput => Self::InvalidInput,
            StoreError::WrongOwnerOrInstallation => Self::WrongSigner,
            StoreError::Missing => Self::MissingGroup,
            _ => Self::Storage,
        }
    }
}

impl From<ApplicationError> for IdentityCheckError {
    fn from(value: ApplicationError) -> Self {
        match value {
            ApplicationError::InvalidInput => Self::InvalidInput,
            ApplicationError::MissingGroup | ApplicationError::InactiveGroup => Self::MissingGroup,
            ApplicationError::UntrustedRoster => Self::UntrustedRoster,
            ApplicationError::WrongSigner => Self::WrongSigner,
            ApplicationError::PendingAttempt => Self::Conflict,
            _ => Self::Storage,
        }
    }
}

impl MlsDeviceStore {
    /// The current installation's code is available after native enrollment, even before a
    /// conversation exists. The owner reads THIS screen aloud to another person in person or on
    /// a separately trusted call; a code from a server message or the chat is not independent.
    pub fn own_device_code(&self) -> Result<DeviceVerification, IdentityCheckError> {
        Ok(DeviceVerification {
            user_id: self.owner(), device_id: self.device_id().to_owned(),
            comparison_code: self.device_comparison_code(self.owner(), self.device_id(), self.signature_key())?,
            independently_checked: false, is_current_installation: true,
        })
    }

    /// Return the COMPLETE signed/current MLS tree, not the server's claimed roster. Each code
    /// binds an account, installation and Ed25519 signer. A pending Commit cannot be presented as
    /// the current stable membership; a locked, unjoined or mismatched tree fails closed.
    pub fn group_device_codes(&self, conversation: [u8; 16])
        -> Result<Vec<DeviceVerification>, IdentityCheckError> {
        let snapshot = self.local_comparison_snapshot(conversation)?;
        snapshot.roster.into_iter().zip(snapshot.checked).map(|(member, checked)| {
            Ok(DeviceVerification {
                user_id: member.user_id,
                is_current_installation: member.user_id == self.owner() &&
                    member.device_id == self.device_id(),
                comparison_code: self.device_comparison_code(
                    member.user_id, &member.device_id, member.signature_key,
                )?,
                device_id: member.device_id,
                independently_checked: checked,
            })
        }).collect()
    }

    /// Keep the exact native group/epoch/roster and per-signer receipt in one serialized handle
    /// read. A relay state may later be compared to it, but neither result enables sending.
    pub fn local_comparison_snapshot(&self, conversation: [u8; 16])
        -> Result<LocalComparisonSnapshot, IdentityCheckError> {
        if conversation == [0; 16] { return Err(IdentityCheckError::InvalidInput); }
        let group: Vec<u8> = self.connection().query_row(
            "select group_id from mls_group_binding where conversation_id=?1",
            params![conversation.as_slice()], |row| row.get(0),
        ).optional()?.ok_or(IdentityCheckError::MissingGroup)?;
        let group: [u8; 32] = group.try_into().map_err(|_| IdentityCheckError::Storage)?;
        // A durable changed-roster reservation can precede both the server participant mutation
        // and the OpenMLS pending Commit. A self-update may also have merged locally before the
        // server confirmed activation. Neither state is a stable, displayable/sendable tree.
        let transitioning: i64 = self.connection().query_row(
            "select exists(select 1 from mls_membership_intent i
                left join mls_membership_outbox o on o.commit_id=i.commit_id and
                    o.conversation_id=i.conversation_id
                where i.conversation_id=?1 and
                    (o.commit_id is null or o.activation_confirmed=0))
                or exists(select 1 from mls_rotation_outbox o
                    where o.conversation_id=?1 and o.activation_confirmed=0)",
            params![conversation.as_slice()], |row| row.get(0),
        )?;
        if transitioning != 0 { return Err(IdentityCheckError::Conflict); }
        let snapshot = self.current_epoch_snapshot(conversation, group)?;
        let pinned = self.check_roster(&snapshot.members).map_err(|error| match error {
            crate::initial::BootstrapError::Storage => IdentityCheckError::Storage,
            crate::initial::BootstrapError::WrongSigner => IdentityCheckError::WrongSigner,
            _ => IdentityCheckError::UntrustedRoster,
        })?;
        if pinned != snapshot.encoded { return Err(IdentityCheckError::UntrustedRoster); }
        let mls = self.open_current_group(group, &snapshot)?;
        if mls.pending_commit().is_some() || mls.pending_proposals().next().is_some() {
            return Err(IdentityCheckError::Conflict);
        }
        let mut checked = Vec::with_capacity(snapshot.members.len());
        for member in &snapshot.members {
            let saved: Option<Vec<u8>> = self.connection().query_row(
                "select signature_key from mls_device_verification where user_id=?1 and device_id=?2",
                params![member.user_id.as_slice(), &member.device_id], |row| row.get(0),
            ).optional()?;
            let current = member.user_id == self.owner() && member.device_id == self.device_id();
            checked.push(!current && saved.as_deref() == Some(member.signature_key.as_slice()));
        }
        if snapshot.members.iter().filter(|member| member.user_id == self.owner() &&
            member.device_id == self.device_id()).count() != 1 {
            return Err(IdentityCheckError::WrongSigner);
        }
        Ok(LocalComparisonSnapshot { group_id: group, epoch: snapshot.epoch,
            membership_revision: snapshot.revision, roster: snapshot.members, checked })
    }

    /// Explicitly compare the code displayed by a *different installation* with the signed
    /// device identity in this group. A wrong comparison revokes any old receipt immediately.
    /// A changed signer cannot silently replace a previously verified key, even if the server
    /// supplies it in a newer directory; the old verification must first be revoked explicitly.
    pub fn compare_group_device_code(
        &self, conversation: [u8; 16], user: [u8; 16], device: &str, entered: &str,
    ) -> Result<bool, IdentityCheckError> {
        if user == [0; 16] || !valid_device_id(device) || entered.len() > 80 ||
            entered.bytes().any(|byte| !byte.is_ascii_digit() && byte != b' ')
        { return Err(IdentityCheckError::InvalidInput); }
        let tx = Transaction::begin(self.connection())?;
        // The code AND the durable receipt must refer to the SAME signed MLS tree key.
        // An account-wide observed directory can contain another (newer) signer for this
        // device ID; accepting the old tree's code for that key could silently pre-approve
        // a future group containing the new signer.
        let target = self.local_comparison_snapshot(conversation)?.roster.into_iter()
            .find(|member| member.user_id == user && member.device_id == device)
            .ok_or(IdentityCheckError::InvalidInput)?;
        if user == self.owner() && device == self.device_id() {
            return Err(IdentityCheckError::InvalidInput);
        }
        let expected = self.device_comparison_code(user, device, target.signature_key)?;
        let digits: String = entered.chars().filter(|c| c.is_ascii_digit()).collect();
        if digits != expected.replace(' ', "") {
            self.connection().execute(
                "delete from mls_device_verification where user_id=?1 and device_id=?2",
                params![user.as_slice(), device],
            )?;
            tx.commit()?;
            return Ok(false);
        }
        // Re-read the exact current pinned signer within the same SQLCipher transaction. Do not
        // trust the displayed code or an earlier UI snapshot as a persistence authority.
        let key: Vec<u8> = self.connection().query_row(
            "select signature_key from observed_device_identity where user_id=?1 and device_id=?2 and assurance=0",
            params![user.as_slice(), device], |row| row.get(0),
        ).optional()?.ok_or(IdentityCheckError::UntrustedRoster)?;
        let old: Option<Vec<u8>> = self.connection().query_row(
            "select signature_key from mls_device_verification where user_id=?1 and device_id=?2",
            params![user.as_slice(), device], |row| row.get(0),
        ).optional()?;
        if old.as_ref().is_some_and(|prior| prior != &key) {
            return Err(IdentityCheckError::Conflict);
        }
        if key.as_slice() != target.signature_key.as_slice() {
            return Err(IdentityCheckError::UntrustedRoster);
        }
        self.connection().execute(
            "insert or ignore into mls_device_verification(user_id,device_id,signature_key) values(?1,?2,?3)",
            params![user.as_slice(), device, key],
        )?;
        tx.commit()?;
        Ok(true)
    }

    /// A user can withdraw an out-of-band comparison. The code/recipient remains pinned but is
    /// not independently verified; no server data, MLS group or other device receipt is changed.
    pub fn revoke_group_device_code(
        &self, conversation: [u8; 16], user: [u8; 16], device: &str,
    ) -> Result<(), IdentityCheckError> {
        if user == [0; 16] || !valid_device_id(device) {
            return Err(IdentityCheckError::InvalidInput);
        }
        let tx = Transaction::begin(self.connection())?;
        let target = self.group_device_codes(conversation)?.into_iter()
            .find(|member| member.user_id == user && member.device_id == device)
            .ok_or(IdentityCheckError::InvalidInput)?;
        if target.is_current_installation { return Err(IdentityCheckError::InvalidInput); }
        self.connection().execute(
            "delete from mls_device_verification where user_id=?1 and device_id=?2",
            params![user.as_slice(), device],
        )?;
        tx.commit()?;
        Ok(())
    }

    fn device_comparison_code(
        &self, user: [u8; 16], device: &str, key: [u8; 32],
    ) -> Result<String, IdentityCheckError> {
        if user == [0; 16] || !valid_device_id(device) || key == [0; 32] {
            return Err(IdentityCheckError::InvalidInput);
        }
        let mut input = CONTEXT.to_vec();
        input.extend_from_slice(&user);
        input.extend_from_slice(&(device.len() as u16).to_be_bytes());
        input.extend_from_slice(device.as_bytes());
        input.extend_from_slice(&key);
        let digest = self.crypto().hash(SUITE.hash_algorithm(), &input)
            .map_err(|_| IdentityCheckError::Storage)?;
        if digest.len() != 32 { return Err(IdentityCheckError::Storage); }
        // 128 hashed bits as eight five-digit groups; no truncation to a guessable short PIN.
        Ok(digest[..16].chunks_exact(2)
            .map(|pair| format!("{:05}", u16::from_be_bytes([pair[0], pair[1]])))
            .collect::<Vec<_>>().join(" "))
    }
}
