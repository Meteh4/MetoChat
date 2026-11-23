//! Authenticated, bounded echo of one device's post-commit group state.
//!
//! This is a wire/crypto primitive for the P04-058 peer-comparison path. It does not by itself
//! establish freshness or consensus: callers must bind the echo to the DS-ordered sequence and
//! compare it with independently authenticated device echoes before declaring a fork absent.

use openmls_traits::crypto::OpenMlsCrypto;
use sha2::{Digest, Sha256};

use crate::send::MlsNativeOutgoingError;

const VERSION: u8 = 1;
const DOMAIN: &[u8] = b"MetoChat MLS group-state echo v1";
const MAX_GROUP_ID_BYTES: usize = 255;
const MAX_ID_BYTES: usize = 128;
const MAX_PUBLIC_KEY_BYTES: usize = 256;
const MAX_SIGNATURE_BYTES: usize = 512;
const FIELD_COUNT: usize = 9;

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct GroupStateEcho {
    pub(crate) group_id: Vec<u8>,
    pub(crate) account_id: String,
    pub(crate) device_id: String,
    pub(crate) epoch: u64,
    pub(crate) commit_seq: u64,
    pub(crate) commit_hash: Vec<u8>,
    pub(crate) epoch_authenticator_fingerprint: Vec<u8>,
    pub(crate) signer_public_key: Vec<u8>,
    pub(crate) signature: Vec<u8>,
}

impl Drop for GroupStateEcho {
    fn drop(&mut self) {
        self.group_id.fill(0);
        self.commit_hash.fill(0);
        self.epoch_authenticator_fingerprint.fill(0);
        self.signer_public_key.fill(0);
        self.signature.fill(0);
    }
}

pub(crate) fn signed_payload(
    group_id: &[u8],
    account_id: &str,
    device_id: &str,
    epoch: u64,
    commit_seq: u64,
    commit_hash: &[u8],
    epoch_authenticator_fingerprint: &[u8],
) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    validate_fields(
        group_id,
        account_id,
        device_id,
        epoch,
        commit_seq,
        commit_hash,
        epoch_authenticator_fingerprint,
    )?;
    let epoch_bytes = epoch.to_be_bytes();
    let sequence_bytes = commit_seq.to_be_bytes();
    let fields: [&[u8]; 7] = [
        group_id,
        account_id.as_bytes(),
        device_id.as_bytes(),
        &epoch_bytes,
        &sequence_bytes,
        commit_hash,
        epoch_authenticator_fingerprint,
    ];
    let mut payload = Vec::with_capacity(
        DOMAIN.len() + fields.iter().map(|field| field.len() + 4).sum::<usize>(),
    );
    payload.extend_from_slice(DOMAIN);
    for field in fields {
        frame(&mut payload, field)?;
    }
    Ok(payload)
}

pub(crate) fn encode(echo: &GroupStateEcho) -> Result<Vec<u8>, MlsNativeOutgoingError> {
    validate_fields(
        &echo.group_id,
        &echo.account_id,
        &echo.device_id,
        echo.epoch,
        echo.commit_seq,
        &echo.commit_hash,
        &echo.epoch_authenticator_fingerprint,
    )?;
    if echo.signer_public_key.is_empty()
        || echo.signer_public_key.len() > MAX_PUBLIC_KEY_BYTES
        || echo.signature.is_empty()
        || echo.signature.len() > MAX_SIGNATURE_BYTES
    {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let epoch_bytes = echo.epoch.to_be_bytes();
    let sequence_bytes = echo.commit_seq.to_be_bytes();
    let fields: [&[u8]; FIELD_COUNT] = [
        &echo.group_id,
        echo.account_id.as_bytes(),
        echo.device_id.as_bytes(),
        &epoch_bytes,
        &sequence_bytes,
        &echo.commit_hash,
        &echo.epoch_authenticator_fingerprint,
        &echo.signer_public_key,
        &echo.signature,
    ];
    let mut output = vec![VERSION];
    for field in fields {
        frame(&mut output, field)?;
    }
    Ok(output)
}

pub(crate) fn decode(bytes: &[u8]) -> Result<GroupStateEcho, MlsNativeOutgoingError> {
    if bytes.first() != Some(&VERSION) {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let mut offset = 1usize;
    let mut fields = Vec::with_capacity(FIELD_COUNT);
    for _ in 0..FIELD_COUNT {
        fields.push(take_frame(bytes, &mut offset)?);
    }
    if offset != bytes.len() || fields[3].len() != 8 || fields[4].len() != 8 {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let account_id = std::str::from_utf8(fields[1])
        .map_err(|_| MlsNativeOutgoingError::InvalidInput)?
        .to_owned();
    let device_id = std::str::from_utf8(fields[2])
        .map_err(|_| MlsNativeOutgoingError::InvalidInput)?
        .to_owned();
    let epoch = u64::from_be_bytes(fields[3].as_slice().try_into().unwrap());
    let commit_seq = u64::from_be_bytes(fields[4].as_slice().try_into().unwrap());
    validate_fields(
        &fields[0],
        &account_id,
        &device_id,
        epoch,
        commit_seq,
        &fields[5],
        &fields[6],
    )?;
    if fields[7].is_empty()
        || fields[7].len() > MAX_PUBLIC_KEY_BYTES
        || fields[8].is_empty()
        || fields[8].len() > MAX_SIGNATURE_BYTES
    {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    Ok(GroupStateEcho {
        group_id: fields[0].to_vec(),
        account_id,
        device_id,
        epoch,
        commit_seq,
        commit_hash: fields[5].to_vec(),
        epoch_authenticator_fingerprint: fields[6].to_vec(),
        signer_public_key: fields[7].to_vec(),
        signature: fields[8].to_vec(),
    })
}

pub(crate) fn verify(
    crypto: &impl OpenMlsCrypto,
    echo: &GroupStateEcho,
    expected_group_id: &[u8],
    expected_account_id: &str,
    expected_device_id: &str,
    expected_epoch: u64,
    expected_commit_seq: u64,
    expected_commit_hash: &[u8],
    expected_epoch_authenticator_fingerprint: &[u8],
    trusted_signing_key_fingerprint: &str,
    signature_scheme: openmls_traits::types::SignatureScheme,
) -> Result<bool, MlsNativeOutgoingError> {
    if echo.group_id != expected_group_id
        || echo.account_id != expected_account_id
        || echo.device_id != expected_device_id
        || echo.epoch != expected_epoch
        || echo.commit_seq != expected_commit_seq
        || echo.commit_hash != expected_commit_hash
        || echo.epoch_authenticator_fingerprint != expected_epoch_authenticator_fingerprint
        || trusted_signing_key_fingerprint != signing_key_fingerprint(&echo.signer_public_key)
    {
        return Ok(false);
    }
    let payload = signed_payload(
        &echo.group_id,
        &echo.account_id,
        &echo.device_id,
        echo.epoch,
        echo.commit_seq,
        &echo.commit_hash,
        &echo.epoch_authenticator_fingerprint,
    )?;
    Ok(crypto
        .verify_signature(
            signature_scheme,
            &payload,
            &echo.signer_public_key,
            &echo.signature,
        )
        .is_ok())
}

pub(crate) fn signing_key_fingerprint(public_key: &[u8]) -> String {
    let digest = Sha256::digest(public_key);
    let mut output = String::with_capacity(7 + digest.len() * 2);
    output.push_str("SHA256:");
    for byte in digest {
        use std::fmt::Write as _;
        let _ = write!(output, "{byte:02X}");
    }
    output
}

fn validate_fields(
    group_id: &[u8],
    account_id: &str,
    device_id: &str,
    epoch: u64,
    commit_seq: u64,
    commit_hash: &[u8],
    fingerprint: &[u8],
) -> Result<(), MlsNativeOutgoingError> {
    if group_id.is_empty()
        || group_id.len() > MAX_GROUP_ID_BYTES
        || account_id.is_empty()
        || account_id.len() > MAX_ID_BYTES
        || device_id.is_empty()
        || device_id.len() > MAX_ID_BYTES
        || epoch == 0
        || commit_seq == 0
        || commit_hash.len() != 32
        || fingerprint.len() != 32
    {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    Ok(())
}

fn frame(output: &mut Vec<u8>, field: &[u8]) -> Result<(), MlsNativeOutgoingError> {
    let len = u32::try_from(field.len()).map_err(|_| MlsNativeOutgoingError::InvalidInput)?;
    output.extend_from_slice(&len.to_be_bytes());
    output.extend_from_slice(field);
    Ok(())
}

fn take_frame<'a>(bytes: &'a [u8], offset: &mut usize) -> Result<&'a [u8], MlsNativeOutgoingError> {
    let len_end = offset
        .checked_add(4)
        .ok_or(MlsNativeOutgoingError::InvalidInput)?;
    if len_end > bytes.len() {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    let len = u32::from_be_bytes(bytes[*offset..len_end].try_into().unwrap()) as usize;
    let end = len_end
        .checked_add(len)
        .ok_or(MlsNativeOutgoingError::InvalidInput)?;
    if end > bytes.len() {
        return Err(MlsNativeOutgoingError::InvalidInput);
    }
    *offset = end;
    Ok(&bytes[len_end..end])
}

#[cfg(test)]
mod tests {
    use super::{decode, encode, signed_payload, signing_key_fingerprint, verify, GroupStateEcho};
    use openmls_basic_credential::SignatureKeyPair;
    use openmls_traits::{crypto::OpenMlsCrypto, signatures::Signer, types::SignatureScheme};

    #[test]
    fn signed_echo_round_trips_and_verifies_against_pinned_device_key() {
        let crypto = openmls_rust_crypto::RustCrypto::default();
        let key = SignatureKeyPair::new(SignatureScheme::ED25519).unwrap();
        let group_id = b"group-a".to_vec();
        let account_id = "account-a";
        let device_id = "device-a";
        let epoch = 7;
        let sequence = 11;
        let commit_hash = [9; 32];
        let authenticator_fingerprint = [3; 32];
        let payload = signed_payload(
            &group_id,
            account_id,
            device_id,
            epoch,
            sequence,
            &commit_hash,
            &authenticator_fingerprint,
        )
        .unwrap();
        let echo = GroupStateEcho {
            group_id: group_id.clone(),
            account_id: account_id.into(),
            device_id: device_id.into(),
            epoch,
            commit_seq: sequence,
            commit_hash: commit_hash.to_vec(),
            epoch_authenticator_fingerprint: authenticator_fingerprint.to_vec(),
            signer_public_key: key.public().to_vec(),
            signature: key.sign(&payload).unwrap(),
        };
        let encoded = encode(&echo).unwrap();
        let decoded = decode(&encoded).unwrap();
        assert!(verify(
            &crypto,
            &decoded,
            &group_id,
            account_id,
            device_id,
            epoch,
            sequence,
            &commit_hash,
            &authenticator_fingerprint,
            &signing_key_fingerprint(key.public()),
            SignatureScheme::ED25519
        )
        .unwrap());
        assert!(!verify(
            &crypto,
            &decoded,
            &group_id,
            account_id,
            device_id,
            epoch + 1,
            sequence,
            &commit_hash,
            &authenticator_fingerprint,
            &signing_key_fingerprint(key.public()),
            SignatureScheme::ED25519
        )
        .unwrap());
        let wrong_fingerprint = [4; 32];
        assert!(!verify(
            &crypto,
            &decoded,
            &group_id,
            account_id,
            device_id,
            epoch,
            sequence,
            &commit_hash,
            &wrong_fingerprint,
            &signing_key_fingerprint(key.public()),
            SignatureScheme::ED25519
        )
        .unwrap());
    }

    #[test]
    fn echo_framing_refuses_trailing_and_truncated_data() {
        let echo = GroupStateEcho {
            group_id: b"group-a".to_vec(),
            account_id: "account-a".into(),
            device_id: "device-a".into(),
            epoch: 1,
            commit_seq: 1,
            commit_hash: vec![1; 32],
            epoch_authenticator_fingerprint: vec![2; 32],
            signer_public_key: vec![3; 65],
            signature: vec![4; 70],
        };
        let mut encoded = encode(&echo).unwrap();
        encoded.push(0);
        assert!(decode(&encoded).is_err());
        encoded.pop();
        encoded.pop();
        assert!(decode(&encoded).is_err());
    }
}
